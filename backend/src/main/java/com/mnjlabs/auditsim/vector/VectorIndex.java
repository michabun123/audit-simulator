package com.mnjlabs.auditsim.vector;

import com.mnjlabs.auditsim.config.AuditProperties;
import com.mnjlabs.auditsim.domain.SourceDocument;
import com.mnjlabs.auditsim.vector.Chunker.Chunk;
import com.mongodb.MongoCommandException;
import com.mongodb.MongoException;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.model.Filters;
import com.mongodb.client.model.Projections;
import com.mongodb.client.model.SearchIndexModel;
import com.mongodb.client.model.SearchIndexType;
import org.bson.Document;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Vector index of document chunks in MongoDB Atlas (Atlas Local in dev). PostgreSQL stays the system of record;
 * this is a derived search index, rebuildable at any time.
 * <ul>
 *   <li><b>Lazy</b>: a file's chunks are embedded only when that file reaches semantic retrieval — never the corpus.</li>
 *   <li><b>Once</b>: chunks are keyed by document content hash; unchanged documents are never re-embedded,
 *       changed ones are replaced.</li>
 *   <li><b>Scoped</b>: {@code $vectorSearch} is pre-filtered by {@code fileId}; vectors never leave the database
 *       ({@code $project} drops them).</li>
 *   <li><b>Cached queries</b>: the query text is fixed per fact type, so its embedding is computed once per process.</li>
 * </ul>
 */
@Component
public class VectorIndex {

    private static final Logger log = LoggerFactory.getLogger(VectorIndex.class);

    public static final String COLLECTION = "doc_chunks";
    public static final String INDEX = "chunk_vector_idx";
    private static final long POLL_MS = 200;

    public record ScoredChunk(String chunkId, long documentId, String documentTitle, String text, double score) {
    }

    private final MongoTemplate mongo;
    private final EmbeddingModel embeddings;
    private final Chunker chunker;
    private final AuditProperties.Vector cfg;
    private final Map<String, List<Double>> queryCache = new ConcurrentHashMap<>();
    private volatile boolean available;

    public VectorIndex(MongoTemplate mongo, EmbeddingModel embeddings, Chunker chunker, AuditProperties props) {
        this.mongo = mongo;
        this.embeddings = embeddings;
        this.chunker = chunker;
        this.cfg = props.vector();
    }

    public boolean available() {
        return cfg.enabled() && available;
    }

    /** Idempotent and safe for concurrent replicas. Leaves the index unavailable (lexical-only) if Mongo is down. */
    public void ensureIndex() {
        if (!cfg.enabled()) {
            log.info("Vector retrieval disabled");
            return;
        }
        try {
            if (!mongo.collectionExists(COLLECTION)) {
                mongo.createCollection(COLLECTION);
            }
            MongoCollection<Document> col = collection();
            Set<String> names = new HashSet<>();
            col.listSearchIndexes().forEach(d -> names.add(d.getString("name")));
            if (!names.contains(INDEX)) {
                Document def = new Document("fields", List.of(
                        new Document("type", "vector").append("path", "embedding")
                                .append("numDimensions", cfg.dimensions()).append("similarity", "cosine"),
                        new Document("type", "filter").append("path", "fileId")));
                try {
                    col.createSearchIndexes(List.of(new SearchIndexModel(INDEX, def, SearchIndexType.vectorSearch())));
                    log.info("Created vector index {}", INDEX);
                } catch (MongoCommandException e) {
                    if (e.getErrorMessage() == null || !e.getErrorMessage().toLowerCase().contains("already exists")) {
                        throw e;
                    }
                }
            }
            available = awaitQueryable(col);
        } catch (MongoException | IllegalStateException e) {
            available = false;
            log.warn("MongoDB vector index unavailable — semantic retrieval disabled (lexical only): {}", e.getMessage());
        }
    }

    /**
     * Makes sure the file's current documents are embedded and stale chunks are gone.
     *
     * @return number of chunks embedded now (0 when everything was already indexed)
     */
    public int ensureEmbedded(String fileId, List<SourceDocument> docs) {
        MongoCollection<Document> col = collection();
        // Identity of a document VERSION: id + content hash. Same pair already indexed → nothing to embed.
        Set<String> current = new HashSet<>();
        docs.forEach(d -> current.add(d.id() + "|" + d.contentHash()));

        Set<String> indexed = new HashSet<>();
        List<String> stale = new ArrayList<>();
        // Read only ids and hashes (projection) — never the vectors — to diff index vs. current documents.
        for (Document d : col.find(Filters.eq("fileId", fileId))
                .projection(Projections.include("_id", "docId", "contentHash"))) {
            String key = d.getLong("docId") + "|" + d.getString("contentHash");
            if (current.contains(key)) {
                indexed.add(key);
            } else {
                stale.add(d.getString("_id"));
            }
        }
        if (!stale.isEmpty()) {
            col.deleteMany(Filters.in("_id", stale));
        }
        List<Chunk> missing = docs.stream()
                .filter(d -> !indexed.contains(d.id() + "|" + d.contentHash()))
                .flatMap(d -> chunker.chunk(d).stream())
                .toList();
        if (missing.isEmpty()) {
            return 0;
        }
        // One batched embedding call per file.
        List<float[]> vectors = embeddings.embed(missing.stream().map(c -> cfg.documentPrefix() + c.text()).toList());
        List<Document> rows = new ArrayList<>(missing.size());
        for (int i = 0; i < missing.size(); i++) {
            Chunk c = missing.get(i);
            rows.add(new Document("_id", c.id()).append("fileId", c.fileId()).append("docId", c.documentId())
                    .append("title", c.documentTitle()).append("ord", c.ord()).append("text", c.text())
                    .append("contentHash", c.contentHash()).append("embedding", toList(vectors.get(i))));
        }
        col.insertMany(rows);
        awaitSearchable(fileId, (int) col.countDocuments(Filters.eq("fileId", fileId)));
        return rows.size();
    }

    /** Top chunks of ONE file by cosine score ((1+cos)/2), restricted to that file by the index filter. */
    public List<ScoredChunk> search(String fileId, String query, int limit) {
        // The query text is constant per fact type → embed it once per process, not once per file.
        List<Double> q = queryCache.computeIfAbsent(query, t -> toList(embeddings.embed(cfg.queryPrefix() + t)));
        List<Document> pipeline = List.of(
                new Document("$vectorSearch", new Document("index", INDEX)
                        .append("path", "embedding")
                        .append("queryVector", q)
                        // HNSW exploration width: a file has few chunks, so a small value is exact enough.
                        .append("numCandidates", cfg.numCandidates())
                        .append("limit", limit)
                        // Pre-filter inside the index: only THIS file's chunks are ever candidates.
                        .append("filter", new Document("fileId", new Document("$eq", fileId)))),
                // Return text + score only — the 768-float embedding never leaves MongoDB.
                new Document("$project", new Document("_id", 1).append("docId", 1).append("title", 1).append("text", 1)
                        .append("score", new Document("$meta", "vectorSearchScore"))));
        List<ScoredChunk> out = new ArrayList<>();
        for (Document d : collection().aggregate(pipeline)) {
            out.add(new ScoredChunk(d.getString("_id"), d.getLong("docId"), d.getString("title"), d.getString("text"),
                    d.get("score", Number.class).doubleValue()));
        }
        return out;
    }

    public long chunkCount() {
        return available() ? collection().countDocuments() : 0;
    }

    /** mongot indexes asynchronously: wait (bounded) until the new chunks are searchable. */
    private void awaitSearchable(String fileId, int expected) {
        long deadline = System.currentTimeMillis() + cfg.indexWait().toMillis();
        String probe = "probe";
        while (System.currentTimeMillis() < deadline) {
            if (search(fileId, probe, Math.max(1, expected)).size() >= expected) {
                return;
            }
            sleep(POLL_MS);
        }
        log.warn("Chunks of {} not searchable after {} — results may be partial on this call", fileId, cfg.indexWait());
    }

    private boolean awaitQueryable(MongoCollection<Document> col) {
        long deadline = System.currentTimeMillis() + 120_000;
        while (System.currentTimeMillis() < deadline) {
            boolean ready = true;
            for (Document d : col.listSearchIndexes()) {
                if (INDEX.equals(d.getString("name")) && !Boolean.TRUE.equals(d.getBoolean("queryable"))) {
                    ready = false;
                }
            }
            if (ready) {
                log.info("Vector index {} is queryable", INDEX);
                return true;
            }
            sleep(1000);
        }
        log.warn("Vector index {} not queryable after 120 s", INDEX);
        return false;
    }

    private MongoCollection<Document> collection() {
        return mongo.getCollection(COLLECTION);
    }

    private static List<Double> toList(float[] v) {
        List<Double> out = new ArrayList<>(v.length);
        for (float f : v) {
            out.add((double) f);
        }
        return out;
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted", e);
        }
    }
}

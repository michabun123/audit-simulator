package com.mnjlabs.auditsim.extraction;

import com.mnjlabs.auditsim.config.AuditProperties;
import com.mnjlabs.auditsim.domain.SourceDocument;
import com.mnjlabs.auditsim.engine.RunStats;
import com.mnjlabs.auditsim.vector.Chunker;
import com.mnjlabs.auditsim.vector.Chunker.Chunk;
import com.mnjlabs.auditsim.vector.VectorIndex;
import com.mnjlabs.auditsim.vector.VectorIndex.ScoredChunk;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Retrieval for the model step (the "R" of RAG), always scoped to ONE file — never a corpus-wide search.
 * <ul>
 *   <li><b>lexical</b>: free, in memory — exact terms ("holds", "Ltd", "בעל עניין");</li>
 *   <li><b>semantic</b>: MongoDB {@code $vectorSearch} over the file's chunks — finds paraphrases with no keyword
 *       overlap. Only used when lexical evidence is not enough (see {@link ModelExtractor}'s gate);</li>
 *   <li>merged with Reciprocal Rank Fusion; only chunks with a lexical hit or a vector score ≥ min-score count.</li>
 * </ul>
 */
@Component
public class PassageRetriever {

    private static final Logger log = LoggerFactory.getLogger(PassageRetriever.class);
    private static final int RRF_K = 60;

    public record Passage(int n, long documentId, String documentTitle, String text, boolean lexicalHit, Double vectorScore) {
    }

    private final Chunker chunker;
    private final VectorIndex vectors;
    private final AuditProperties.Vector cfg;

    public PassageRetriever(Chunker chunker, VectorIndex vectors, AuditProperties props) {
        this.chunker = chunker;
        this.vectors = vectors;
        this.cfg = props.vector();
    }

    public List<Chunk> chunks(List<SourceDocument> docs) {
        return chunker.chunk(docs);
    }

    /** Chunks containing any of the terms (case-insensitive), best first. */
    public static List<Chunk> lexical(List<Chunk> chunks, List<String> terms) {
        Map<Chunk, Integer> scores = new LinkedHashMap<>();
        for (Chunk c : chunks) {
            String lower = c.text().toLowerCase(Locale.ROOT);
            int score = 0;
            for (String term : terms) {
                String t = term.toLowerCase(Locale.ROOT);
                for (int idx = lower.indexOf(t); idx >= 0; idx = lower.indexOf(t, idx + t.length())) {
                    score++;
                }
            }
            if (score > 0) {
                scores.put(c, score);
            }
        }
        return scores.entrySet().stream().sorted(Map.Entry.<Chunk, Integer>comparingByValue().reversed())
                .map(Map.Entry::getKey).toList();
    }

    /**
     * Hybrid retrieval: lexical ∪ semantic (vector score ≥ min-score), fused by RRF.
     * Embeds the file's chunks lazily (once per document version) — counted in the run stats.
     */
    public List<Passage> hybrid(String fileId, List<SourceDocument> docs, List<Chunk> chunks, String query,
                                List<String> terms, int max, RunStats stats) {
        Map<String, Double> fused = new HashMap<>();
        Map<String, Chunk> byId = new HashMap<>();
        Map<String, Double> vectorScore = new HashMap<>();
        chunks.forEach(c -> byId.put(c.id(), c));

        List<Chunk> lex = lexical(chunks, terms);
        for (int r = 0; r < lex.size(); r++) {
            fused.merge(lex.get(r).id(), 1.0 / (RRF_K + r + 1), Double::sum);
        }
        if (vectors.available()) {
            try {
                stats.vectorChunksEmbedded += vectors.ensureEmbedded(fileId, docs);
                stats.vectorSearches++;
                List<ScoredChunk> sem = vectors.search(fileId, query, Math.max(max * 3, 5)).stream()
                        .filter(s -> s.score() >= cfg.minScore() && byId.containsKey(s.chunkId())).toList();
                for (int r = 0; r < sem.size(); r++) {
                    fused.merge(sem.get(r).chunkId(), 1.0 / (RRF_K + r + 1), Double::sum);
                    vectorScore.put(sem.get(r).chunkId(), sem.get(r).score());
                }
            } catch (RuntimeException e) {
                log.warn("Vector retrieval failed for {} — lexical only: {}", fileId, e.getMessage());
            }
        }
        List<String> best = fused.entrySet().stream()
                .sorted(Map.Entry.<String, Double>comparingByValue(Comparator.reverseOrder()))
                .limit(max).map(Map.Entry::getKey).toList();
        List<Passage> out = new ArrayList<>(best.size());
        for (String id : best) {
            Chunk c = byId.get(id);
            out.add(new Passage(out.size() + 1, c.documentId(), c.documentTitle(), c.text(), lex.contains(c), vectorScore.get(id)));
        }
        return out;
    }

    /** Passages from plain chunks (no retrieval needed), numbered 1..n. */
    public static List<Passage> asPassages(List<Chunk> chunks) {
        List<Passage> out = new ArrayList<>(chunks.size());
        for (Chunk c : chunks) {
            out.add(new Passage(out.size() + 1, c.documentId(), c.documentTitle(), c.text(), true, null));
        }
        return out;
    }
}

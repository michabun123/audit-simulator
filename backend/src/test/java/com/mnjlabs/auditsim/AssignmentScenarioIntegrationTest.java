package com.mnjlabs.auditsim;

import com.fasterxml.jackson.databind.JsonNode;
import com.mnjlabs.auditsim.demo.DemoSeeder;
import com.mnjlabs.auditsim.domain.Outcome;
import com.mnjlabs.auditsim.domain.Truth;
import com.mnjlabs.auditsim.engine.FileResult;
import com.mnjlabs.auditsim.extraction.LocalModelClient;
import com.mnjlabs.auditsim.repository.RunRepository;
import com.mnjlabs.auditsim.service.CheckService;
import com.mnjlabs.auditsim.service.RunService;
import com.mnjlabs.auditsim.vector.VectorIndex;
import org.junit.jupiter.api.Test;
import org.springframework.ai.document.Document;
import org.springframework.ai.embedding.Embedding;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.embedding.EmbeddingRequest;
import org.springframework.ai.embedding.EmbeddingResponse;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mongodb.MongoDBAtlasLocalContainer;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The assignment end to end on real infrastructure: PostgreSQL (system of record) + MongoDB Atlas Local (vector index).
 * The model and the embedding model are deterministic stubs. For file B the stub model would even "hallucinate"
 * the letter-header date — but the necessity gate never lets it be called.
 */
@Testcontainers
@SpringBootTest(properties = {"audit.vector.index-wait=10s", "audit.demo.seed-on-startup=true"})
class AssignmentScenarioIntegrationTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

    @Container
    static MongoDBAtlasLocalContainer mongo = new MongoDBAtlasLocalContainer("mongodb/mongodb-atlas-local:8.0");

    @DynamicPropertySource
    static void mongoProps(DynamicPropertyRegistry r) {
        r.add("spring.data.mongodb.uri", () -> mongo.getDatabaseConnectionString("auditsim"));
    }

    static final AtomicInteger MODEL_CALLS = new AtomicInteger();
    static final List<String> MODEL_FILES = new ArrayList<>();

    @TestConfiguration
    static class Stubs {

        @Bean
        @Primary
        LocalModelClient stubModel() {
            return new LocalModelClient() {
                @Override
                public Reply complete(String system, String user, Map<String, Object> schema) {
                    MODEL_CALLS.incrementAndGet();
                    if (user.contains("Galil Trading")) {   // B: would return an ungrounded header date
                        MODEL_FILES.add("B");
                        return new Reply("""
                                {"quote":"In previous years the file owner was an interested party in Galil Trading Ltd.",
                                 "company":"Galil Trading Ltd.","validFrom":"2024-05-14","validTo":""}""", 100, 40);
                    }
                    if (user.contains("Negev Steel")) {
                        MODEL_FILES.add("D");
                        return new Reply("""
                                {"quote":"Following the share transfer agreement signed on 3 March 2024, the file owner holds 30% of Negev Steel Ltd. and this holding remained unchanged through the end of 2025.",
                                 "company":"Negev Steel Ltd.","validFrom":"2024-03-03","validTo":"2025-12-31"}""", 120, 60);
                    }
                    if (user.contains("Arava Solar")) {
                        MODEL_FILES.add("G");
                        return new Reply("""
                                {"quote":"Since 2019 the file owner has owned a third of Arava Solar Ltd. and still does today.",
                                 "company":"Arava Solar Ltd.","validFrom":"2019-01-01","validTo":""}""", 110, 50);
                    }
                    return new Reply("{\"quote\":\"\",\"company\":\"\",\"validFrom\":\"\",\"validTo\":\"\"}", 80, 20);
                }

                @Override
                public String modelName() {
                    return "stub";
                }
            };
        }

        /** Deterministic 768-d embedding: "ownership-like" text → e0, everything else → e1. */
        @Bean
        @Primary
        EmbeddingModel stubEmbeddings() {
            return new EmbeddingModel() {
                @Override
                public EmbeddingResponse call(EmbeddingRequest request) {
                    List<Embedding> out = new ArrayList<>();
                    for (int i = 0; i < request.getInstructions().size(); i++) {
                        out.add(new Embedding(vector(request.getInstructions().get(i)), i));
                    }
                    return new EmbeddingResponse(out);
                }

                @Override
                public float[] embed(Document document) {
                    return vector(document.getText());
                }

                private float[] vector(String text) {
                    float[] v = new float[768];
                    String t = text.toLowerCase(Locale.ROOT);
                    v[t.contains("owner") || t.contains("owned") || t.contains("director") ? 0 : 1] = 1f;
                    return v;
                }
            };
        }
    }

    @Autowired
    CheckService checks;
    @Autowired
    RunService runs;
    @Autowired
    RunRepository results;
    @Autowired
    VectorIndex vectors;

    @Test
    void dataFirstRulesFirstAiOnlyWhenNecessary() {
        long v1 = checks.list().stream().filter(c -> c.checkKey().equals(DemoSeeder.CHECK_KEY)).findFirst().orElseThrow().id();

        // --- v1: threshold 10M -------------------------------------------------------------------------------
        var run1 = runs.run(v1, 20, 0);
        Map<String, FileResult> r1 = byFile(run1.id());
        assertThat(r1.get("A").outcome()).isEqualTo(Outcome.MATCH);
        assertThat(r1.get("A").needsReview()).isFalse();
        assertThat(r1.get("B").outcome()).isEqualTo(Outcome.UNRESOLVED);
        assertThat(r1.get("B").conditions().get(1).explanation()).contains("without a date");
        assertThat(r1.get("C").outcome()).isEqualTo(Outcome.NO_MATCH);
        assertThat(r1.get("C").conditions().get(1).status()).isEqualTo(Truth.SKIPPED);
        assertThat(r1.get("D").outcome()).isEqualTo(Outcome.MATCH);
        assertThat(r1.get("E").outcome()).isEqualTo(Outcome.UNRESOLVED);
        assertThat(r1.get("F").outcome()).isEqualTo(Outcome.NO_MATCH);
        assertThat(r1.get("G").outcome()).as("found only via MongoDB vector search").isEqualTo(Outcome.MATCH);
        assertThat(r1.get("G").needsReview()).isTrue();
        assertThat(r1.get("G").conditions().get(1).explanation()).as("'since 2019' → conservative bound").contains("2019-12-31");

        JsonNode s1 = run1.stats();
        assertThat(MODEL_FILES).containsExactlyInAnyOrder("D", "G");          // never B
        assertThat(s1.get("modelCalls").asInt()).isEqualTo(2);
        assertThat(s1.get("modelNotNecessary").asInt()).isEqualTo(1);          // B: gate said no
        assertThat(s1.get("vectorSearches").asInt()).isEqualTo(1);             // G only
        assertThat(s1.get("vectorChunksEmbedded").asInt()).isPositive();
        assertThat(vectors.chunkCount()).as("only G's chunks are embedded").isEqualTo(s1.get("vectorChunksEmbedded").asLong());

        // --- same version again: everything cached, zero model calls, zero embeddings -------------------------
        var run2 = runs.run(v1, 20, 0);
        assertThat(run2.stats().get("modelCalls").asInt()).isZero();
        assertThat(run2.stats().get("vectorChunksEmbedded").asInt()).isZero();
        assertThat(run2.stats().get("textRuleRuns").asInt()).isZero();

        // --- v2: ONLY the threshold changes (10M → 7M) --------------------------------------------------------
        var v2 = checks.save(DemoSeeder.CHECK_KEY, DemoSeeder.exampleCheck(7_000_000), "test");
        assertThat(v2.diffFromPrevious().factsReusable()).isTrue();
        int before = MODEL_CALLS.get();
        var run3 = runs.run(v2.id(), 20, 7);
        Map<String, FileResult> r3 = byFile(run3.id());
        assertThat(r3.get("C").outcome()).isEqualTo(Outcome.MATCH);
        assertThat(run3.stats().get("textRuleRuns").asInt()).isEqualTo(1);     // only C
        assertThat(MODEL_CALLS.get() - before - run3.stats().get("shadowModelCalls").asInt()).isZero();
        assertThat(run3.stats().get("shadowCompared").asInt()).isEqualTo(7);
        assertThat(run3.stats().get("shadowMismatches").asInt()).isZero();
    }

    private Map<String, FileResult> byFile(long runId) {
        return results.results(runId, null, null, 0, 100).stream()
                .collect(Collectors.toMap(FileResult::fileId, Function.identity()));
    }
}

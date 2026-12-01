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
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The assignment, end to end, against a real PostgreSQL: files A–C (+ D–F), the example check, a threshold change.
 * The local model is replaced by a deterministic stub that — for file B — "hallucinates" the letter's header date,
 * to prove the system still does NOT report a match for B.
 */
@Testcontainers
@SpringBootTest
class AssignmentScenarioIntegrationTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

    static final AtomicInteger MODEL_CALLS = new AtomicInteger();

    @TestConfiguration
    static class StubModel {
        @Bean
        @Primary
        LocalModelClient stubModel() {
            return new LocalModelClient() {
                @Override
                public Reply complete(String system, String user, Map<String, Object> schema) {
                    MODEL_CALLS.incrementAndGet();
                    if (user.contains("Galil Trading")) {   // file B: plausible but ungrounded date from the header
                        return new Reply("""
                                {"quote":"In previous years the file owner was an interested party in Galil Trading Ltd.",
                                 "company":"Galil Trading Ltd.","validFrom":"2024-05-14","validTo":"","passage":1,"found":true}""", 100, 40);
                    }
                    if (user.contains("Negev Steel")) {     // file D: dates written in prose
                        return new Reply("""
                                {"quote":"Following the share transfer agreement signed on 3 March 2024, the file owner holds 30% of Negev Steel Ltd. and this holding remained unchanged through the end of 2025.",
                                 "company":"Negev Steel Ltd.","validFrom":"2024-03-03","validTo":"2025-12-31","passage":1,"found":true}""", 120, 60);
                    }
                    return new Reply("{\"quote\":\"\",\"company\":\"\",\"validFrom\":\"\",\"validTo\":\"\",\"passage\":1,\"found\":false}", 80, 20);
                }

                @Override
                public String modelName() {
                    return "stub";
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

    @Test
    void assignmentFilesThresholdChangeAndCacheReuse() {
        long v1 = checks.list().stream().filter(c -> c.checkKey().equals(DemoSeeder.CHECK_KEY)).findFirst().orElseThrow().id();

        // --- v1: threshold 10M -------------------------------------------------------------------------------
        var run1 = runs.run(v1, 20, 0);
        Map<String, FileResult> r1 = byFile(run1.id());
        assertThat(r1.get("A").outcome()).isEqualTo(Outcome.MATCH);
        assertThat(r1.get("A").needsReview()).isFalse();
        // B: the model returned a date, but it is not written in the quoted sentence → dropped → still UNRESOLVED.
        assertThat(r1.get("B").outcome()).isEqualTo(Outcome.UNRESOLVED);
        assertThat(r1.get("B").conditions().get(1).explanation()).contains("without a date");
        // C: turnover below threshold → decided without touching its documents.
        assertThat(r1.get("C").outcome()).isEqualTo(Outcome.NO_MATCH);
        assertThat(r1.get("C").conditions().get(1).status()).isEqualTo(Truth.SKIPPED);
        assertThat(r1.get("D").outcome()).isEqualTo(Outcome.MATCH);
        assertThat(r1.get("D").needsReview()).isTrue();
        assertThat(r1.get("E").outcome()).isEqualTo(Outcome.UNRESOLVED);
        assertThat(r1.get("F").outcome()).isEqualTo(Outcome.NO_MATCH);
        JsonNode s1 = run1.stats();
        assertThat(s1.get("modelCalls").asInt()).isEqualTo(2);           // only B and D
        assertThat(s1.get("textRuleRuns").asInt()).isEqualTo(2);

        // --- same version again: everything from the cache, zero model calls ----------------------------------
        var run2 = runs.run(v1, 20, 0);
        assertThat(run2.stats().get("modelCalls").asInt()).isZero();
        assertThat(run2.stats().get("textRuleRuns").asInt()).isZero();

        // --- v2: ONLY the threshold changes (10M → 7M) --------------------------------------------------------
        var v2 = checks.save(DemoSeeder.CHECK_KEY, DemoSeeder.exampleCheck(7_000_000), "test");
        assertThat(v2.diffFromPrevious().factsReusable()).isTrue();
        int before = MODEL_CALLS.get();
        var run3 = runs.run(v2.id(), 20, 6);
        Map<String, FileResult> r3 = byFile(run3.id());
        // C now passes c1; its interested-party condition was never evaluated before (short-circuit) → extracted now.
        assertThat(r3.get("C").outcome()).isEqualTo(Outcome.MATCH);
        assertThat(run3.stats().get("textRuleRuns").asInt()).isEqualTo(1);   // only C
        assertThat(MODEL_CALLS.get() - before - run3.stats().get("shadowModelCalls").asInt()).isZero();
        // Shadow verification: recompute without the cache → identical outcomes.
        assertThat(run3.stats().get("shadowCompared").asInt()).isEqualTo(6);
        assertThat(run3.stats().get("shadowMismatches").asInt()).isZero();
    }

    private Map<String, FileResult> byFile(long runId) {
        return results.results(runId, null, null, 0, 100).stream()
                .collect(Collectors.toMap(FileResult::fileId, Function.identity()));
    }
}

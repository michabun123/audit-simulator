package com.mnjlabs.auditsim.extraction;

import com.mnjlabs.auditsim.domain.Fact;

import java.util.List;

/**
 * Result of one extractor run over one file's documents.
 *
 * @param outcome     FOUND (facts produced) · NOT_FOUND (searched, nothing) · REJECTED (model output failed
 *                    validation) · NOT_NECESSARY (the gate proved a model call could not change the outcome) ·
 *                    DEFERRED (model needed but the run's budget is spent — retried by a later run, not cached)
 * @param modelCalled whether the local model was actually invoked
 */
public record Extraction(String outcome, List<Fact> facts, String detail, int promptTokens, int completionTokens,
                         boolean modelCalled, int contextChars) {

    public static Extraction found(List<Fact> facts, String detail) {
        return new Extraction("FOUND", facts, detail, 0, 0, false, 0);
    }

    public static Extraction notFound(String detail) {
        return new Extraction("NOT_FOUND", List.of(), detail, 0, 0, false, 0);
    }

    public static Extraction notNecessary(String reason) {
        return new Extraction("NOT_NECESSARY", List.of(), reason, 0, 0, false, 0);
    }

    public static Extraction deferred() {
        return new Extraction("DEFERRED", List.of(), "model budget exhausted", 0, 0, false, 0);
    }

    public boolean cacheable() {
        return !"DEFERRED".equals(outcome);
    }
}

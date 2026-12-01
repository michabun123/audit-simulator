package com.mnjlabs.auditsim.extraction;

import com.mnjlabs.auditsim.domain.Fact;

import java.util.List;

/**
 * Result of one extractor run over one file's documents.
 *
 * @param outcome FOUND (facts produced), NOT_FOUND (searched, nothing), REJECTED (model output failed validation)
 */
public record Extraction(String outcome, List<Fact> facts, String detail, int promptTokens, int completionTokens) {

    public static Extraction found(List<Fact> facts, String detail) {
        return new Extraction("FOUND", facts, detail, 0, 0);
    }

    public static Extraction notFound(String detail) {
        return new Extraction("NOT_FOUND", List.of(), detail, 0, 0);
    }

    public Extraction withTokens(int prompt, int completion) {
        return new Extraction(outcome, facts, detail, prompt, completion);
    }
}

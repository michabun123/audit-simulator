package com.mnjlabs.auditsim.engine;

import com.mnjlabs.auditsim.domain.Fact;
import com.mnjlabs.auditsim.domain.Method;
import com.mnjlabs.auditsim.domain.Truth;

/**
 * What the auditor sees for one condition: status, a human explanation and the evidence behind it.
 * Stored as JSON in check_result.conditions.
 */
public record ConditionResult(
        String id,
        String condition,
        Truth status,
        String explanation,
        Long factId,
        Method method,
        Boolean verified,
        String value,
        String sourceRef,
        Long documentId,
        String quote) {

    public static ConditionResult withFact(String id, String condition, Truth status, String explanation, Fact f, String value) {
        return new ConditionResult(id, condition, status, explanation, f.id(), f.method(), f.verified(), value,
                f.sourceRef(), f.documentId(), f.quote());
    }

    public static ConditionResult noFact(String id, String condition, Truth status, String explanation) {
        return new ConditionResult(id, condition, status, explanation, null, null, null, null, null, null, null);
    }

    public ConditionResult skipped(String reason) {
        return new ConditionResult(id, condition, Truth.SKIPPED, reason + " (" + explanation + ")", factId, method,
                verified, value, sourceRef, documentId, quote);
    }

    public boolean decidedByUnverifiedFact() {
        return factId != null && Boolean.FALSE.equals(verified);
    }
}

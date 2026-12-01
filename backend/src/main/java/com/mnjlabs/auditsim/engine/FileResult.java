package com.mnjlabs.auditsim.engine;

import com.mnjlabs.auditsim.domain.Outcome;

import java.util.List;

public record FileResult(String fileId, Outcome outcome, boolean needsReview, List<ConditionResult> conditions) {
}

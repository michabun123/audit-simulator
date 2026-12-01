package com.mnjlabs.auditsim.engine;

import com.mnjlabs.auditsim.domain.Outcome;

import java.util.EnumMap;
import java.util.Map;

/**
 * Where the work went. This is the evidence for the cost section: most conditions are decided from stored facts,
 * extraction runs only when it can change an outcome, and repeated work is served from the attempt cache.
 */
public final class RunStats {

    public long files;
    public long conditionsDecidedFromStore;
    public long conditionsSkipped;
    public long textRuleRuns;
    public long textRuleCacheHits;
    public long modelCalls;
    public long modelCacheHits;
    public long modelSkippedBudget;
    public long modelSkippedDisabled;
    public long modelRejected;
    /** The necessity gate decided the model could not change the outcome (e.g. no date anywhere in the evidence). */
    public long modelNotNecessary;
    public long vectorSearches;
    public long vectorChunksEmbedded;
    public long contextChars;
    public long promptTokens;
    public long completionTokens;
    public long needsReview;
    public long durationMs;
    /** Shadow verification: sampled files recomputed WITHOUT the extraction cache and compared to the cached result. */
    public long shadowCompared;
    public long shadowMismatches;
    public long shadowModelCalls;
    public final java.util.List<String> shadowMismatchFiles = new java.util.ArrayList<>();
    public final Map<Outcome, Long> outcomes = new EnumMap<>(Outcome.class);

    public void outcome(Outcome o) {
        outcomes.merge(o, 1L, Long::sum);
    }
}

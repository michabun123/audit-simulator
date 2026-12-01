package com.mnjlabs.auditsim.engine;

/** Per-run mutable state: model-call budget and statistics. Single-threaded per run. */
public final class RunContext {

    private final int maxModelCalls;
    private final RunStats stats = new RunStats();
    private final boolean bypassCache;

    public RunContext(int maxModelCalls, boolean bypassCache) {
        this.maxModelCalls = maxModelCalls;
        this.bypassCache = bypassCache;
    }

    public boolean modelBudgetLeft() {
        return stats.modelCalls < maxModelCalls;
    }

    public boolean bypassCache() {
        return bypassCache;
    }

    public RunStats stats() {
        return stats;
    }
}

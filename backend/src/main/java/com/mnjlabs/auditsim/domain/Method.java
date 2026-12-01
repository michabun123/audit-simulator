package com.mnjlabs.auditsim.domain;

/** How a fact was obtained. {@code rank} orders trust when several facts compete. */
public enum Method {
    AUDITOR(4, true),
    STRUCTURED(3, true),
    TEXT_RULE(2, false),
    MODEL(1, false);

    private final int rank;
    private final boolean authoritative;

    Method(int rank, boolean authoritative) {
        this.rank = rank;
        this.authoritative = authoritative;
    }

    public int rank() {
        return rank;
    }

    /** Authoritative sources may also prove a negative ("registry lists no holding on that date"). */
    public boolean authoritative() {
        return authoritative;
    }
}

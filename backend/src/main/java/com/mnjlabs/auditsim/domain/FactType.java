package com.mnjlabs.auditsim.domain;

import java.util.Set;

/**
 * Catalogue of fact types checks can be built from. Adding a fact type = adding an extractor/mapping for it;
 * every check that uses it then works without code changes.
 */
public enum FactType {

    /** Verified annual turnover in NIS, keyed by period (year). Structured only. */
    TURNOVER(Kind.NUMERIC, Set.of(Method.STRUCTURED, Method.AUDITOR)),

    /** The file owner is an interested party in another company, valid over [validFrom, validTo]. */
    INTERESTED_PARTY(Kind.TEMPORAL, Set.of(Method.STRUCTURED, Method.AUDITOR, Method.TEXT_RULE, Method.MODEL));

    public enum Kind { NUMERIC, TEMPORAL }

    private final Kind kind;
    private final Set<Method> sources;

    FactType(Kind kind, Set<Method> sources) {
        this.kind = kind;
        this.sources = sources;
    }

    public Kind kind() {
        return kind;
    }

    public boolean extractableBy(Method method) {
        return sources.contains(method);
    }
}

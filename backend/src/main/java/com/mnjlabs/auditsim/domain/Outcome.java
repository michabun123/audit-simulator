package com.mnjlabs.auditsim.domain;

public enum Outcome {
    MATCH, NO_MATCH, UNRESOLVED;

    public static Outcome of(Truth t) {
        return switch (t) {
            case TRUE -> MATCH;
            case FALSE -> NO_MATCH;
            default -> UNRESOLVED;
        };
    }
}

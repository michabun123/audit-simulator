package com.mnjlabs.auditsim.domain;

/**
 * Three-valued (Kleene) truth. UNKNOWN means "the evidence is insufficient", which is different from FALSE.
 * SKIPPED is only a presentation status: the condition was unknown but irrelevant because the outcome was
 * already decided by other conditions, so no extraction work was spent on it.
 */
public enum Truth {
    TRUE, FALSE, UNKNOWN, SKIPPED
}

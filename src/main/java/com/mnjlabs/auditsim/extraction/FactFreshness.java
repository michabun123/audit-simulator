package com.mnjlabs.auditsim.extraction;

import com.mnjlabs.auditsim.domain.Fact;
import com.mnjlabs.auditsim.domain.Method;

/**
 * A text/model fact is only valid for the exact document set it was extracted from. When a document is added
 * or changed the basis hash changes: the old fact is ignored and the attempt cache misses → re-extraction.
 * Structured facts are kept fresh by the field sync; auditor facts are deliberate decisions and always stand.
 */
public final class FactFreshness {

    private FactFreshness() {
    }

    public static boolean isFresh(Fact f, String currentDocBasis) {
        return f.method() == Method.STRUCTURED || f.method() == Method.AUDITOR || f.basisHash().equals(currentDocBasis);
    }
}

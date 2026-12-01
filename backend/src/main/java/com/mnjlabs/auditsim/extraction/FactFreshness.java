package com.mnjlabs.auditsim.extraction;

import com.mnjlabs.auditsim.domain.Fact;
import org.springframework.stereotype.Component;

/**
 * Which stored facts may be used right now.
 * <ul>
 *   <li>STRUCTURED: always — kept fresh by the field sync (changed fields replace their facts).</li>
 *   <li>AUDITOR: always — a deliberate human decision stands until a human changes it.</li>
 *   <li>TEXT_RULE / MODEL: only if derived from the file's CURRENT document set (basis hash) AND by the CURRENT
 *       extractor version. A new document, a new prompt or a new validator retires older derived facts, and the
 *       attempt cache misses for exactly the same key → re-extraction happens automatically.</li>
 * </ul>
 */
@Component
public class FactFreshness {

    private final ModelExtractor modelExtractor;

    public FactFreshness(ModelExtractor modelExtractor) {
        this.modelExtractor = modelExtractor;
    }

    public boolean isFresh(Fact f, String currentDocBasis) {
        return switch (f.method()) {
            case STRUCTURED, AUDITOR -> true;
            // Derived from text by deterministic rules: valid for this document set and this rule version only.
            case TEXT_RULE -> f.basisHash().equals(currentDocBasis) && TextRuleExtractor.VERSION.equals(f.extractorVersion());
            // Derived by the model: valid for this document set and this prompt + validator + model only.
            case MODEL -> f.basisHash().equals(currentDocBasis) && modelExtractor.version().equals(f.extractorVersion());
        };
    }
}

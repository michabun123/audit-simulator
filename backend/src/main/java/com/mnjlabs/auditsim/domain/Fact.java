package com.mnjlabs.auditsim.domain;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * One statement about a file, with provenance (where it came from, how, from which inputs and extractor version).
 *
 * @param sourceRef "SCREEN/FIELD#rowId" for structured data, "document:&lt;id&gt;" for text, "auditor:&lt;name&gt;"
 * @param basisHash hash of the inputs it was derived from — a fact whose basis changed is stale and is ignored
 */
public record Fact(
        Long id,
        String fileId,
        FactType factType,
        String period,
        BigDecimal valueNum,
        String valueText,
        LocalDate validFrom,
        LocalDate validTo,
        boolean negated,
        Method method,
        boolean verified,
        double confidence,
        String sourceRef,
        Long documentId,
        String quote,
        String extractorVersion,
        String basisHash) {

    public boolean dated() {
        return validFrom != null || validTo != null;
    }

    /** Closed interval check; a missing bound is open-ended on that side. Only meaningful when {@link #dated()}. */
    public boolean covers(LocalDate date) {
        return (validFrom == null || !validFrom.isAfter(date)) && (validTo == null || !validTo.isBefore(date));
    }
}

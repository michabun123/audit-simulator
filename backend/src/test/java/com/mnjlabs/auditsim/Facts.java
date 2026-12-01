package com.mnjlabs.auditsim;

import com.mnjlabs.auditsim.domain.Fact;
import com.mnjlabs.auditsim.domain.FactType;
import com.mnjlabs.auditsim.domain.Method;

import java.math.BigDecimal;
import java.time.LocalDate;

/** Test fact builders. */
public final class Facts {

    private Facts() {
    }

    public static Fact turnover(long value, boolean verified) {
        return new Fact(1L, "X", FactType.TURNOVER, "2025", BigDecimal.valueOf(value), null, null, null, false,
                Method.STRUCTURED, verified, 1.0, "FINANCIALS/VERIFIED_TURNOVER#1", null, null, "structured-1", "h");
    }

    public static Fact party(Method method, boolean verified, LocalDate from, LocalDate to) {
        return new Fact(2L, "X", FactType.INTERESTED_PARTY, null, null, "Galil Trading Ltd.", from, to, false, method,
                verified, 0.7, "document:1", 1L, "quote", "v", "h");
    }

    public static Fact registryNone() {
        return new Fact(3L, "X", FactType.INTERESTED_PARTY, null, null, null, null, null, true, Method.STRUCTURED, true, 1.0,
                "RELATIONS/INTERESTED_PARTY_IN#9", null, null, "structured-1", "h");
    }
}

package com.mnjlabs.auditsim.check;

import com.mnjlabs.auditsim.domain.FactType;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/**
 * A check as the audit team writes it — data, not code. Stored as JSON, versioned, immutable once saved.
 * <pre>
 * { "name": "Turnover above threshold and interested party",
 *   "asOf": "2025-12-31",
 *   "params": { "turnoverThreshold": 10000000 },
 *   "conditions": [
 *     { "id": "c1", "fact": "TURNOVER", "period": "2025", "op": "GT", "value": "${turnoverThreshold}", "requireVerified": true },
 *     { "id": "c2", "fact": "INTERESTED_PARTY", "op": "VALID_AT", "value": "${asOf}" } ],
 *   "logic": "AND",
 *   "escalation": { "allowText": true, "allowModel": true } }
 * </pre>
 */
public record CheckDefinition(
        @NotBlank @Size(max = 300) String name,
        @NotNull LocalDate asOf,
        Map<String, Object> params,
        @NotEmpty @Size(max = 20) List<@Valid Condition> conditions,
        @NotNull Logic logic,
        @Valid Escalation escalation) {

    public enum Logic { AND, OR }

    public enum Operator { GT, GTE, LT, LTE, EQ, VALID_AT }

    public record Condition(
            @NotBlank @Size(max = 30) String id,
            @NotNull FactType fact,
            @Size(max = 20) String period,
            @NotNull Operator op,
            @NotBlank @Size(max = 100) String value,
            boolean requireVerified) {
    }

    /** Which extra (costlier) evidence sources may be used when structured facts leave a condition UNKNOWN. */
    public record Escalation(boolean allowText, boolean allowModel) {
        public static final Escalation NONE = new Escalation(false, false);
    }

    public Escalation escalationOrNone() {
        return escalation != null ? escalation : Escalation.NONE;
    }
}

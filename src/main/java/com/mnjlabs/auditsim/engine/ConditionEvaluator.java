package com.mnjlabs.auditsim.engine;

import com.mnjlabs.auditsim.check.CompiledCheck.CompiledCondition;
import com.mnjlabs.auditsim.check.CompiledCheck.NumericCondition;
import com.mnjlabs.auditsim.check.CompiledCheck.ValidAtCondition;
import com.mnjlabs.auditsim.domain.Fact;
import com.mnjlabs.auditsim.domain.Truth;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.text.NumberFormat;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;

/**
 * Evaluates ONE condition against the facts already known for a file. Pure function: no I/O, no model.
 * The answer is UNKNOWN whenever the evidence does not prove TRUE or FALSE — never a guess.
 */
@Component
public class ConditionEvaluator {

    /** Most trusted first: verified, then source rank (auditor > structured > text rule > model). */
    static final Comparator<Fact> TRUST = Comparator.comparing(Fact::verified).reversed()
            .thenComparing(Comparator.comparingInt((Fact f) -> f.method().rank()).reversed());

    public ConditionResult evaluate(CompiledCondition condition, List<Fact> facts) {
        List<Fact> relevant = facts.stream().filter(f -> f.factType() == condition.fact()).toList();
        return switch (condition) {
            case NumericCondition n -> numeric(n, relevant);
            case ValidAtCondition v -> validAt(v, relevant);
        };
    }

    private ConditionResult numeric(NumericCondition c, List<Fact> facts) {
        Optional<Fact> best = facts.stream()
                .filter(f -> !f.negated() && f.valueNum() != null)
                .filter(f -> c.period() == null || Objects.equals(c.period(), f.period()))
                .min(TRUST);
        if (best.isEmpty()) {
            return ConditionResult.noFact(c.id(), c.describe(), Truth.UNKNOWN,
                    "no " + c.fact() + " value" + (c.period() != null ? " for " + c.period() : "") + " in the file");
        }
        Fact f = best.get();
        String value = money(f.valueNum());
        if (c.requireVerified() && !f.verified()) {
            return ConditionResult.withFact(c.id(), c.describe(), Truth.UNKNOWN,
                    "value " + value + " exists but is not verified", f, value);
        }
        int cmp = f.valueNum().compareTo(c.threshold());
        boolean holds = switch (c.op()) {
            case GT -> cmp > 0;
            case GTE -> cmp >= 0;
            case LT -> cmp < 0;
            case LTE -> cmp <= 0;
            case EQ -> cmp == 0;
            case VALID_AT -> throw new IllegalStateException("VALID_AT on numeric condition");
        };
        String sign = switch (c.op()) {
            case GT -> holds ? ">" : "≤";
            case GTE -> holds ? "≥" : "<";
            case LT -> holds ? "<" : "≥";
            case LTE -> holds ? "≤" : ">";
            default -> holds ? "=" : "≠";
        };
        return ConditionResult.withFact(c.id(), c.describe(), holds ? Truth.TRUE : Truth.FALSE,
                value + " " + sign + " " + money(c.threshold()), f, value);
    }

    private ConditionResult validAt(ValidAtCondition c, List<Fact> facts) {
        // 1. Positive evidence whose validity interval covers the date → TRUE.
        Optional<Fact> covering = facts.stream()
                .filter(f -> !f.negated() && f.dated() && f.covers(c.date()))
                .min(TRUST);
        if (covering.isPresent()) {
            Fact f = covering.get();
            return ConditionResult.withFact(c.id(), c.describe(), Truth.TRUE,
                    "valid " + interval(f) + ", covers " + c.date(), f, describe(f));
        }
        // 2. An authoritative source proves the negative → FALSE.
        Optional<Fact> negative = facts.stream()
                .filter(f -> f.method().authoritative())
                .filter(f -> f.negated() ? (!f.dated() || f.covers(c.date())) : f.dated())
                .min(TRUST);
        if (negative.isPresent()) {
            Fact f = negative.get();
            String why = f.negated()
                    ? "authoritative record: none" + (f.dated() ? " during " + interval(f) : "")
                    : "authoritative record valid only " + interval(f) + ", not on " + c.date();
            return ConditionResult.withFact(c.id(), c.describe(), Truth.FALSE, why, f, describe(f));
        }
        // 3. Evidence exists but does not prove the date → UNKNOWN, and say exactly what is missing.
        Optional<Fact> undated = facts.stream().filter(f -> !f.negated() && !f.dated()).min(TRUST);
        if (undated.isPresent()) {
            Fact f = undated.get();
            return ConditionResult.withFact(c.id(), c.describe(), Truth.UNKNOWN,
                    "mentioned without a date — cannot establish status on " + c.date(), f, describe(f));
        }
        Optional<Fact> otherPeriod = facts.stream().filter(f -> !f.negated() && f.dated()).min(TRUST);
        if (otherPeriod.isPresent()) {
            Fact f = otherPeriod.get();
            return ConditionResult.withFact(c.id(), c.describe(), Truth.UNKNOWN,
                    "non-authoritative evidence dated " + interval(f) + " does not cover " + c.date(), f, describe(f));
        }
        return ConditionResult.noFact(c.id(), c.describe(), Truth.UNKNOWN, "no evidence found");
    }

    private static String describe(Fact f) {
        return (f.negated() ? "none" : Objects.requireNonNullElse(f.valueText(), "?")) + (f.dated() ? " " + interval(f) : "");
    }

    private static String interval(Fact f) {
        return "[" + (f.validFrom() != null ? f.validFrom() : "…") + " – " + (f.validTo() != null ? f.validTo() : "…") + "]";
    }

    static String money(BigDecimal v) {
        return NumberFormat.getIntegerInstance(Locale.US).format(v) + " ₪";
    }
}

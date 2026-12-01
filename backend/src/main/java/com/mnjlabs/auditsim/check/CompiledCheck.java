package com.mnjlabs.auditsim.check;

import com.mnjlabs.auditsim.check.CheckDefinition.Escalation;
import com.mnjlabs.auditsim.check.CheckDefinition.Logic;
import com.mnjlabs.auditsim.check.CheckDefinition.Operator;
import com.mnjlabs.auditsim.domain.FactType;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/** A definition with all ${parameters} resolved and every value typed — what the engine executes. */
public record CompiledCheck(long checkId, String checkKey, int version, String name, LocalDate asOf,
                            List<CompiledCondition> conditions, Logic logic, Escalation escalation) {

    public Set<FactType> factTypes() {
        return conditions.stream().map(CompiledCondition::fact).collect(Collectors.toSet());
    }

    public sealed interface CompiledCondition permits NumericCondition, ValidAtCondition {
        String id();

        FactType fact();

        String describe();
    }

    public record NumericCondition(String id, FactType fact, String period, Operator op, BigDecimal threshold,
                                   boolean requireVerified) implements CompiledCondition {
        @Override
        public String describe() {
            return fact + (period != null ? "[" + period + "]" : "") + " " + op + " " + threshold.toPlainString()
                    + (requireVerified ? " (verified only)" : "");
        }
    }

    public record ValidAtCondition(String id, FactType fact, LocalDate date) implements CompiledCondition {
        @Override
        public String describe() {
            return fact + " valid at " + date;
        }
    }
}

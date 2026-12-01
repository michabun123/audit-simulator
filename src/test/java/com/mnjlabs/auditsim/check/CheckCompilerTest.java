package com.mnjlabs.auditsim.check;

import com.mnjlabs.auditsim.check.CheckDefinition.Condition;
import com.mnjlabs.auditsim.check.CheckDefinition.Operator;
import com.mnjlabs.auditsim.check.CompiledCheck.NumericCondition;
import com.mnjlabs.auditsim.check.CompiledCheck.ValidAtCondition;
import com.mnjlabs.auditsim.demo.DemoSeeder;
import com.mnjlabs.auditsim.domain.FactType;
import com.mnjlabs.auditsim.exception.InvalidCheckException;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CheckCompilerTest {

    private final CheckCompiler compiler = new CheckCompiler();

    @Test
    void resolvesParametersAndAsOf() {
        CompiledCheck c = compiler.compile(1, "K", 1, DemoSeeder.exampleCheck(10_000_000));

        assertThat(c.conditions().get(0)).isInstanceOfSatisfying(NumericCondition.class,
                n -> assertThat(n.threshold()).isEqualByComparingTo(BigDecimal.valueOf(10_000_000)));
        assertThat(c.conditions().get(1)).isInstanceOfSatisfying(ValidAtCondition.class,
                v -> assertThat(v.date()).isEqualTo(LocalDate.of(2025, 12, 31)));
    }

    @Test
    void rejectsUnknownParameterWrongOperatorAndDuplicateIds() {
        CheckDefinition bad = new CheckDefinition("bad", LocalDate.of(2025, 12, 31), Map.of(),
                List.of(new Condition("c1", FactType.TURNOVER, "2025", Operator.GT, "${missing}", true),
                        new Condition("c2", FactType.TURNOVER, "2025", Operator.VALID_AT, "${asOf}", false),
                        new Condition("c2", FactType.INTERESTED_PARTY, null, Operator.GT, "5", false)),
                CheckDefinition.Logic.AND, null);

        assertThatThrownBy(() -> compiler.compile(1, "K", 1, bad))
                .isInstanceOfSatisfying(InvalidCheckException.class, e -> assertThat(e.errors()).hasSize(3)
                        .anyMatch(s -> s.contains("unknown parameter 'missing'"))
                        .anyMatch(s -> s.contains("VALID_AT requires a temporal fact"))
                        .anyMatch(s -> s.contains("duplicate condition id")));
    }

    @Test
    void thresholdOnlyChangeIsReportedAsFactsReusable() {
        CheckDiff d = CheckDiff.between(DemoSeeder.exampleCheck(10_000_000), DemoSeeder.exampleCheck(7_000_000));

        assertThat(d.factsReusable()).isTrue();
        assertThat(d.changes()).containsExactly("param turnoverThreshold: 10000000 → 7000000");
    }

    @Test
    void changingAConditionShapeIsNotFactReusable() {
        CheckDefinition base = DemoSeeder.exampleCheck(10_000_000);
        CheckDefinition other = new CheckDefinition(base.name(), base.asOf(), base.params(),
                List.of(new Condition("c1", FactType.TURNOVER, "2024", Operator.GT, "${turnoverThreshold}", true),
                        base.conditions().get(1)), base.logic(), base.escalation());

        assertThat(CheckDiff.between(base, other).factsReusable()).isFalse();
    }
}

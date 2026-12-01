package com.mnjlabs.auditsim.engine;

import com.mnjlabs.auditsim.check.CheckDefinition.Logic;
import com.mnjlabs.auditsim.check.CheckDefinition.Operator;
import com.mnjlabs.auditsim.check.CompiledCheck.NumericCondition;
import com.mnjlabs.auditsim.check.CompiledCheck.ValidAtCondition;
import com.mnjlabs.auditsim.domain.FactType;
import com.mnjlabs.auditsim.domain.Method;
import com.mnjlabs.auditsim.domain.Truth;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static com.mnjlabs.auditsim.Facts.party;
import static com.mnjlabs.auditsim.Facts.registryNone;
import static com.mnjlabs.auditsim.Facts.turnover;
import static org.assertj.core.api.Assertions.assertThat;

class ConditionEvaluatorTest {

    private static final LocalDate AS_OF = LocalDate.of(2025, 12, 31);
    private final ConditionEvaluator evaluator = new ConditionEvaluator();
    private final NumericCondition gt10m = new NumericCondition("c1", FactType.TURNOVER, "2025", Operator.GT,
            BigDecimal.valueOf(10_000_000), true);
    private final ValidAtCondition validAt = new ValidAtCondition("c2", FactType.INTERESTED_PARTY, AS_OF);

    @Test
    void numericThresholdIsStrict() {
        assertThat(evaluator.evaluate(gt10m, List.of(turnover(12_000_000, true))).status()).isEqualTo(Truth.TRUE);
        assertThat(evaluator.evaluate(gt10m, List.of(turnover(10_000_000, true))).status()).isEqualTo(Truth.FALSE);
        assertThat(evaluator.evaluate(gt10m, List.of(turnover(8_000_000, true))).status()).isEqualTo(Truth.FALSE);
    }

    @Test
    void unverifiedValueIsNotProof() {
        ConditionResult r = evaluator.evaluate(gt10m, List.of(turnover(11_000_000, false)));
        assertThat(r.status()).isEqualTo(Truth.UNKNOWN);
        assertThat(r.explanation()).contains("not verified");
    }

    @Test
    void missingValueIsUnknownNotFalse() {
        assertThat(evaluator.evaluate(gt10m, List.of()).status()).isEqualTo(Truth.UNKNOWN);
    }

    @Test
    void fileA_structuredIntervalCoveringTheDateIsTrue() {
        var r = evaluator.evaluate(validAt, List.of(party(Method.STRUCTURED, true, LocalDate.of(2019, 4, 1), null)));
        assertThat(r.status()).isEqualTo(Truth.TRUE);
        assertThat(r.method()).isEqualTo(Method.STRUCTURED);
    }

    @Test
    void fileB_undatedTextMentionIsUnknownAndSaysWhatIsMissing() {
        var r = evaluator.evaluate(validAt, List.of(party(Method.TEXT_RULE, false, null, null)));
        assertThat(r.status()).isEqualTo(Truth.UNKNOWN);
        assertThat(r.explanation()).contains("without a date").contains("2025-12-31");
        assertThat(r.quote()).isEqualTo("quote");
    }

    @Test
    void authoritativeRegistryNoneIsFalse() {
        assertThat(evaluator.evaluate(validAt, List.of(registryNone())).status()).isEqualTo(Truth.FALSE);
    }

    @Test
    void authoritativeIntervalEndingBeforeTheDateIsFalse() {
        var r = evaluator.evaluate(validAt, List.of(party(Method.STRUCTURED, true, LocalDate.of(2015, 1, 1), LocalDate.of(2018, 1, 1))));
        assertThat(r.status()).isEqualTo(Truth.FALSE);
    }

    @Test
    void nonAuthoritativeIntervalEndingBeforeTheDateIsOnlyUnknown() {
        var r = evaluator.evaluate(validAt, List.of(party(Method.TEXT_RULE, false, LocalDate.of(2015, 1, 1), LocalDate.of(2018, 1, 1))));
        assertThat(r.status()).isEqualTo(Truth.UNKNOWN);
    }

    @Test
    void mostTrustedEvidenceWins() {
        var r = evaluator.evaluate(validAt, List.of(
                party(Method.MODEL, false, LocalDate.of(2024, 1, 1), null),
                party(Method.STRUCTURED, true, LocalDate.of(2019, 1, 1), null)));
        assertThat(r.method()).isEqualTo(Method.STRUCTURED);
    }

    @Test
    void kleeneLogic() {
        assertThat(Logic3.combine(Logic.AND, List.of(Truth.TRUE, Truth.UNKNOWN))).isEqualTo(Truth.UNKNOWN);
        assertThat(Logic3.combine(Logic.AND, List.of(Truth.FALSE, Truth.UNKNOWN))).isEqualTo(Truth.FALSE);
        assertThat(Logic3.combine(Logic.AND, List.of(Truth.TRUE, Truth.TRUE))).isEqualTo(Truth.TRUE);
        assertThat(Logic3.combine(Logic.OR, List.of(Truth.UNKNOWN, Truth.TRUE))).isEqualTo(Truth.TRUE);
        assertThat(Logic3.combine(Logic.OR, List.of(Truth.FALSE, Truth.UNKNOWN))).isEqualTo(Truth.UNKNOWN);
        assertThat(Logic3.combine(Logic.OR, List.of(Truth.FALSE, Truth.FALSE))).isEqualTo(Truth.FALSE);
    }
}

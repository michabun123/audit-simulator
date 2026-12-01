package com.mnjlabs.auditsim.engine;

import com.mnjlabs.auditsim.check.CheckCompiler;
import com.mnjlabs.auditsim.check.CompiledCheck;
import com.mnjlabs.auditsim.demo.DemoSeeder;
import com.mnjlabs.auditsim.domain.Fact;
import com.mnjlabs.auditsim.domain.FactType;
import com.mnjlabs.auditsim.domain.Method;
import com.mnjlabs.auditsim.domain.Outcome;
import com.mnjlabs.auditsim.domain.Truth;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import static com.mnjlabs.auditsim.Facts.party;
import static com.mnjlabs.auditsim.Facts.turnover;
import static org.assertj.core.api.Assertions.assertThat;

class FileEvaluatorTest {

    private final FileEvaluator evaluator = new FileEvaluator(new ConditionEvaluator());
    private final CompiledCheck check = new CheckCompiler().compile(1, "K", 1, DemoSeeder.exampleCheck(10_000_000));

    /** Records escalations and returns scripted facts per tier. */
    static final class ScriptedProvider implements EvidenceProvider {
        final List<Method> calls = new ArrayList<>();
        final List<Fact> base;
        final Fact textFact;
        final Fact modelFact;

        ScriptedProvider(List<Fact> base, Fact textFact, Fact modelFact) {
            this.base = base;
            this.textFact = textFact;
            this.modelFact = modelFact;
        }

        @Override
        public List<Fact> escalate(String fileId, FactType type, Method extractor, RunContext ctx) {
            calls.add(extractor);
            List<Fact> out = new ArrayList<>(base);
            if (textFact != null) {
                out.add(textFact);
            }
            if (extractor == Method.MODEL && modelFact != null) {
                out.add(modelFact);
            }
            return out;
        }
    }

    @Test
    void fileC_belowThresholdShortCircuitsWithoutReadingAnyDocument() {
        ScriptedProvider p = new ScriptedProvider(List.of(turnover(8_000_000, true)), null, null);

        FileResult r = evaluator.evaluate("C", check, p.base, p, new RunContext(10, false));

        assertThat(r.outcome()).isEqualTo(Outcome.NO_MATCH);
        assertThat(r.conditions().get(1).status()).isEqualTo(Truth.SKIPPED);
        assertThat(p.calls).isEmpty();
        assertThat(r.needsReview()).isFalse();
    }

    @Test
    void fileA_structuredFactsDecideWithoutEscalation() {
        List<Fact> facts = List.of(turnover(12_000_000, true), party(Method.STRUCTURED, true, LocalDate.of(2019, 4, 1), null));
        ScriptedProvider p = new ScriptedProvider(facts, null, null);

        FileResult r = evaluator.evaluate("A", check, facts, p, new RunContext(10, false));

        assertThat(r.outcome()).isEqualTo(Outcome.MATCH);
        assertThat(p.calls).isEmpty();
        assertThat(r.needsReview()).isFalse();
    }

    @Test
    void fileB_escalatesTextThenModelAndStaysUnresolvedWithoutADate() {
        List<Fact> base = List.of(turnover(12_000_000, true));
        ScriptedProvider p = new ScriptedProvider(base, party(Method.TEXT_RULE, false, null, null),
                party(Method.MODEL, false, null, null));

        FileResult r = evaluator.evaluate("B", check, base, p, new RunContext(10, false));

        assertThat(p.calls).containsExactly(Method.TEXT_RULE, Method.MODEL);
        assertThat(r.outcome()).isEqualTo(Outcome.UNRESOLVED);
        assertThat(r.needsReview()).isTrue();
    }

    @Test
    void textRuleThatDecidesMeansTheModelIsNeverCalled() {
        List<Fact> base = List.of(turnover(12_000_000, true));
        ScriptedProvider p = new ScriptedProvider(base, party(Method.TEXT_RULE, false, LocalDate.of(2023, 2, 1), null), null);

        FileResult r = evaluator.evaluate("X", check, base, p, new RunContext(10, false));

        assertThat(p.calls).containsExactly(Method.TEXT_RULE);
        assertThat(r.outcome()).isEqualTo(Outcome.MATCH);
        assertThat(r.needsReview()).as("decided by unverified text evidence").isTrue();
    }
}

package com.mnjlabs.auditsim.engine;

import com.mnjlabs.auditsim.check.CheckDefinition.Logic;
import com.mnjlabs.auditsim.check.CompiledCheck;
import com.mnjlabs.auditsim.check.CompiledCheck.CompiledCondition;
import com.mnjlabs.auditsim.domain.Fact;
import com.mnjlabs.auditsim.domain.Method;
import com.mnjlabs.auditsim.domain.Outcome;
import com.mnjlabs.auditsim.domain.Truth;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * Evaluates one file against one check, spending effort only where it can change the outcome:
 * <ol>
 *   <li>evaluate every condition from facts already in the store (free);</li>
 *   <li>if the outcome is decided → stop; UNKNOWN conditions that did not matter are marked SKIPPED;</li>
 *   <li>otherwise escalate the UNKNOWN conditions <b>cheapest tier first across all of them</b>:
 *       deterministic text rules for every unknown condition, re-combine, and only then the local model;</li>
 *   <li>stop escalating the moment the outcome is decided.</li>
 * </ol>
 */
@Component
public class FileEvaluator {

    private static final List<Method> TIERS = List.of(Method.TEXT_RULE, Method.MODEL);

    private final ConditionEvaluator evaluator;

    public FileEvaluator(ConditionEvaluator evaluator) {
        this.evaluator = evaluator;
    }

    public FileResult evaluate(String fileId, CompiledCheck check, List<Fact> initialFacts, EvidenceProvider provider,
                               RunContext ctx) {
        List<Fact> facts = initialFacts;
        List<CompiledCondition> conds = check.conditions();
        List<ConditionResult> results = new ArrayList<>(conds.size());
        // DATA FIRST: evaluate every condition from facts already in the store — no I/O, no model.
        for (CompiledCondition c : conds) {
            results.add(evaluator.evaluate(c, facts));
        }
        // Three-valued combination: a single FALSE in an AND already decides the file (file C).
        Truth truth = combine(check.logic(), results);

        // Escalate only while the outcome is still UNKNOWN, cheapest tier across ALL conditions first:
        // RULES FIRST (text rules for every unknown condition), and only then AI (the model) — never the reverse.
        for (Method tier : TIERS) {
            // Outcome decided, or this tier not allowed by the check → no extraction work at all.
            if (truth != Truth.UNKNOWN || !allowed(check, tier)) {
                continue;
            }
            for (int i = 0; i < conds.size() && truth == Truth.UNKNOWN; i++) {
                CompiledCondition c = conds.get(i);
                // Escalate only conditions that are unknown AND whose fact this tier can produce.
                if (results.get(i).status() != Truth.UNKNOWN || !c.fact().extractableBy(tier)) {
                    continue;
                }
                // One extraction (cached per document set + extractor version), then re-evaluate this condition.
                facts = provider.escalate(fileId, c.fact(), tier, ctx);
                results.set(i, evaluator.evaluate(c, facts));
                // Stop the moment the file is decided: remaining conditions need no evidence.
                truth = combine(check.logic(), results);
            }
        }

        RunStats stats = ctx.stats();
        for (int i = 0; i < results.size(); i++) {
            ConditionResult r = results.get(i);
            if (truth != Truth.UNKNOWN && r.status() == Truth.UNKNOWN) {
                // Unknown but irrelevant: shown as SKIPPED — never stored as FALSE (matters when a threshold changes).
                results.set(i, r.skipped("not needed: outcome already decided"));
                stats.conditionsSkipped++;
            } else if (r.status() != Truth.UNKNOWN && (r.method() == Method.STRUCTURED || r.method() == Method.AUDITOR)) {
                // Decided straight from authoritative data — the "Data First" share of the work.
                stats.conditionsDecidedFromStore++;
            }
        }
        Outcome outcome = Outcome.of(truth);
        return new FileResult(fileId, outcome, needsReview(check.logic(), truth, results), List.copyOf(results));
    }

    private static Truth combine(Logic logic, List<ConditionResult> results) {
        return Logic3.combine(logic, results.stream().map(ConditionResult::status).toList());
    }

    private static boolean allowed(CompiledCheck check, Method tier) {
        return tier == Method.TEXT_RULE ? check.escalation().allowText() : check.escalation().allowModel();
    }

    /**
     * UNRESOLVED always needs a human. A decided outcome needs review when it rests on unverified evidence:
     * for "all must hold" outcomes (AND→TRUE, OR→FALSE) if ANY deciding condition is unverified; for
     * "one is enough" outcomes (AND→FALSE, OR→TRUE) only if NO deciding condition is verified.
     */
    static boolean needsReview(Logic logic, Truth truth, List<ConditionResult> results) {
        if (truth == Truth.UNKNOWN) {
            return true;
        }
        List<ConditionResult> deciding = results.stream().filter(r -> r.status() == truth).toList();
        boolean allMustHold = (logic == Logic.AND) == (truth == Truth.TRUE);
        return allMustHold
                ? deciding.stream().anyMatch(ConditionResult::decidedByUnverifiedFact)
                : deciding.stream().allMatch(ConditionResult::decidedByUnverifiedFact);
    }
}

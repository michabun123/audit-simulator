package com.mnjlabs.auditsim.check;

import com.mnjlabs.auditsim.check.CheckDefinition.Condition;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * What changed between two versions of a check, and whether the Fact Store can be reused as-is.
 * This is the first thing to verify before relying on the saving mechanism.
 *
 * @param factsReusable true when only rule parameters (thresholds) or names changed: same facts, same periods,
 *                      same operators, same as-of date → re-evaluation needs no new extraction
 *                      (except for files that were never escalated before — the "delta band")
 */
public record CheckDiff(List<String> changes, boolean factsReusable, List<String> notes) {

    public static CheckDiff between(CheckDefinition prev, CheckDefinition next) {
        List<String> changes = new ArrayList<>();
        List<String> notes = new ArrayList<>();
        boolean reusable = true;

        if (!Objects.equals(prev.name(), next.name())) {
            changes.add("name changed");
        }
        if (!Objects.equals(prev.asOf(), next.asOf())) {
            changes.add("asOf " + prev.asOf() + " → " + next.asOf());
            notes.add("as-of date changed: temporal conditions are re-evaluated against stored validity intervals; "
                    + "undated evidence stays UNKNOWN");
        }
        Map<String, Object> p0 = prev.params() != null ? prev.params() : Map.of();
        Map<String, Object> p1 = next.params() != null ? next.params() : Map.of();
        for (String k : union(p0, p1)) {
            if (!Objects.equals(String.valueOf(p0.get(k)), String.valueOf(p1.get(k)))) {
                changes.add("param " + k + ": " + p0.get(k) + " → " + p1.get(k));
            }
        }
        if (prev.logic() != next.logic()) {
            changes.add("logic " + prev.logic() + " → " + next.logic());
            notes.add("logic changed: conditions skipped before may now be needed (extraction for those files)");
        }
        if (prev.conditions().size() != next.conditions().size()) {
            changes.add("conditions " + prev.conditions().size() + " → " + next.conditions().size());
            reusable = false;
        } else {
            for (int i = 0; i < prev.conditions().size(); i++) {
                Condition a = prev.conditions().get(i);
                Condition b = next.conditions().get(i);
                boolean sameShape = a.fact() == b.fact() && Objects.equals(a.period(), b.period())
                        && a.op() == b.op() && a.requireVerified() == b.requireVerified();
                if (!sameShape) {
                    changes.add("condition " + b.id() + " changed fact/period/operator/verification");
                    reusable = false;
                } else if (!Objects.equals(a.value(), b.value())) {
                    changes.add("condition " + b.id() + " value " + a.value() + " → " + b.value());
                }
            }
        }
        if (reusable) {
            notes.add("facts reusable: re-evaluation is a pure rule recomputation; new extraction only for files whose "
                    + "previously skipped conditions now matter (e.g. a lowered threshold)");
        } else {
            notes.add("condition shape changed: facts for unchanged conditions are reused; new fact types/periods "
                    + "are extracted on demand");
        }
        return new CheckDiff(changes, reusable, notes);
    }

    private static List<String> union(Map<String, Object> a, Map<String, Object> b) {
        List<String> keys = new ArrayList<>(a.keySet());
        b.keySet().stream().filter(k -> !a.containsKey(k)).forEach(keys::add);
        return keys;
    }
}

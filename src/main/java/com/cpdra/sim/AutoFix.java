package com.cpdra.sim;

import com.cpdra.analysis.RiskReport;

import java.util.ArrayList;
import java.util.List;

/**
 * "Apply the whole plan": takes the best fix action, applies it in the simulator, re-plans on the new state,
 * and repeats. Re-planning after every step matters: once log4j is upgraded through a parent property, the
 * separate log4j fixes for the children disappear instead of being applied twice.
 */
public final class AutoFix {

    /** The outcome: what was applied, the edits for the patch generator, and the simulated end state. */
    public record Result(List<FixPlanner.FixAction> applied, List<PomEdit> edits, RiskReport before, RiskReport after) {
    }

    private AutoFix() {
    }

    public static Result run(RiskReport report, int maxActions) {
        WhatIfSimulator sim = new WhatIfSimulator(report);
        List<FixPlanner.FixAction> applied = new ArrayList<>();
        for (int i = 0; i < maxActions; i++) {
            List<FixPlanner.FixAction> plan = new FixPlanner(sim).plan(1);
            if (plan.isEmpty()) break;
            FixPlanner.FixAction best = plan.get(0);
            // never apply a step that makes things worse overall
            if (best.delta().getOverallAfter() > best.delta().getOverallBefore() || best.delta().totalScoreDrop() < 0) break;
            if (sim.execute(best.command()) == null) break;
            applied.add(best);
        }
        return new Result(applied, sim.allEdits(), report, sim.current());
    }
}

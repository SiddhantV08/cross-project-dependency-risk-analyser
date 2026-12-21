package com.cpdra.risk.rules;

import com.cpdra.graph.CyclicGroup;
import com.cpdra.graph.Edge;
import com.cpdra.risk.AbstractRiskRule;
import com.cpdra.risk.AnalysisContext;
import com.cpdra.risk.RiskFinding;
import com.cpdra.risk.Severity;

import java.util.ArrayList;
import java.util.List;

/**
 * Finds projects that depend on each other in a circle (A -> B -> C -> A).
 *
 * ONE finding per tangled group (strongly connected component), listing every member and every
 * elementary loop, instead of version 1's one duplicate finding per member. The fix names the
 * concrete dependencies to remove (greedy feedback arc set).
 * Severity: HIGH for a group of 2 projects, CRITICAL for 3 or more.
 */
public class CircularDependencyRule extends AbstractRiskRule {

    public static final String ID = "circular-dependency";

    public CircularDependencyRule() {
        super(ID, "Circular dependency",
                "Projects that depend on each other in a loop cannot be built, tested or released one at a time.");
    }

    @Override
    protected void findRisks(AnalysisContext ctx, List<RiskFinding> results) {
        for (CyclicGroup group : ctx.getGraph().getCyclicGroups()) {
            List<String> members = group.getMembers();
            List<String> loops = new ArrayList<>();
            for (List<String> cycle : group.getCycles()) {
                StringBuilder loop = new StringBuilder();
                for (String key : cycle) loop.append(nameOf(ctx, key)).append(" -> ");
                loop.append(nameOf(ctx, cycle.get(0)));
                loops.add(loop.toString());
            }
            List<String> cuts = new ArrayList<>();
            for (Edge e : group.getSuggestedCuts()) {
                cuts.add(nameOf(ctx, e.from()) + " -> " + nameOf(ctx, e.to()));
            }
            Severity severity = members.size() == 2 ? Severity.HIGH : Severity.CRITICAL;
            String problem = members.size() + " projects are tangled in " + group.getCycles().size()
                    + (group.getCycles().size() == 1 ? " loop: " : " loops: ") + String.join("; ", loops)
                    + (group.isCapped() ? " (and more, list capped)" : "");
            String fix = "Remove " + (cuts.size() == 1 ? "this dependency" : "these " + cuts.size() + " dependencies")
                    + " to break every loop: " + String.join(", ", cuts)
                    + ". Move the code they need into a new shared module that depends on neither side.";
            results.add(finding(severity)
                    .project(members.get(0))
                    .relatedProjects(members)
                    .evidence(group.getCycles().isEmpty() ? members : group.getCycles().get(0))
                    .problem(problem)
                    .fix(fix)
                    .build());
        }
    }
}

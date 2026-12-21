package com.cpdra.sim;

import com.cpdra.analysis.RiskReport;
import com.cpdra.analysis.Workspace;
import com.cpdra.graph.CyclicGroup;
import com.cpdra.graph.Edge;
import com.cpdra.model.Dependency;
import com.cpdra.model.Project;
import com.cpdra.model.Version;
import com.cpdra.risk.RiskFinding;
import com.cpdra.risk.rules.VersionConflictRule;
import com.cpdra.risk.rules.VulnerableLibraryRule;
import com.cpdra.vuln.VulnerabilityEntry;
import com.cpdra.vuln.VulnerabilitySource;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Builds a ranked fix plan: "which few changes remove the most risk for the least work?"
 *
 * <ol>
 *   <li>Candidate actions are derived from the findings: one upgrade per vulnerable or conflicting library
 *       (to a version that is safe AND at least the newest one in use), and one "cut these edges" per loop.</li>
 *   <li>Each candidate is RUN in the what-if simulator, so the expected drop is computed, not guessed.
 *       One action often resolves several findings (a parent-pom property bump fixes every child).</li>
 *   <li>Actions are ranked by risk removed per unit of effort.</li>
 * </ol>
 */
public final class FixPlanner {

    /** One ranked recommendation. */
    public record FixAction(WhatIfCommand command, List<PomEdit> edits, double effort, SimulationDelta delta) {

        /** Sum of project score drops. */
        public int riskRemoved() {
            return delta.totalScoreDrop();
        }

        public double priority() {
            return riskRemoved() / Math.max(1.0, effort);
        }

        public Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("action", command.describe());
            m.put("effort", effort);
            m.put("riskRemoved", riskRemoved());
            m.put("priority", Math.round(priority() * 10) / 10.0);
            m.put("overallBefore", delta.getOverallBefore());
            m.put("overallAfter", delta.getOverallAfter());
            m.put("findingsResolved", delta.getResolved().size());
            m.put("findingsIntroduced", delta.getIntroduced().size());
            List<Object> e = new ArrayList<>();
            for (PomEdit pe : edits) e.add(pe.describe());
            m.put("edits", e);
            m.put("resolved", delta.toMap().get("resolvedFindings"));
            return m;
        }
    }

    private final WhatIfSimulator simulator;

    public FixPlanner(RiskReport report) {
        this.simulator = new WhatIfSimulator(report);
    }

    public FixPlanner(WhatIfSimulator simulator) {
        this.simulator = simulator;
    }

    /** The plan for the simulator's current state, best first; actions that remove no risk are dropped. */
    public List<FixAction> plan(int max) {
        RiskReport from = simulator.current();
        List<FixAction> actions = new ArrayList<>();
        for (WhatIfCommand c : candidates(from)) {
            WhatIfSimulator.Step step = simulator.evaluate(from, c);
            if (step == null) continue;
            SimulationDelta d = SimulationDelta.between(from, step.report());
            if (d.totalScoreDrop() <= 0 && d.getResolved().isEmpty()) continue;
            actions.add(new FixAction(c, step.edits(), c.effort(from.getWorkspace()), d));
        }
        actions.sort(Comparator.comparingDouble(FixAction::priority).reversed()
                .thenComparing(Comparator.comparingInt((FixAction a) -> a.delta().getResolved().size()).reversed())
                .thenComparing(a -> a.command().describe()));
        return actions.size() > max ? new ArrayList<>(actions.subList(0, max)) : actions;
    }

    /** Candidate commands derived from the report's findings. */
    public static List<WhatIfCommand> candidates(RiskReport report) {
        Workspace ws = report.getWorkspace();
        VulnerabilitySource vulns = ws.getVulnerabilities() == null
                ? com.cpdra.vuln.VulnerabilityDatabase.getInstance() : ws.getVulnerabilities();

        // library -> the version every user should move to (max of "safe" and "newest in use")
        Map<String, Version> targets = new LinkedHashMap<>();
        for (RiskFinding f : report.getFindings()) {
            if (f.getLibraryKey() == null || f.getVersion() == null) continue;
            Version current = Version.parseOrNull(f.getVersion());
            if (current == null) continue;
            Version target = null;
            if (VulnerableLibraryRule.ID.equals(f.getRuleId())) {
                target = safeVersion(vulns, f.getLibraryKey(), current);
            } else if (VersionConflictRule.ID.equals(f.getRuleId())) {
                target = Version.parseOrNull(f.getFixVersion());
                if (target != null) {
                    // do not "unify" onto a vulnerable version
                    Version safe = safeVersion(vulns, f.getLibraryKey(), target);
                    if (safe != null && safe.isNewerThan(target)) target = safe;
                }
            }
            if (target != null) targets.merge(f.getLibraryKey(), target, (a, b) -> a.isNewerThan(b) ? a : b);
        }
        // a direct user on an even newer version should not be downgraded
        for (Map.Entry<String, Version> e : targets.entrySet()) {
            for (Project p : ws.getProjects()) {
                for (Dependency d : p.getDependencies()) {
                    if (d.getKey().equals(e.getKey()) && d.getVersion() != null && d.getVersion().isNewerThan(e.getValue())
                            && vulns.findFor(e.getKey(), d.getVersion()).isEmpty()) {
                        e.setValue(d.getVersion());
                    }
                }
            }
        }
        List<WhatIfCommand> out = new ArrayList<>();
        for (Map.Entry<String, Version> e : targets.entrySet()) {
            out.add(new Commands.BumpLibrary(e.getKey(), e.getValue().getText()));
        }

        // loops: cut the suggested edges (all of them, so the loop is really broken)
        for (CyclicGroup g : report.getGraph().getCyclicGroups()) {
            List<WhatIfCommand> cuts = new ArrayList<>();
            for (Edge edge : g.getSuggestedCuts()) cuts.add(new Commands.CutEdge(edge.from(), edge.to()));
            if (cuts.size() == 1) {
                out.add(cuts.get(0));
            } else if (!cuts.isEmpty()) {
                out.add(new Commands.All("Break the loop " + names(g.getMembers()) + " by cutting " + cuts.size()
                        + " dependencies", cuts));
            }
        }
        return out;
    }

    /**
     * The smallest version at or above every fix needed for {@code current}, that has no known vulnerability
     * itself. Null if there is no such version in the data.
     */
    public static Version safeVersion(VulnerabilitySource vulns, String libraryKey, Version current) {
        Version candidate = current;
        for (int round = 0; round < 10; round++) {
            List<VulnerabilityEntry> hits = vulns.findFor(libraryKey, candidate);
            if (hits.isEmpty()) return candidate == current ? null : candidate;
            Version next = null;
            for (VulnerabilityEntry v : hits) {
                Version fix = v.fixFor(candidate);
                if (fix == null) return null; // no fix known: cannot plan an upgrade
                if (next == null || fix.isNewerThan(next)) next = fix;
            }
            if (!next.isNewerThan(candidate)) return null;
            candidate = sameFlavour(current, next, vulns, libraryKey);
        }
        return null;
    }

    /**
     * Keeps a library's flavour suffix: a guava "31.1-jre" user should get "32.0.0-jre", not the "-android"
     * build that a vulnerability database happens to list as the fix.
     */
    static Version sameFlavour(Version current, Version fix, VulnerabilitySource vulns, String libraryKey) {
        String cur = current.getText();
        String fx = fix.getText();
        for (String[] pair : new String[][]{{"-jre", "-android"}, {"-android", "-jre"}}) {
            if (cur.endsWith(pair[0]) && fx.endsWith(pair[1])) {
                Version same = Version.parseOrNull(fx.substring(0, fx.length() - pair[1].length()) + pair[0]);
                if (same != null && !same.isOlderThan(fix)) return same;
            }
        }
        return fix;
    }

    private static String names(List<String> keys) {
        List<String> out = new ArrayList<>();
        for (String k : keys) out.add(Commands.artifact(k));
        return String.join(" / ", out);
    }
}

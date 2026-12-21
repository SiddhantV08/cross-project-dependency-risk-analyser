package com.cpdra.sim;

import com.cpdra.analysis.ProjectScore;
import com.cpdra.analysis.RiskReport;
import com.cpdra.risk.RiskFinding;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Before/after comparison of two analyses: scores per project and which findings disappeared or appeared.
 * Findings are matched by their stable fingerprint.
 */
public final class SimulationDelta {

    /** One row of the before/after table. */
    public record ProjectChange(String key, String name, int before, int after) {
        public int change() {
            return after - before;
        }
    }

    private final int overallBefore;
    private final int overallAfter;
    private final List<ProjectChange> projects;
    private final List<RiskFinding> resolved;
    private final List<RiskFinding> introduced;

    private SimulationDelta(int overallBefore, int overallAfter, List<ProjectChange> projects,
                            List<RiskFinding> resolved, List<RiskFinding> introduced) {
        this.overallBefore = overallBefore;
        this.overallAfter = overallAfter;
        this.projects = List.copyOf(projects);
        this.resolved = List.copyOf(resolved);
        this.introduced = List.copyOf(introduced);
    }

    public static SimulationDelta between(RiskReport before, RiskReport after) {
        Map<String, ProjectScore> afterScores = new LinkedHashMap<>();
        for (ProjectScore s : after.getScores()) afterScores.put(s.getProject().getKey(), s);
        List<ProjectChange> rows = new ArrayList<>();
        for (ProjectScore b : before.getScores()) {
            ProjectScore a = afterScores.get(b.getProject().getKey());
            rows.add(new ProjectChange(b.getProject().getKey(), b.getProject().getName(), b.getScore(),
                    a == null ? 0 : a.getScore()));
        }
        Set<String> beforeIds = fingerprints(before.getFindings());
        Set<String> afterIds = fingerprints(after.getFindings());
        List<RiskFinding> resolved = new ArrayList<>();
        for (RiskFinding f : before.getFindings()) if (!afterIds.contains(f.getFingerprint())) resolved.add(f);
        List<RiskFinding> introduced = new ArrayList<>();
        for (RiskFinding f : after.getFindings()) if (!beforeIds.contains(f.getFingerprint())) introduced.add(f);
        return new SimulationDelta(before.getOverallScore(), after.getOverallScore(), rows, resolved, introduced);
    }

    private static Set<String> fingerprints(List<RiskFinding> findings) {
        Set<String> ids = new LinkedHashSet<>();
        for (RiskFinding f : findings) ids.add(f.getFingerprint());
        return ids;
    }

    public int getOverallBefore() { return overallBefore; }
    public int getOverallAfter() { return overallAfter; }
    public List<ProjectChange> getProjects() { return projects; }
    public List<RiskFinding> getResolved() { return resolved; }
    public List<RiskFinding> getIntroduced() { return introduced; }

    /** Sum of all project score drops (rises count negative): the fix plan's "risk removed". */
    public int totalScoreDrop() {
        int sum = 0;
        for (ProjectChange c : projects) sum += c.before() - c.after();
        return sum;
    }

    public int overallDrop() {
        return overallBefore - overallAfter;
    }

    public Map<String, Object> toMap() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("overallBefore", overallBefore);
        m.put("overallAfter", overallAfter);
        List<Object> rows = new ArrayList<>();
        for (ProjectChange c : projects) {
            if (c.change() == 0) continue;
            Map<String, Object> r = new LinkedHashMap<>();
            r.put("project", c.key());
            r.put("before", c.before());
            r.put("after", c.after());
            rows.add(r);
        }
        m.put("projects", rows);
        m.put("resolvedFindings", ids(resolved));
        m.put("newFindings", ids(introduced));
        return m;
    }

    private static List<Object> ids(List<RiskFinding> list) {
        List<Object> out = new ArrayList<>();
        for (RiskFinding f : list) out.add(f.getFingerprint());
        return out;
    }
}

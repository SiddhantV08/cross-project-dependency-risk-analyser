package com.cpdra.policy;

import com.cpdra.analysis.ProjectScore;
import com.cpdra.risk.RiskFinding;
import com.cpdra.risk.Severity;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Checks the policy's gates against a finished analysis, like a CI "quality gate".
 * Results are plain maps (name, passed, detail) so reports can show them without knowing this package.
 */
public final class PolicyGates {

    private PolicyGates() {
    }

    public static List<Map<String, Object>> evaluate(Policy policy, int overall, List<ProjectScore> scores,
                                                     List<RiskFinding> findings) {
        List<Map<String, Object>> out = new ArrayList<>();
        if (policy == null || !policy.hasGates()) return out;
        if (policy.getMaxOverallScore() != null) {
            int max = policy.getMaxOverallScore();
            out.add(gate("Overall score at most " + max, overall <= max, "overall score is " + overall));
        }
        for (Policy.ProjectGate g : policy.getProjectGates()) {
            List<String> over = new ArrayList<>();
            int matched = 0;
            for (ProjectScore s : scores) {
                String key = s.getProject().getKey();
                if (!Policy.matches(g.pattern(), key) && !Policy.matches(g.pattern(), s.getProject().getArtifactId())) continue;
                matched++;
                if (s.getScore() > g.max()) over.add(s.getProject().getArtifactId() + " (" + s.getScore() + ")");
            }
            String detail = matched == 0 ? "no project matches \"" + g.pattern() + "\""
                    : over.isEmpty() ? matched + " project(s) checked" : "over the limit: " + String.join(", ", over);
            out.add(gate("Projects \"" + g.pattern() + "\" score at most " + g.max(), over.isEmpty(), detail));
        }
        for (Map.Entry<Severity, Integer> e : policy.getMaxFindings().entrySet()) {
            long count = findings.stream().filter(f -> f.getSeverity() == e.getKey()).count();
            out.add(gate("At most " + e.getValue() + " " + e.getKey() + " finding(s)", count <= e.getValue(),
                    count + " found"));
        }
        return out;
    }

    private static Map<String, Object> gate(String name, boolean passed, String detail) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("gate", name);
        m.put("passed", passed);
        m.put("detail", detail);
        return m;
    }

    public static boolean anyFailed(List<Map<String, Object>> gates) {
        for (Map<String, Object> g : gates) if (Boolean.FALSE.equals(g.get("passed"))) return true;
        return false;
    }
}

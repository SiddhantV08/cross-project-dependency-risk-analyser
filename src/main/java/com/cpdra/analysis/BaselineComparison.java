package com.cpdra.analysis;

import com.cpdra.risk.RiskFinding;
import com.cpdra.risk.Severity;
import com.cpdra.util.Json;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Compares this run with an earlier JSON report ({@code --json}), using the stable finding fingerprints:
 * <ul>
 *   <li><b>new</b>: findings that were not there before (CI can fail on these only, with --fail-on-new);</li>
 *   <li><b>resolved</b>: findings that disappeared;</li>
 *   <li><b>unchanged</b>: findings that are still there.</li>
 * </ul>
 * Immutable.
 */
public final class BaselineComparison {

    /** A finding from the old report (only what the JSON keeps). */
    public record OldFinding(String fingerprint, Severity severity, String ruleId, String project, String problem) {
    }

    private final String baselineName;
    private final int baselineOverall;
    private final List<RiskFinding> newFindings;
    private final List<RiskFinding> unchanged;
    private final List<OldFinding> resolved;

    private BaselineComparison(String baselineName, int baselineOverall, List<RiskFinding> newFindings,
                               List<RiskFinding> unchanged, List<OldFinding> resolved) {
        this.baselineName = baselineName;
        this.baselineOverall = baselineOverall;
        this.newFindings = List.copyOf(newFindings);
        this.unchanged = List.copyOf(unchanged);
        this.resolved = List.copyOf(resolved);
    }

    /** Reads an earlier report written with --json. Throws IOException if it isn't one. */
    public static BaselineComparison compare(RiskReport current, Path baselineJson) throws IOException {
        Map<String, Object> root;
        try {
            root = Json.parseObject(Files.readString(baselineJson, StandardCharsets.UTF_8));
        } catch (RuntimeException e) {
            throw new IOException("baseline " + baselineJson + " is not a JSON report (" + e.getMessage() + ")");
        }
        String schema = Json.str(root, "schema");
        if (schema == null || !schema.startsWith("cpdra-report/")) {
            throw new IOException("baseline " + baselineJson + " is not a report written with --json");
        }
        Map<String, OldFinding> old = new LinkedHashMap<>();
        for (Object f : Json.arr(root, "findings")) {
            String fp = Json.str(f, "fingerprint");
            if (fp == null) continue;
            Severity sev = Severity.parse(Json.str(f, "severity"));
            old.put(fp, new OldFinding(fp, sev, Json.str(f, "ruleId"), Json.str(f, "project"), Json.str(f, "problem")));
        }
        // a finding that is suppressed now is not "new"
        for (Object f : Json.arr(root, "suppressed")) {
            String fp = Json.str(f, "fingerprint");
            if (fp != null) old.putIfAbsent(fp, new OldFinding(fp, Severity.parse(Json.str(f, "severity")),
                    Json.str(f, "ruleId"), Json.str(f, "project"), Json.str(f, "problem")));
        }
        return compare(current, old, baselineJson.getFileName().toString(), (int) Json.num(root,
                "overallScore", -1));
    }

    static BaselineComparison compare(RiskReport current, Map<String, OldFinding> old, String name, int oldOverall) {
        List<RiskFinding> added = new ArrayList<>();
        List<RiskFinding> same = new ArrayList<>();
        Map<String, OldFinding> gone = new LinkedHashMap<>(old);
        for (RiskFinding f : current.getFindings()) {
            if (gone.remove(f.getFingerprint()) != null) same.add(f);
            else added.add(f);
        }
        for (var s : current.getSuppressed()) gone.remove(s.finding().getFingerprint());
        return new BaselineComparison(name, oldOverall, added, same, new ArrayList<>(gone.values()));
    }

    public String getBaselineName() { return baselineName; }
    public int getBaselineOverall() { return baselineOverall; }
    public List<RiskFinding> getNewFindings() { return newFindings; }
    public List<RiskFinding> getUnchanged() { return unchanged; }
    public List<OldFinding> getResolved() { return resolved; }

    /** Is any NEW finding at least this severe? */
    public boolean hasNewAtLeast(Severity level) {
        for (RiskFinding f : newFindings) if (f.getSeverity().isAtLeast(level)) return true;
        return false;
    }

    public String summary() {
        return newFindings.size() + " new, " + resolved.size() + " resolved, " + unchanged.size()
                + " unchanged since " + baselineName;
    }

    public Map<String, Object> toMap() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("baseline", baselineName);
        if (baselineOverall >= 0) m.put("baselineOverallScore", baselineOverall);
        List<Object> added = new ArrayList<>();
        for (RiskFinding f : newFindings) added.add(f.getFingerprint());
        m.put("new", added);
        List<Object> res = new ArrayList<>();
        for (OldFinding f : resolved) {
            res.add(Json.map("fingerprint", f.fingerprint(), "severity", f.severity() == null ? null : f.severity().name(),
                    "ruleId", f.ruleId(), "project", f.project(), "problem", f.problem()));
        }
        m.put("resolved", res);
        m.put("unchangedCount", unchanged.size());
        return m;
    }
}

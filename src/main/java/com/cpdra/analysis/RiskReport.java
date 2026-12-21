package com.cpdra.analysis;

import com.cpdra.config.AnalysisConfig;
import com.cpdra.config.SuppressionFile;
import com.cpdra.graph.DependencyGraph;
import com.cpdra.risk.RiskFinding;
import com.cpdra.risk.Severity;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/** Everything one analysis run produced. Read-only once created. */
public final class RiskReport {

    private final Workspace workspace;
    private final DependencyGraph graph;
    private final AnalysisConfig config;
    private final List<RiskFinding> findings;
    private final List<SuppressionFile.Suppressed> suppressed;
    private final List<ProjectScore> scores;
    private final List<String> warnings;
    private final int overallScore;
    private final MonteCarloResult monteCarlo;
    private final String vulnerabilitySource;
    private final LocalDateTime createdAt;
    private final BaselineComparison baseline;   // null unless --baseline was given
    private final List<Map<String, Object>> fixPlan; // empty unless a fix plan was computed (plain maps: no sim dependency)
    private final Map<String, Object> insights;      // null unless --insights (see Insights)
    private List<Map<String, Object>> policyGates = List.of(); // set once, right after construction

    public RiskReport(Workspace workspace, DependencyGraph graph, AnalysisConfig config, List<RiskFinding> findings,
                      List<SuppressionFile.Suppressed> suppressed, List<ProjectScore> scores, List<String> warnings,
                      int overallScore, MonteCarloResult monteCarlo, String vulnerabilitySource) {
        this.workspace = workspace;
        this.graph = graph;
        this.config = config;
        List<RiskFinding> sorted = new ArrayList<>(findings);
        // worst first, then by project, then by fingerprint: a stable order makes reports diff-able
        sorted.sort(Comparator.comparing(RiskFinding::getSeverity).reversed()
                .thenComparing(f -> f.getProjectKey() == null ? "" : f.getProjectKey())
                .thenComparing(RiskFinding::getRuleId)
                .thenComparing(RiskFinding::getFingerprint));
        this.findings = List.copyOf(sorted);
        this.suppressed = List.copyOf(suppressed);
        List<ProjectScore> sortedScores = new ArrayList<>(scores);
        sortedScores.sort(Comparator.comparingInt(ProjectScore::getScore).reversed()
                .thenComparing(s -> s.getProject().getName()));
        this.scores = List.copyOf(sortedScores);
        this.warnings = List.copyOf(warnings);
        this.overallScore = overallScore;
        this.monteCarlo = monteCarlo;
        this.vulnerabilitySource = vulnerabilitySource;
        this.createdAt = LocalDateTime.now();
        this.baseline = null;
        this.fixPlan = List.of();
        this.insights = null;
    }

    private RiskReport(RiskReport r, BaselineComparison baseline, List<Map<String, Object>> fixPlan,
                       Map<String, Object> insights) {
        this.workspace = r.workspace;
        this.graph = r.graph;
        this.config = r.config;
        this.findings = r.findings;
        this.suppressed = r.suppressed;
        this.scores = r.scores;
        this.warnings = r.warnings;
        this.overallScore = r.overallScore;
        this.monteCarlo = r.monteCarlo;
        this.vulnerabilitySource = r.vulnerabilitySource;
        this.createdAt = r.createdAt;
        this.baseline = baseline;
        this.fixPlan = List.copyOf(fixPlan);
        this.insights = insights;
        this.policyGates = r.policyGates;
    }

    /** Attaches the policy gate results (called once by the analyzer before the report is published). */
    public RiskReport withPolicyGates(List<Map<String, Object>> gates) {
        RiskReport copy = new RiskReport(this, baseline, fixPlan, insights);
        copy.policyGates = List.copyOf(gates);
        return copy;
    }

    /** Policy gates (name, passed, detail); empty without a policy file. */
    public List<Map<String, Object>> getPolicyGates() { return policyGates; }

    /** The same report with a comparison against an earlier run attached (reports are immutable). */
    public RiskReport withBaseline(BaselineComparison comparison) {
        return new RiskReport(this, comparison, fixPlan, insights);
    }

    /** The same report with a ranked fix plan attached (see com.cpdra.sim.FixPlanner). */
    public RiskReport withFixPlan(List<Map<String, Object>> plan) {
        return new RiskReport(this, baseline, plan, insights);
    }

    /** The same report with informational insights attached (licenses, change coupling). */
    public RiskReport withInsights(Map<String, Object> extra) {
        return new RiskReport(this, baseline, fixPlan, extra);
    }

    public Map<String, Object> getInsights() {
        return insights;
    }

    public List<Map<String, Object>> getFixPlan() { return fixPlan; }

    public BaselineComparison getBaseline() { return baseline; }

    public String getSourceName() { return workspace.getSourceName(); }
    public Workspace getWorkspace() { return workspace; }
    public DependencyGraph getGraph() { return graph; }
    public AnalysisConfig getConfig() { return config; }
    public List<RiskFinding> getFindings() { return findings; }
    public List<SuppressionFile.Suppressed> getSuppressed() { return suppressed; }
    public List<ProjectScore> getScores() { return scores; }
    public List<String> getWarnings() { return warnings; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    /** Blend of the worst project and the weighted mean (docs/SCORING.md). */
    public int getOverallScore() { return overallScore; }
    public MonteCarloResult getMonteCarlo() { return monteCarlo; }
    public String getVulnerabilitySource() { return vulnerabilitySource; }

    public ProjectScore getScoreFor(String projectKey) {
        for (ProjectScore s : scores) {
            if (s.getProject().getKey().equals(projectKey)) return s;
        }
        return null;
    }

    public Map<Severity, Integer> countBySeverity() {
        Map<Severity, Integer> counts = new EnumMap<>(Severity.class);
        for (Severity s : Severity.values()) counts.put(s, 0);
        for (RiskFinding f : findings) counts.merge(f.getSeverity(), 1, Integer::sum);
        return counts;
    }

    /** The worst severity among the findings, or null if there are none. */
    public Severity worstSeverity() {
        Severity worst = null;
        for (RiskFinding f : findings) if (worst == null || f.getSeverity().isAtLeast(worst)) worst = f.getSeverity();
        return worst;
    }

    public long countProjectsAt(RiskLevel level) {
        return scores.stream().filter(s -> s.getLevel() == level).count();
    }
}

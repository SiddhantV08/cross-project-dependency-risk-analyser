package com.cpdra.export;

import com.cpdra.analysis.MonteCarloResult;
import com.cpdra.analysis.ProjectScore;
import com.cpdra.analysis.RiskReport;
import com.cpdra.config.SuppressionFile;
import com.cpdra.graph.CyclicGroup;
import com.cpdra.graph.DependencyGraph;
import com.cpdra.graph.Edge;
import com.cpdra.graph.ProjectMetrics;
import com.cpdra.model.Dependency;
import com.cpdra.model.Project;
import com.cpdra.risk.RiskFinding;
import com.cpdra.risk.Severity;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Turns a report into plain maps and lists (the JSON data model, schema "cpdra-report/2").
 * Used by the JSON exporter, the interactive HTML report (embedded data) and as baseline input.
 */
public final class ReportJson {

    public static final String SCHEMA = "cpdra-report/2";
    public static final String TOOL_VERSION = "2.0.0";

    private ReportJson() {
    }

    public static Map<String, Object> toMap(RiskReport report) {
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("schema", SCHEMA);
        root.put("tool", Map.of("name", "Cross-Project Dependency Risk Analyser", "version", TOOL_VERSION));
        root.put("source", report.getSourceName());
        root.put("createdAt", report.getCreatedAt().withNano(0).toString());
        root.put("overallScore", report.getOverallScore());
        Map<String, Object> counts = new LinkedHashMap<>();
        for (Map.Entry<Severity, Integer> e : report.countBySeverity().entrySet()) counts.put(e.getKey().name(), e.getValue());
        root.put("counts", counts);
        root.put("vulnerabilitySource", report.getVulnerabilitySource());
        root.put("scoring", Map.of(
                "saturationK", report.getConfig().getSaturationK(),
                "propagationDecay", report.getConfig().getPropagationDecay(),
                "criticalityWeight", report.getConfig().getCriticalityWeight(),
                "overallMaxBlend", report.getConfig().getOverallMaxBlend(),
                "mediumFrom", report.getConfig().getMediumRiskFrom(),
                "highFrom", report.getConfig().getHighRiskFrom()));

        List<Object> projects = new ArrayList<>();
        for (ProjectScore s : report.getScores()) projects.add(project(s));
        root.put("projects", projects);

        List<Object> findings = new ArrayList<>();
        for (RiskFinding f : report.getFindings()) findings.add(f.toMap());
        root.put("findings", findings);

        List<Object> suppressed = new ArrayList<>();
        for (SuppressionFile.Suppressed s : report.getSuppressed()) {
            Map<String, Object> m = new LinkedHashMap<>(s.finding().toMap());
            m.put("suppressedReason", s.reason());
            if (s.expires() != null) m.put("suppressedUntil", s.expires().toString());
            suppressed.add(m);
        }
        root.put("suppressed", suppressed);
        if (report.getBaseline() != null) root.put("baselineComparison", report.getBaseline().toMap());
        if (!report.getFixPlan().isEmpty()) root.put("fixPlan", report.getFixPlan());
        if (report.getInsights() != null) root.put("insights", report.getInsights());
        if (!report.getPolicyGates().isEmpty()) root.put("policyGates", report.getPolicyGates());
        root.put("graph", graph(report));
        root.put("cycles", cycles(report.getGraph()));
        if (report.getMonteCarlo() != null) root.put("monteCarlo", monteCarlo(report.getMonteCarlo()));
        root.put("warnings", report.getWarnings());
        return root;
    }

    private static Map<String, Object> project(ProjectScore s) {
        Project p = s.getProject();
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("key", p.getKey());
        m.put("name", p.getName());
        m.put("version", p.getVersion() == null ? null : p.getVersion().getText());
        m.put("ecosystem", p.getEcosystem());
        m.put("file", p.getSourceFile() == null ? null : p.getSourceFile().toString().replace('\\', '/'));
        m.put("score", s.getScore());
        m.put("level", s.getLevel().name());
        m.put("own", round1(s.getOwnRisk()));
        m.put("inherited", round1(s.getInheritedRisk()));
        m.put("inheritedFrom", s.getInheritedFrom());
        m.put("criticality", round1(s.getCriticalityBonus()));
        m.put("blastRadius", s.getAffectedProjects());
        ProjectMetrics pm = s.getMetrics();
        if (pm != null) {
            m.put("metrics", Map.of("fanIn", pm.fanIn(), "fanOut", pm.fanOut(), "externalDeps", pm.externalDeps(),
                    "instability", round2(pm.instability()), "depth", pm.depth()));
        }
        List<String> fps = new ArrayList<>();
        for (RiskFinding f : s.getFindings()) fps.add(f.getFingerprint());
        m.put("findings", fps);
        return m;
    }

    private static Map<String, Object> graph(RiskReport report) {
        DependencyGraph g = report.getGraph();
        Set<String> cycleEdges = g.getCycleEdges();
        List<Object> nodes = new ArrayList<>();
        for (Project p : g.getProjects()) {
            ProjectScore s = report.getScoreFor(p.getKey());
            Map<String, Object> n = new LinkedHashMap<>();
            n.put("id", p.getKey());
            n.put("name", p.getName());
            n.put("type", "project");
            n.put("score", s == null ? 0 : s.getScore());
            n.put("level", s == null ? "LOW" : s.getLevel().name());
            nodes.add(n);
        }
        for (String lib : g.getLibraryKeys()) {
            Map<String, Object> n = new LinkedHashMap<>();
            n.put("id", lib);
            n.put("name", lib.substring(lib.indexOf(':') + 1));
            n.put("type", "library");
            nodes.add(n);
        }
        List<Object> edges = new ArrayList<>();
        for (Project p : g.getProjects()) {
            for (Dependency d : p.getDependencies()) {
                Map<String, Object> e = new LinkedHashMap<>();
                e.put("from", p.getKey());
                e.put("to", d.getKey());
                e.put("internal", g.isInternal(d.getKey()));
                e.put("scope", d.getScope());
                e.put("version", d.hasVersion() ? d.getVersion().getText() : null);
                e.put("cycle", cycleEdges.contains(p.getKey() + "->" + d.getKey()));
                edges.add(e);
            }
        }
        return Map.of("nodes", nodes, "edges", edges);
    }

    private static List<Object> cycles(DependencyGraph g) {
        List<Object> out = new ArrayList<>();
        for (CyclicGroup c : g.getCyclicGroups()) {
            List<String> cuts = new ArrayList<>();
            for (Edge e : c.getSuggestedCuts()) cuts.add(e.toString());
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("members", c.getMembers());
            m.put("cycles", c.getCycles());
            m.put("capped", c.isCapped());
            m.put("suggestedCuts", cuts);
            out.add(m);
        }
        return out;
    }

    private static Map<String, Object> monteCarlo(MonteCarloResult mc) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("trials", mc.trials());
        m.put("expectedAffected", round2(mc.expectedAffected()));
        m.put("stdDev", round2(mc.stdDev()));
        m.put("probabilityAnyFailure", round2(mc.probabilityAnyFailure()));
        List<Integer> hist = new ArrayList<>();
        for (int h : mc.histogram()) hist.add(h);
        m.put("histogram", hist);
        Map<String, Object> impact = new LinkedHashMap<>();
        for (Map.Entry<String, Double> e : mc.expectedImpact().entrySet()) impact.put(e.getKey(), round2(e.getValue()));
        m.put("expectedImpact", impact);
        return m;
    }

    static double round1(double d) {
        return Math.round(d * 10) / 10.0;
    }

    static double round2(double d) {
        return Math.round(d * 100) / 100.0;
    }
}

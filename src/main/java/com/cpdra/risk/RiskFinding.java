package com.cpdra.risk;

import com.cpdra.model.Scope;
import com.cpdra.util.Hashing;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

/**
 * One problem found by one rule.
 *
 * Version 1 stored only text ("log4j-core 2.14.1 has CVE-..."), so nothing could be grouped, suppressed,
 * compared between runs or exported to SARIF. Now every field is structured, and {@link #getFingerprint()}
 * is a stable hash that identifies "the same problem" across runs (baselines, suppressions).
 *
 * Immutable; build with {@link #builder(String, String, Severity)}.
 * OOM concepts: immutability, Builder pattern, encapsulation.
 */
public final class RiskFinding {

    private final String ruleId;
    private final String ruleName;
    private final Severity severity;
    private final String projectKey;               // null = concerns the whole workspace (e.g. an external hub library)
    private final List<String> relatedProjects;    // e.g. all members of a dependency loop
    private final String libraryKey;
    private final String version;
    private final String cveId;
    private final Scope scope;
    private final List<String> evidencePath;       // e.g. [app:1.0, client:2.1, log4j-core:2.14.1]
    private final String problem;
    private final String fix;
    private final String fixVersion;
    private final double weightFactor;             // 1.0 normally; 0.25 for test/provided; x1.5 if exploited
    private final boolean knownExploited;
    private final String fingerprint;

    private RiskFinding(Builder b) {
        this.ruleId = b.ruleId;
        this.ruleName = b.ruleName;
        this.severity = b.severity;
        this.projectKey = b.projectKey;
        this.relatedProjects = List.copyOf(b.relatedProjects);
        this.libraryKey = b.libraryKey;
        this.version = b.version;
        this.cveId = b.cveId;
        this.scope = b.scope;
        this.evidencePath = List.copyOf(b.evidencePath);
        this.problem = b.problem;
        this.fix = b.fix;
        this.fixVersion = b.fixVersion;
        this.weightFactor = b.weightFactor;
        this.knownExploited = b.knownExploited;
        this.fingerprint = computeFingerprint();
    }

    /** Version-1 constructor (rule name, severity, project, problem, fix). */
    public RiskFinding(String ruleName, Severity severity, String projectKey, String problem, String fix) {
        this(builder(ruleName.toLowerCase().replace(' ', '-'), ruleName, severity)
                .project(projectKey).problem(problem).fix(fix));
    }

    public static Builder builder(String ruleId, String ruleName, Severity severity) {
        return new Builder(ruleId, ruleName, severity);
    }

    /**
     * Hash of what identifies the problem: rule, project(s), library, version, CVE.
     * NOT the wording or the evidence path, so rewording a message doesn't create a "new" finding.
     */
    private String computeFingerprint() {
        String related = String.join(",", new TreeSet<>(relatedProjects));
        String key = String.join("|", ruleId, nz(projectKey), related, nz(libraryKey), nz(version), nz(cveId));
        return Hashing.sha256Hex(key, 16);
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }

    /** Does this finding concern the given project (as the main project or as a loop member)? */
    public boolean concerns(String key) {
        return key != null && (key.equals(projectKey) || relatedProjects.contains(key));
    }

    /** The projects this finding is charged to in the score. */
    public List<String> chargedProjects() {
        if (!relatedProjects.isEmpty()) return relatedProjects;
        return projectKey == null ? List.of() : List.of(projectKey);
    }

    public String getRuleId() { return ruleId; }
    /** Version-1 name kept: the human readable rule name. */
    public String getRuleName() { return ruleName; }
    public Severity getSeverity() { return severity; }
    public String getProjectKey() { return projectKey; }
    public List<String> getRelatedProjects() { return relatedProjects; }
    public String getLibraryKey() { return libraryKey; }
    public String getVersion() { return version; }
    public String getCveId() { return cveId; }
    public Scope getScope() { return scope; }
    public List<String> getEvidencePath() { return evidencePath; }
    public String getProblem() { return problem; }
    public String getFix() { return fix; }
    public String getFixVersion() { return fixVersion; }
    public double getWeightFactor() { return weightFactor; }
    public boolean isKnownExploited() { return knownExploited; }
    public String getFingerprint() { return fingerprint; }

    /** All fields as a map (for JSON export). */
    public Map<String, Object> toMap() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("fingerprint", fingerprint);
        m.put("ruleId", ruleId);
        m.put("rule", ruleName);
        m.put("severity", severity.name());
        m.put("project", projectKey);
        if (!relatedProjects.isEmpty()) m.put("relatedProjects", relatedProjects);
        if (libraryKey != null) m.put("library", libraryKey);
        if (version != null) m.put("version", version);
        if (cveId != null) m.put("cve", cveId);
        if (scope != null) m.put("scope", scope.label());
        if (!evidencePath.isEmpty()) m.put("evidencePath", evidencePath);
        m.put("problem", problem);
        m.put("fix", fix);
        if (fixVersion != null) m.put("fixVersion", fixVersion);
        if (weightFactor != 1.0) m.put("weightFactor", weightFactor);
        if (knownExploited) m.put("knownExploited", true);
        return m;
    }

    @Override
    public String toString() {
        return "[" + severity + "] " + ruleName + " - " + (projectKey == null ? "(workspace)" : projectKey) + ": " + problem;
    }

    /** Design pattern: Builder. */
    public static final class Builder {
        private final String ruleId;
        private final String ruleName;
        private final Severity severity;
        private String projectKey;
        private List<String> relatedProjects = new ArrayList<>();
        private String libraryKey;
        private String version;
        private String cveId;
        private Scope scope;
        private List<String> evidencePath = new ArrayList<>();
        private String problem = "";
        private String fix = "";
        private String fixVersion;
        private double weightFactor = 1.0;
        private boolean knownExploited;

        private Builder(String ruleId, String ruleName, Severity severity) {
            if (ruleId == null || severity == null) throw new IllegalArgumentException("ruleId and severity are required");
            this.ruleId = ruleId;
            this.ruleName = ruleName == null ? ruleId : ruleName;
            this.severity = severity;
        }

        public Builder project(String key) { this.projectKey = key; return this; }
        public Builder relatedProjects(List<String> keys) { this.relatedProjects = new ArrayList<>(keys); return this; }
        public Builder library(String key) { this.libraryKey = key; return this; }
        public Builder version(String v) { this.version = v; return this; }
        public Builder cve(String id) { this.cveId = id; return this; }
        public Builder scope(Scope s) { this.scope = s; return this; }
        public Builder evidence(List<String> path) { this.evidencePath = new ArrayList<>(path); return this; }
        public Builder problem(String p) { this.problem = p; return this; }
        public Builder fix(String f) { this.fix = f; return this; }
        public Builder fixVersion(String v) { this.fixVersion = v; return this; }
        public Builder weightFactor(double w) { this.weightFactor = w; return this; }
        public Builder knownExploited(boolean k) { this.knownExploited = k; return this; }

        public RiskFinding build() {
            return new RiskFinding(this);
        }
    }
}

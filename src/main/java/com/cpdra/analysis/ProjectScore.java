package com.cpdra.analysis;

import com.cpdra.graph.ProjectMetrics;
import com.cpdra.model.Project;
import com.cpdra.risk.RiskFinding;

import java.util.List;

/**
 * The result for one project: its score with the breakdown, its level, and the findings behind it.
 *
 *   own        - from the project's own findings (0-100, saturating)
 *   inherited  - risk flowing in from the internal projects it depends on (decays per hop)
 *   criticality- extra points because many projects depend on this one
 *   score      - the final 0-100 value (see docs/SCORING.md)
 */
public final class ProjectScore {

    public static final int MAX_SCORE = 100;

    private final Project project;
    private final List<RiskFinding> findings;
    private final double own;
    private final double inherited;
    private final String inheritedFrom;
    private final double criticality;
    private final int score;
    private final RiskLevel level;
    private final int affectedProjects;
    private final ProjectMetrics metrics;

    public ProjectScore(Project project, List<RiskFinding> findings, double own, double inherited, String inheritedFrom,
                        double criticality, int score, RiskLevel level, int affectedProjects, ProjectMetrics metrics) {
        this.project = project;
        this.findings = List.copyOf(findings);
        this.own = own;
        this.inherited = inherited;
        this.inheritedFrom = inheritedFrom;
        this.criticality = criticality;
        this.score = Math.max(0, Math.min(MAX_SCORE, score));
        this.level = level;
        this.affectedProjects = affectedProjects;
        this.metrics = metrics;
    }

    public Project getProject() { return project; }
    public List<RiskFinding> getFindings() { return findings; }
    public double getOwnRisk() { return own; }
    public double getInheritedRisk() { return inherited; }
    /** The dependency most of the inherited risk comes from, or null. */
    public String getInheritedFrom() { return inheritedFrom; }
    public double getCriticalityBonus() { return criticality; }
    public int getScore() { return score; }
    public RiskLevel getLevel() { return level; }
    /** How many other projects would be hit if this one breaks. */
    public int getAffectedProjects() { return affectedProjects; }
    public ProjectMetrics getMetrics() { return metrics; }

    /** "own 44 + inherited 12 + criticality 6" for tooltips and reports. */
    public String breakdown() {
        return String.format("own %.0f, inherited %.0f%s, criticality +%.0f", own, inherited,
                inheritedFrom == null ? "" : " (from " + inheritedFrom + ")", criticality);
    }
}

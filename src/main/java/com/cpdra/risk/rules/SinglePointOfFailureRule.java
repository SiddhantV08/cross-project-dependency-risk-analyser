package com.cpdra.risk.rules;

import com.cpdra.config.AnalysisConfig;
import com.cpdra.graph.DependencyGraph;
import com.cpdra.model.Dependency;
import com.cpdra.model.Project;
import com.cpdra.risk.AbstractRiskRule;
import com.cpdra.risk.AnalysisContext;
import com.cpdra.risk.RiskFinding;
import com.cpdra.risk.Severity;

import java.util.List;
import java.util.Set;

/**
 * Finds things that many projects depend on. If one of these breaks, everything above it breaks too.
 *
 * 1. Internal hub projects: MEDIUM when at least {@code hubThreshold} (3) projects are affected
 *    directly or indirectly, HIGH from {@code hubHighThreshold} (6).
 * 2. NEW: heavily shared EXTERNAL libraries, used directly by at least {@code externalHubRatio} (70%)
 *    of all projects (and at least 3): one bad release or CVE hits almost everything at once.
 *    LOW, or MEDIUM if a version in use already has a known vulnerability.
 */
public class SinglePointOfFailureRule extends AbstractRiskRule {

    public static final String ID = "single-point-of-failure";

    public SinglePointOfFailureRule() {
        super(ID, "Single point of failure",
                "Many projects depend on this one, so a bug or bad release here affects all of them.");
    }

    @Override
    protected void findRisks(AnalysisContext ctx, List<RiskFinding> results) {
        AnalysisConfig cfg = ctx.getConfig();
        DependencyGraph graph = ctx.getGraph();
        for (Project p : graph.getProjects()) {
            Set<String> affected = graph.getAllDependents(p.getKey());
            if (affected.size() < cfg.getHubThreshold()) continue;
            Severity severity = affected.size() >= cfg.getHubHighThreshold() ? Severity.HIGH : Severity.MEDIUM;
            results.add(finding(severity).project(p.getKey())
                    .relatedProjects(List.of()).evidence(List.copyOf(affected))
                    .problem(affected.size() + " projects depend on this one (directly or indirectly)")
                    .fix("Keep it well tested, version it carefully (semantic versioning), and avoid breaking changes.")
                    .build());
        }

        int total = graph.getProjects().size();
        for (String lib : graph.getLibraryKeys()) {
            Set<String> users = graph.getDirectDependents(lib); // production users only
            if (users.size() < cfg.getExternalHubMinProjects() || users.size() < cfg.getExternalHubRatio() * total) continue;
            boolean vulnerable = false;
            for (String u : users) {
                Dependency d = graph.getProject(u).getDependency(lib);
                if (d != null && d.hasVersion() && !ctx.getVulnerabilities().findFor(lib, d.getVersion()).isEmpty()) {
                    vulnerable = true;
                }
            }
            int percent = (int) Math.round(100.0 * users.size() / total);
            results.add(finding(vulnerable ? Severity.MEDIUM : Severity.LOW)
                    .library(lib).evidence(List.copyOf(users))
                    .problem("Third-party library " + lib + " is used directly by " + users.size() + " of " + total
                            + " projects (" + percent + "%)" + (vulnerable ? " and a version in use has a known CVE" : ""))
                    .fix("Manage its version in ONE place (a shared parent/BOM) and watch its security advisories.")
                    .build());
        }
    }
}

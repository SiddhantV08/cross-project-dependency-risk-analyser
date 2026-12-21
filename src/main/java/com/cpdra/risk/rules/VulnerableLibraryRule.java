package com.cpdra.risk.rules;

import com.cpdra.config.TestScopePolicy;
import com.cpdra.graph.DependencyGraph;
import com.cpdra.model.Project;
import com.cpdra.model.Version;
import com.cpdra.resolve.DependencyResolution;
import com.cpdra.resolve.ResolvedDependency;
import com.cpdra.risk.AbstractRiskRule;
import com.cpdra.risk.AnalysisContext;
import com.cpdra.risk.RiskFinding;
import com.cpdra.risk.Severity;
import com.cpdra.vuln.VulnerabilityDatabase;
import com.cpdra.vuln.VulnerabilityEntry;
import com.cpdra.vuln.VulnerabilitySource;

import java.util.List;

/**
 * Finds libraries whose version has a publicly known security hole (CVE), directly OR transitively.
 *
 * - Severity comes from the CVE; if the CVE is in CISA's Known Exploited list it is raised one level
 *   (CRITICAL stays CRITICAL) and flagged, and the scoring gives it extra weight.
 * - test/provided dependencies follow the config's {@link TestScopePolicy} (default: reported, weight x0.25).
 * - Transitive findings carry the full path, e.g. app -> client 2.1 -> log4j-core 2.14.1.
 */
public class VulnerableLibraryRule extends AbstractRiskRule {

    public static final String ID = "vulnerable-library";

    private final VulnerabilitySource injected;

    /** Uses the vulnerability source from the analysis context. */
    public VulnerableLibraryRule() {
        this((VulnerabilitySource) null);
    }

    /** Lets tests pass in their own database (dependency injection). */
    public VulnerableLibraryRule(VulnerabilitySource source) {
        super(ID, "Vulnerable library", "The library version has a publicly known security problem (CVE).");
        this.injected = source;
    }

    /** Version-1 constructor signature. */
    public VulnerableLibraryRule(VulnerabilityDatabase database) {
        this((VulnerabilitySource) database);
    }

    @Override
    protected void findRisks(AnalysisContext ctx, List<RiskFinding> results) {
        VulnerabilitySource source = injected != null ? injected : ctx.getVulnerabilities();
        TestScopePolicy policy = ctx.getConfig().getTestScopePolicy();
        DependencyGraph graph = ctx.getGraph();
        for (Project p : graph.getProjects()) {
            DependencyResolution resolution = ctx.getResolution(p.getKey());
            if (resolution == null) continue;
            for (ResolvedDependency d : resolution.getDependencies()) {
                if (d.version() == null || graph.isInternal(d.key())) continue;
                boolean nonProduction = d.isNonProduction();
                if (nonProduction && policy == TestScopePolicy.EXCLUDE) continue;
                double weight = nonProduction && policy == TestScopePolicy.DOWNWEIGHT
                        ? ctx.getConfig().getNonProductionWeight() : 1.0;
                for (VulnerabilityEntry v : source.findFor(d.key(), d.version())) {
                    results.add(build(p, d, v, weight));
                }
            }
        }
    }

    private RiskFinding build(Project p, ResolvedDependency d, VulnerabilityEntry v, double weight) {
        Severity severity = v.isKnownExploited() ? v.getSeverity().bump() : v.getSeverity();
        Version fix = v.fixFor(d.version());
        String lib = d.key().substring(d.key().indexOf(':') + 1);
        StringBuilder problem = new StringBuilder();
        String id = v.getCveId().equals(v.getId()) ? v.getId() : v.getCveId() + " / " + v.getId();
        problem.append(d.key()).append(' ').append(d.version()).append(" has ").append(id)
               .append(" (").append(v.getSummary()).append(')');
        if (v.getCvss() >= 0) problem.append(", CVSS ").append(v.getCvss());
        if (v.isKnownExploited()) problem.append(", KNOWN EXPLOITED in the wild (CISA KEV)");
        if (!d.isDirect()) problem.append(", brought in transitively: ").append(String.join(" -> ", shortPath(d.path())));
        if (d.isNonProduction()) problem.append(" [").append(d.scope().label()).append(" scope only]");

        String fixText;
        if (fix == null) {
            fixText = "No fixed version is known: replace " + lib + " or remove the dependency.";
        } else if (d.isDirect()) {
            fixText = "Upgrade " + lib + " to " + fix + " or newer.";
        } else {
            String direct = d.path().size() > 1 ? d.path().get(1) : "the direct dependency";
            fixText = "Upgrade " + direct + " to a release that uses " + lib + " " + fix
                    + "+, or pin " + d.key() + ":" + fix + " in <dependencyManagement>.";
        }
        // the CVE (not OSV's GHSA id) goes into the fingerprint, so a finding is the same online and offline
        return finding(severity).project(p.getKey()).library(d.key()).version(d.version().getText())
                .cve(v.getCveId()).scope(d.scope()).evidence(d.path()).problem(problem.toString()).fix(fixText)
                .fixVersion(fix == null ? null : fix.getText()).weightFactor(weight)
                .knownExploited(v.isKnownExploited()).build();
    }

    /** "org.apache.logging.log4j:log4j-core:2.14.1" -> "log4j-core:2.14.1" for readable messages. */
    private static List<String> shortPath(List<String> path) {
        return path.stream().map(s -> s.indexOf(':') > 0 ? s.substring(s.indexOf(':') + 1) : s).toList();
    }
}

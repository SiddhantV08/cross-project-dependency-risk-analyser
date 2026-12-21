package com.cpdra.policy;

import com.cpdra.analysis.Insights;
import com.cpdra.model.Project;
import com.cpdra.resolve.DependencyResolution;
import com.cpdra.resolve.ResolvedDependency;
import com.cpdra.risk.AbstractRiskRule;
import com.cpdra.risk.AnalysisContext;
import com.cpdra.risk.RiskFinding;

import java.util.List;
import java.util.Map;

/**
 * The policy file's rules as one more Strategy: banned libraries, banned licenses and "too far behind".
 * It plugs into the same Template Method as the built-in rules, so its findings are scored, suppressible,
 * and exported like any other.
 */
public class PolicyRule extends AbstractRiskRule {

    public static final String ID = "policy";

    private final Policy policy;

    public PolicyRule(Policy policy) {
        super(ID, "Policy violation", "Breaks a rule from the team's policy file.");
        this.policy = policy == null ? Policy.NONE : policy;
    }

    @Override
    protected void findRisks(AnalysisContext ctx, List<RiskFinding> results) {
        bannedLibraries(ctx, results);
        bannedLicenses(ctx, results);
        staleness(ctx, results);
    }

    private void bannedLibraries(AnalysisContext ctx, List<RiskFinding> results) {
        if (policy.getBannedLibraries().isEmpty()) return;
        for (Project p : ctx.getGraph().getProjects()) {
            DependencyResolution r = ctx.getResolution(p.getKey());
            if (r == null) continue;
            for (ResolvedDependency d : r.getDependencies()) {
                for (Policy.BannedLibrary b : policy.getBannedLibraries()) {
                    if (!b.matches(d.key(), d.version())) continue;
                    String version = d.version() == null ? "" : " " + d.version().getText();
                    String why = b.reason() == null ? "" : " (" + b.reason() + ")";
                    results.add(finding(b.severity()).project(p.getKey()).library(d.key())
                            .version(d.version() == null ? null : d.version().getText()).scope(d.scope())
                            .evidence(d.path())
                            .weightFactor(d.isNonProduction() ? ctx.getConfig().getNonProductionWeight() : 1.0)
                            .problem("Policy: " + d.key() + version + " is banned" + why
                                    + (d.isDirect() ? "" : ", brought in via " + String.join(" -> ", d.path())))
                            .fix(b.below() == null ? "Replace it with an allowed library."
                                    : "Upgrade to " + b.below().getText() + " or newer.")
                            .fixVersion(b.below() == null ? null : b.below().getText())
                            .build());
                    break;   // one finding per dependency, even if two entries match
                }
            }
        }
    }

    private void bannedLicenses(AnalysisContext ctx, List<RiskFinding> results) {
        Policy.LicenseRule rule = policy.getBannedLicenses();
        if (rule == null) return;
        for (Map<String, Object> m : Insights.licenses(ctx.getGraph().getProjects(), ctx.getResolutions(),
                ctx.getRepository(), ctx.getGraph()::isInternal, rule::matches)) {
            String coord = (String) m.get("library");
            @SuppressWarnings("unchecked") List<String> path = (List<String>) m.get("path");
            results.add(finding(rule.severity()).project((String) m.get("project"))
                    .library(coord.substring(0, coord.lastIndexOf(':')))
                    .version(coord.substring(coord.lastIndexOf(':') + 1)).evidence(path)
                    .problem("Policy: " + coord + " is licensed under " + m.get("license")
                            + ", which the policy does not allow in shipped code")
                    .fix("Replace the library, or get a legal sign-off and suppress this finding with a reason.")
                    .build());
        }
    }

    private void staleness(AnalysisContext ctx, List<RiskFinding> results) {
        Policy.StalenessRule rule = policy.getStaleness();
        if (rule == null) return;
        for (Map<String, Object> m : Insights.staleness(ctx.getGraph().getProjects(), ctx.getRepository(),
                ctx.getGraph()::isInternal)) {
            int behind = (Integer) m.get("majorsBehind");
            if (behind <= rule.maxMajorsBehind()) continue;
            results.add(finding(rule.severity()).project((String) m.get("project")).library((String) m.get("library"))
                    .version((String) m.get("current"))
                    .problem("Policy: " + m.get("library") + " " + m.get("current") + " is " + behind
                            + " major versions behind " + m.get("latest") + " (allowed: " + rule.maxMajorsBehind() + ")")
                    .fix("Plan the upgrade to " + m.get("latest") + "; check its release notes for breaking changes.")
                    .fixVersion((String) m.get("latest"))
                    .build());
        }
    }
}

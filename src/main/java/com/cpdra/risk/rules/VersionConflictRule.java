package com.cpdra.risk.rules;

import com.cpdra.model.Dependency;
import com.cpdra.model.Project;
import com.cpdra.model.Version;
import com.cpdra.risk.AbstractRiskRule;
import com.cpdra.risk.AnalysisContext;
import com.cpdra.risk.RiskFinding;
import com.cpdra.risk.Severity;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Finds the same library used at different versions by different projects,
 * and projects that use an old version of another internal project. MEDIUM.
 * Only the projects on an OLDER version are flagged; the fix is "move to the newest".
 */
public class VersionConflictRule extends AbstractRiskRule {

    public static final String ID = "version-conflict";

    public VersionConflictRule() {
        super(ID, "Version conflict",
                "Different projects use different versions of the same library, which can break things when they run together.");
    }

    @Override
    protected void findRisks(AnalysisContext ctx, List<RiskFinding> results) {
        for (String key : ctx.getGraph().getAllUsedKeys()) {
            // Which project uses which version of this library?
            Map<String, Dependency> byProject = new LinkedHashMap<>();
            for (Project p : ctx.getGraph().getProjects()) {
                Dependency d = p.getDependency(key);
                if (d != null && d.hasVersion()) byProject.put(p.getKey(), d);
            }
            if (byProject.isEmpty()) continue;

            // Newest version in use. For an internal project, its own current version counts too.
            Set<Version> distinct = new LinkedHashSet<>();
            for (Dependency d : byProject.values()) distinct.add(d.getVersion());
            Project internal = ctx.getGraph().getProject(key);
            Version newest = null;
            if (internal != null && internal.getVersion() != null) {
                distinct.add(internal.getVersion());
                newest = internal.getVersion();
            }
            for (Version v : distinct) {
                if (newest == null || newest.isOlderThan(v)) newest = v;
            }
            if (distinct.size() < 2) continue;

            for (Map.Entry<String, Dependency> e : byProject.entrySet()) {
                Version used = e.getValue().getVersion();
                if (!used.isOlderThan(newest)) continue;
                RiskFinding.Builder b = finding(Severity.MEDIUM).project(e.getKey()).library(key)
                        .version(used.getText()).scope(e.getValue().getScopeType()).fixVersion(newest.getText());
                if (internal != null) {
                    b.problem("Uses old version " + used + " of internal project " + internal.getName()
                            + " (current version is " + newest + ")")
                     .fix("Update to " + newest + " and re-test.");
                } else {
                    b.problem("Uses " + key + " " + used + " but other projects use " + newest)
                     .fix("Use one version (" + newest + ") everywhere, ideally from a shared parent pom's <dependencyManagement>.");
                }
                results.add(b.build());
            }
        }
    }
}

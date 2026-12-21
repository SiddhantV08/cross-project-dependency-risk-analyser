package com.cpdra.risk.rules;

import com.cpdra.model.Dependency;
import com.cpdra.model.Project;
import com.cpdra.risk.AbstractRiskRule;
import com.cpdra.risk.AnalysisContext;
import com.cpdra.risk.RiskFinding;
import com.cpdra.risk.Severity;

import java.util.List;

/** Finds dependencies on SNAPSHOT (unfinished, changing) versions. */
public class SnapshotDependencyRule extends AbstractRiskRule {

    public static final String ID = "snapshot-dependency";

    public SnapshotDependencyRule() {
        super(ID, "Unstable SNAPSHOT version",
                "A SNAPSHOT version can change without warning, so builds are not repeatable.");
    }

    @Override
    protected void findRisks(AnalysisContext ctx, List<RiskFinding> results) {
        for (Project p : ctx.getGraph().getProjects()) {
            for (Dependency d : p.getDependencies()) {
                if (d.hasVersion() && d.getVersion().isSnapshot() && !sameReactorBuild(ctx, p, d)) {
                    results.add(finding(Severity.LOW).project(p.getKey()).library(d.getKey())
                            .version(d.getVersion().getText()).scope(d.getScopeType())
                            .problem("Depends on unstable version " + d.getKey() + " " + d.getVersion())
                            .fix("Use a released version before going to production.")
                            .build());
                }
            }
        }
    }

    /**
     * A multi-module build (Maven "reactor") builds all its modules together at one version, so
     * a module depending on its sibling's 1.0-SNAPSHOT is normal and not a risk: the sibling is built in the
     * same run. That is the case when the dependency is a scanned project, at the version that project is
     * at now, and that is also the depending project's own version.
     */
    static boolean sameReactorBuild(AnalysisContext ctx, Project p, Dependency d) {
        Project target = ctx.getGraph().getProject(d.getKey());
        return target != null && target.getVersion() != null && p.getVersion() != null
                && target.getVersion().equals(d.getVersion()) && p.getVersion().equals(d.getVersion());
    }
}

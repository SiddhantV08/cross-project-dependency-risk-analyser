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
                if (d.hasVersion() && d.getVersion().isSnapshot()) {
                    results.add(finding(Severity.LOW).project(p.getKey()).library(d.getKey())
                            .version(d.getVersion().getText()).scope(d.getScopeType())
                            .problem("Depends on unstable version " + d.getKey() + " " + d.getVersion())
                            .fix("Use a released version before going to production.")
                            .build());
                }
            }
        }
    }
}

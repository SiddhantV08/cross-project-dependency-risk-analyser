package com.cpdra.risk.rules;

import com.cpdra.model.Dependency;
import com.cpdra.model.Project;
import com.cpdra.model.VersionSource;
import com.cpdra.risk.AbstractRiskRule;
import com.cpdra.risk.AnalysisContext;
import com.cpdra.risk.RiskFinding;
import com.cpdra.risk.Severity;

import java.util.List;

/**
 * Finds dependencies whose version is missing, can't be worked out, or is a range.
 *
 * MEDIUM normally. If the project's parent pom could not be found (outside the scanned folder and not in
 * any repository), a missing version is most likely managed by that parent, so it is reported as LOW and
 * "unverifiable" instead of as a false MEDIUM.
 */
public class MissingVersionRule extends AbstractRiskRule {

    public static final String ID = "missing-version";

    public MissingVersionRule() {
        super(ID, "Missing version",
                "No fixed version is given, so the build may pick a different version each time.");
    }

    @Override
    protected void findRisks(AnalysisContext ctx, List<RiskFinding> results) {
        for (Project p : ctx.getGraph().getProjects()) {
            for (Dependency d : p.getDependencies()) {
                if (d.isRange()) {
                    results.add(finding(Severity.MEDIUM).project(p.getKey()).library(d.getKey())
                            .version(d.getRawVersion()).scope(d.getScopeType())
                            .problem(d.getKey() + ": version range " + d.getRawVersion()
                                    + " is not pinned, so builds are not repeatable")
                            .fix("Pin an exact version (for example " + bound(d) + ").")
                            .build());
                    continue;
                }
                if (d.getVersionSource() != VersionSource.MISSING) continue;
                boolean parentUnknown = !p.isParentFound() && d.getRawVersion() == null;
                String why = d.getRawVersion() == null
                        ? "no <version> given"
                        : "version \"" + d.getRawVersion() + "\" could not be resolved (property not defined in this pom or its parents)";
                if (parentUnknown) {
                    results.add(finding(Severity.LOW).project(p.getKey()).library(d.getKey()).scope(d.getScopeType())
                            .problem(d.getKey() + ": no <version> given; it is probably managed by parent "
                                    + p.getParentKey() + ", which was not found (unverifiable)")
                            .fix("Add the parent pom to the scan, or use --online / a local ~/.m2 so it can be read.")
                            .build());
                } else {
                    results.add(finding(Severity.MEDIUM).project(p.getKey()).library(d.getKey()).scope(d.getScopeType())
                            .problem(d.getKey() + ": " + why)
                            .fix("Write an exact version, or manage it in the parent pom's <dependencyManagement>.")
                            .build());
                }
            }
        }
    }

    private static String bound(Dependency d) {
        return d.getRange().highestInclusiveBound() == null ? "the version you test with"
                : d.getRange().highestInclusiveBound().getText();
    }
}

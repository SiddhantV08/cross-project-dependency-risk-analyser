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
            List<String> unverifiable = new java.util.ArrayList<>();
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
                // A parent or BOM we could not read may well define this version: we cannot tell, so do not
                // accuse. Such dependencies are collected and reported once per project (below).
                if (!unavailable(p).isEmpty()) {
                    unverifiable.add(d.getKey());
                    continue;
                }
                String why = d.getRawVersion() == null
                        ? "no <version> given and none is managed by a parent or BOM"
                        : "version \"" + d.getRawVersion() + "\" could not be resolved (property not defined in this pom or its parents)";
                results.add(finding(Severity.MEDIUM).project(p.getKey()).library(d.getKey()).scope(d.getScopeType())
                        .problem(d.getKey() + ": " + why)
                        .fix("Write an exact version, or manage it in the parent pom's <dependencyManagement>.")
                        .build());
            }
            if (!unverifiable.isEmpty()) {
                // "unknown" is not "risky": one LOW finding per project, not one per dependency
                results.add(finding(Severity.LOW).project(p.getKey()).scope(null)
                        .problem(unverifiable.size() + " dependency version(s) could not be checked because "
                                + String.join(", ", unavailable(p)) + " could not be read (unverifiable): "
                                + preview(unverifiable))
                        .fix("Run with --online (Maven Central) or with a local ~/.m2 that has these poms, "
                                + "or add them to the scanned folder.")
                        .build());
            }
        }
    }

    /** Parents/BOMs that could not be read; falls back to the parent when only "not found" is known. */
    private static List<String> unavailable(Project p) {
        if (!p.getUnavailablePoms().isEmpty()) return p.getUnavailablePoms();
        if (!p.isParentFound()) return List.of(p.getParentKey() + ":" + p.getParentVersion());
        return List.of();
    }

    private static String preview(List<String> keys) {
        return keys.size() <= 5 ? String.join(", ", keys)
                : String.join(", ", keys.subList(0, 5)) + " and " + (keys.size() - 5) + " more";
    }

    private static String bound(Dependency d) {
        return d.getRange().highestInclusiveBound() == null ? "the version you test with"
                : d.getRange().highestInclusiveBound().getText();
    }
}

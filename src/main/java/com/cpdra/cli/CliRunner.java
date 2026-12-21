package com.cpdra.cli;

import com.cpdra.analysis.ProjectScore;
import com.cpdra.analysis.RiskAnalyzer;
import com.cpdra.analysis.RiskReport;
import com.cpdra.analysis.Workspace;
import com.cpdra.config.AnalysisConfig;
import com.cpdra.config.AppSettings;
import com.cpdra.export.ReportExporter;
import com.cpdra.risk.RiskFinding;
import com.cpdra.risk.Severity;

import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

/**
 * Runs the analyser without a window. Returns an exit code instead of calling System.exit,
 * so it can be unit-tested; {@link com.cpdra.Main} passes the code to System.exit.
 *
 * Exit codes: 0 = ok, 1 = findings at/above --fail-on (or new ones with --fail-on-new), 2 = usage/IO error.
 */
public final class CliRunner {

    public static final int OK = 0;
    public static final int FINDINGS = 1;
    public static final int ERROR = 2;

    private final PrintStream out;
    private final PrintStream err;

    public CliRunner(PrintStream out, PrintStream err) {
        this.out = out;
        this.err = err;
    }

    public int run(String[] args) {
        CliOptions o;
        try {
            o = CliOptions.parse(args);
        } catch (CliOptions.UsageException e) {
            err.println("Error: " + e.getMessage());
            err.println(CliOptions.USAGE);
            return ERROR;
        }
        if (o.help) {
            out.println(CliOptions.USAGE);
            return OK;
        }
        if (!Files.isDirectory(o.folder)) {
            err.println("Error: not a folder: " + o.folder);
            return ERROR;
        }
        try {
            return analyse(o);
        } catch (IOException e) {
            err.println("Error: " + e.getMessage());
            return ERROR;
        }
    }

    /** Builds the immutable config from the options. */
    static AnalysisConfig configFrom(CliOptions o) {
        AnalysisConfig.Builder b = AnalysisConfig.builder().online(o.online).transitive(!o.noTransitive);
        if (!o.noM2) b.addRepository(AppSettings.userMavenRepository());
        for (Path r : o.repos) b.addRepository(r);
        if (o.treeFile != null) b.dependencyTreeFile(o.treeFile);
        if (o.maxDepth != null) b.maxScanDepth(o.maxDepth);
        if (o.testScope != null) b.testScopePolicy(o.testScope);
        if (o.trials != null) b.monteCarloTrials(o.trials);
        if (o.seed != null) b.seed(o.seed);
        if (o.ignoreFile != null) b.suppressionFile(o.ignoreFile);
        return b.build();
    }

    private int analyse(CliOptions o) throws IOException {
        AnalysisConfig config = configFrom(o);
        RiskAnalyzer analyzer = RiskAnalyzer.withDefaultRules(config);
        Workspace workspace = analyzer.loadWorkspace(o.folder);
        RiskReport report = analyzer.analyze(workspace);
        if (o.baseline != null) report = report.withBaseline(com.cpdra.analysis.BaselineComparison.compare(report, o.baseline));

        printSummary(report, o.quiet);

        for (Path p : o.outputs) save(ReportExporter.forFile(p), report, p);
        for (String[] t : o.typedOutputs) save(ReportExporter.forFormat(t[0]), report, Paths.get(t[1]));
        if (o.renderPng != null) {
            for (Path p : com.cpdra.export.ImageRenderer.render(report, o.renderPng)) {
                out.println("Saved image: " + p.toAbsolutePath());
            }
        }

        int code = OK;
        if (o.failOnNew) {
            Severity level = o.failOn == null ? Severity.LOW : o.failOn;
            if (report.getBaseline().hasNewAtLeast(level)) {
                out.println("FAIL: new findings at " + level + " or worse since the baseline (--fail-on-new)");
                code = FINDINGS;
            }
        } else if (o.failOn != null) {
            Severity worst = report.worstSeverity();
            if (worst != null && worst.isAtLeast(o.failOn)) {
                out.println("FAIL: found " + worst + " findings (--fail-on " + o.failOn + ")");
                code = FINDINGS;
            }
        }
        return code;
    }

    private void save(ReportExporter exporter, RiskReport report, Path file) throws IOException {
        Path parent = file.toAbsolutePath().getParent();
        if (parent != null) Files.createDirectories(parent);
        exporter.export(report, file);
        out.println("Saved " + exporter.getDescription() + ": " + file.toAbsolutePath());
    }

    private void printSummary(RiskReport report, boolean quiet) {
        out.println("=== " + report.getSourceName() + " | " + report.getScores().size()
                + " projects | overall score " + report.getOverallScore() + "/100 | "
                + report.countBySeverity() + " ===");
        if (quiet) {
            if (report.getBaseline() != null) out.println("Compared with baseline: " + report.getBaseline().summary());
            return;
        }
        for (ProjectScore s : report.getScores()) {
            out.printf("  %-22s %-6s score %3d  (own %3.0f, inherited %3.0f, criticality +%2.0f)  findings %d  affected-if-broken %d%n",
                    s.getProject().getName(), s.getLevel(), s.getScore(), s.getOwnRisk(), s.getInheritedRisk(),
                    s.getCriticalityBonus(), s.getFindings().size(), s.getAffectedProjects());
        }
        out.println("Findings:");
        for (RiskFinding f : report.getFindings()) {
            out.println("  " + f);
        }
        for (var s : report.getSuppressed()) {
            out.println("  SUPPRESSED (" + s.reason() + ") " + s.finding());
        }
        for (String w : report.getWarnings()) {
            out.println("  WARNING " + w);
        }
        printBaseline(report);
    }

    private void printBaseline(RiskReport report) {
        com.cpdra.analysis.BaselineComparison b = report.getBaseline();
        if (b == null) return;
        out.println("Compared with baseline: " + b.summary()
                + (b.getBaselineOverall() >= 0 ? " (overall score was " + b.getBaselineOverall() + ", now " + report.getOverallScore() + ")" : ""));
        for (RiskFinding f : b.getNewFindings()) out.println("  NEW      " + f);
        for (var f : b.getResolved()) out.println("  RESOLVED [" + f.severity() + "] " + f.project() + ": " + f.problem());
    }
}

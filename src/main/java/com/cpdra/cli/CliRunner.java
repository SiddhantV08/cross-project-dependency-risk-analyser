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
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import com.cpdra.sim.AutoFix;
import com.cpdra.sim.FixPlanner;
import com.cpdra.sim.PatchGenerator;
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

    private final List<String> policyWarnings = new ArrayList<>();
    /** Network for downloading a linked repository (tests replace it). */
    private com.cpdra.util.HttpTransport transport = new com.cpdra.util.JdkHttpTransport();

    public CliRunner withTransport(com.cpdra.util.HttpTransport t) {
        this.transport = t;
        return this;
    }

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
        Path extracted = null;
        if (o.link != null) {
            try {
                com.cpdra.util.RepoDownloader.Target target = com.cpdra.util.RepoDownloader.parse(o.link);
                if (!o.quiet) err.println("Downloading " + target.displayName() + " ...");
                com.cpdra.util.RepoDownloader.Fetched f = com.cpdra.util.RepoDownloader.fetch(target, transport);
                extracted = f.cleanup();
                o.folder = f.folder();
            } catch (IllegalArgumentException | IOException e) {
                err.println("Error: could not get " + o.link + ": " + e.getMessage());
                return ERROR;
            }
        } else if (com.cpdra.util.ZipInput.isZip(o.folder)) {
            try {
                extracted = com.cpdra.util.ZipInput.extract(o.folder);   // only build files are unpacked
            } catch (IOException e) {
                err.println("Error: could not read " + o.folder + ": " + e.getMessage());
                return ERROR;
            }
            o.folder = extracted;
        } else if (!Files.isDirectory(o.folder)) {
            err.println("Error: not a folder or .zip file: " + o.folder);
            return ERROR;
        }
        try {
            return analyse(o);
        } catch (IOException e) {
            err.println("Error: " + e.getMessage());
            return ERROR;
        } finally {
            com.cpdra.util.ZipInput.deleteQuietly(extracted);
        }
    }

    /** Builds the immutable config from the options. */
    static AnalysisConfig configFrom(CliOptions o) {
        return configFrom(o, new ArrayList<>());
    }

    static AnalysisConfig configFrom(CliOptions o, List<String> policyWarnings) {
        AnalysisConfig.Builder b = AnalysisConfig.builder().online(o.online).transitive(!o.noTransitive);
        if (!o.noM2) b.addRepository(AppSettings.userMavenRepository());
        for (Path r : o.repos) b.addRepository(r);
        if (o.treeFile != null) b.dependencyTreeFile(o.treeFile);
        if (o.maxDepth != null) b.maxScanDepth(o.maxDepth);
        if (o.scanSrc) b.scanSourceFolders(true);
        if (o.testScope != null) b.testScopePolicy(o.testScope);
        if (o.trials != null) b.monteCarloTrials(o.trials);
        if (o.seed != null) b.seed(o.seed);
        if (o.ignoreFile != null) b.suppressionFile(o.ignoreFile);
        Path policyFile = o.policyFile != null ? o.policyFile : o.folder.resolve(com.cpdra.policy.Policy.DEFAULT_NAME);
        if (o.policyFile != null && !Files.isRegularFile(policyFile)) policyWarnings.add("Policy file " + policyFile + " does not exist; no policy applied");
        b.policy(com.cpdra.policy.Policy.load(policyFile, policyWarnings));
        return b.build();
    }

    private int analyse(CliOptions o) throws IOException {
        AnalysisConfig config = configFrom(o, policyWarnings);
        RiskAnalyzer analyzer = RiskAnalyzer.withDefaultRules(config);
        Workspace workspace = analyzer.loadWorkspace(o.folder);
        RiskReport report = analyzer.analyze(workspace);
        if (o.baseline != null) report = report.withBaseline(com.cpdra.analysis.BaselineComparison.compare(report, o.baseline));

        if (o.fixPlan || o.patchesDir != null) report = report.withFixPlan(fixPlanMaps(report));

        if (o.insights) report = report.withInsights(com.cpdra.analysis.Insights.compute(report, 2000));

        printSummary(report, o.quiet);
        if (o.fixPlan) printFixPlan(report);
        if (o.insights) printInsights(report);
        if (o.explain != null && !explain(report, o.explain, o.ai, config, o.quiet)) return ERROR;
        if (o.patchesDir != null) writePatches(report, o.patchesDir);

        for (Path p : o.outputs) save(ReportExporter.forFile(p), report, p);
        for (String[] t : o.typedOutputs) save(ReportExporter.forFormat(t[0]), report, Paths.get(t[1]));
        if (o.renderPng != null) {
            for (Path p : com.cpdra.export.ImageRenderer.render(report, o.renderPng)) {
                out.println("Saved image: " + p.toAbsolutePath());
            }
        }

        int code = OK;
        for (String w : policyWarnings) err.println("WARNING " + w);
        if (!report.getPolicyGates().isEmpty()) {
            out.println("Policy gates:");
            for (Map<String, Object> g : report.getPolicyGates()) {
                out.println("  [" + (Boolean.TRUE.equals(g.get("passed")) ? "PASS" : "FAIL") + "] " + g.get("gate")
                        + " - " + g.get("detail"));
            }
            if (com.cpdra.policy.PolicyGates.anyFailed(report.getPolicyGates())) {
                out.println("FAIL: policy gate(s) failed");
                code = FINDINGS;
            }
        }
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

    /** --explain: one finding explained in plain English (AI if one is set up). Returns false on a problem. */
    private boolean explain(RiskReport report, String which, String ai, AnalysisConfig config, boolean quiet) {
        List<com.cpdra.risk.RiskFinding> all = report.getFindings();
        com.cpdra.risk.RiskFinding f = null;
        if (which.matches("\\d+")) {
            int n = Integer.parseInt(which);
            if (n >= 1 && n <= all.size()) f = all.get(n - 1);
        } else {
            for (com.cpdra.risk.RiskFinding x : all) if (x.getFingerprint().startsWith(which)) { f = x; break; }
        }
        if (f == null) {
            err.println("Error: --explain " + which + ": no such finding (there are " + all.size() + ")");
            return false;
        }
        com.cpdra.ai.AiProvider provider;
        try {
            provider = com.cpdra.ai.AiProviders.choose(ai, transport, System::getenv, null);
        } catch (IllegalArgumentException e) {
            err.println("Error: --ai: " + e.getMessage());
            return false;
        }
        if (!quiet) {
            out.println();
            if (provider.destination() == null) {
                out.println("Explaining finding " + which + " with: " + provider.name() + " (nothing leaves this computer)");
            } else {
                out.println("Sent to " + provider.name() + " at " + provider.destination() + " (your project names anonymised):");
                out.print(com.cpdra.ai.FindingExplainer.prompt(f, report).indent(2));
            }
        }
        try {
            com.cpdra.ai.FindingExplainer.Explanation e = new com.cpdra.ai.FindingExplainer(provider,
                    config.getCacheDir() == null ? null : config.getCacheDir().resolve("ai")).explain(f, report);
            out.println();
            boolean builtIn = provider instanceof com.cpdra.ai.BuiltInExplainer;
            out.println((builtIn ? "Explanation" : "AI explanation") + " (" + e.source() + (e.cached() ? ", cached" : "")
                    + (builtIn ? "" : "; AI can be wrong, check important facts") + "):");
            out.println(e.text().indent(2));
            if (builtIn && !quiet) out.println(com.cpdra.ai.AiProviders.SETUP_HELP);
            return true;
        } catch (IOException e) {
            err.println("Error: " + e.getMessage());
            err.println("Tip: --ai builtin always works without any setup.");
            return false;
        }
    }

    private static List<Map<String, Object>> fixPlanMaps(RiskReport report) {
        List<Map<String, Object>> list = new ArrayList<>();
        for (FixPlanner.FixAction a : new FixPlanner(report).plan(MAX_PLAN)) list.add(a.toMap());
        return list;
    }

    private void printFixPlan(RiskReport report) {
        List<Map<String, Object>> plan = report.getFixPlan();
        out.println();
        out.println("Fix plan (ranked by risk removed per unit of effort; every number comes from a simulation):");
        if (plan.isEmpty()) {
            out.println("  nothing to do: no finding has an automatic fix");
            return;
        }
        int n = 1;
        for (Map<String, Object> a : plan) {
            out.printf("  %d. %s%n     effort %s, risk removed %s, overall %s -> %s, resolves %s finding(s)%s%n", n++,
                    a.get("action"), a.get("effort"), a.get("riskRemoved"), a.get("overallBefore"), a.get("overallAfter"),
                    a.get("findingsResolved"),
                    ((Number) a.get("findingsIntroduced")).intValue() > 0 ? ", adds " + a.get("findingsIntroduced") : "");
            for (Object e : (List<?>) a.get("edits")) out.println("       - " + e);
        }
    }

    @SuppressWarnings("unchecked")
    private void printInsights(RiskReport report) {
        Map<String, Object> in = report.getInsights();
        out.println();
        out.println("Insights (informational, not scored):");
        List<Map<String, Object>> lic = (List<Map<String, Object>>) in.get("copyleftLicenses");
        if (lic.isEmpty()) out.println("  copyleft licenses: none found in production dependencies with a known pom");
        for (Map<String, Object> l : lic) {
            out.println("  [license] " + l.get("project") + " ships " + l.get("library") + " (" + l.get("license") + ") via "
                    + String.join(" -> ", (List<String>) l.get("path")));
        }
        List<Map<String, Object>> st = (List<Map<String, Object>>) in.get("staleness");
        if (st.isEmpty()) out.println("  staleness: nothing behind, or no version lists available (use --online or a local repository)");
        for (Map<String, Object> x : st) {
            out.println("  [outdated] " + x.get("project") + " uses " + x.get("library") + " " + x.get("current")
                    + ", newest is " + x.get("latest") + " (" + x.get("kind") + " update; "
                    + x.get("majorsBehind") + " major version(s), " + x.get("newerReleases") + " newer release(s))");
        }
        List<Map<String, Object>> cc = (List<Map<String, Object>>) in.get("changeCoupling");
        if (cc.isEmpty()) out.println("  hidden change coupling: none (or the folder is not a git repository)");
        for (Map<String, Object> c : cc) {
            out.println("  [coupling] " + String.join(" + ", (List<String>) c.get("projects")) + " changed together in "
                    + c.get("changedTogether") + " commits (" + Math.round((Double) c.get("coupling") * 100)
                    + "% of the time) but neither declares a dependency on the other");
        }
    }

    private void writePatches(RiskReport report, Path dir) throws IOException {
        AutoFix.Result r = AutoFix.run(report, MAX_PLAN);
        List<Path> files = PatchGenerator.write(report.getWorkspace(), r.edits(), dir);
        out.println();
        if (files.isEmpty()) {
            out.println("Patches: nothing to patch.");
            return;
        }
        out.println("Patches (" + r.applied().size() + " actions; simulated overall score " + r.before().getOverallScore()
                + " -> " + r.after().getOverallScore() + "). Your poms were NOT changed; review, then apply with "
                + "'git apply <file>' in " + report.getWorkspace().getRoot() + ":");
        for (Path p : files) out.println("  " + p.toAbsolutePath());
    }

    private static final int MAX_PLAN = 15;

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

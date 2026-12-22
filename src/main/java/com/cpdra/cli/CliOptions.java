package com.cpdra.cli;

import com.cpdra.config.TestScopePolicy;
import com.cpdra.risk.Severity;

import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;

/**
 * Parsed command-line options. {@link #parse} throws {@link UsageException} for bad input
 * (the runner turns that into exit code 2).
 */
public final class CliOptions {

    /** Bad command line (exit code 2). */
    public static final class UsageException extends Exception {
        private static final long serialVersionUID = 1L;

        public UsageException(String message) {
            super(message);
        }
    }

    public static final String USAGE = String.join("\n",
            "Usage: java -cp build/classes com.cpdra.Main --cli <folder | .zip | GitHub link> [options]",
            "",
            "Reports (any number; the format can also come from --out's file name):",
            "  --out <file>              .html .pdf .csv .json .sarif .cdx.json (picked by extension)",
            "  --html <file>  --pdf <file>  --csv <file>  --json <file>  --sarif <file>  --sbom <file>",
            "  --render-png <file.png>   draw the dependency graph (and <file>-dsm.png) without a screen",
            "CI:",
            "  --fail-on <severity>      exit 1 if any finding is at least LOW|MEDIUM|HIGH|CRITICAL",
            "  --baseline <old.json>     compare with an earlier --json report (new / resolved / unchanged)",
            "  --fail-on-new             with --baseline: exit 1 only for NEW findings (at --fail-on level, default LOW)",
            "  --ignore-file <file>      suppression file (default: <folder>/.cpdra-ignore)",
            "  --explain <n|fingerprint> explain finding n (1 = first listed) in plain English",
            "  --ai <provider>           who explains: auto (default: first one set up), builtin (no AI, offline),",
            "                            gemini (free key: GEMINI_API_KEY), ollama (free, local), claude, custom",
            "                            (CPDRA_AI_URL). Project names are anonymised before anything is sent",
            "  --policy <file>           policy rules + gates (default: <folder>/.cpdra-policy.json); a failed gate exits 1",
            "Resolution:",
            "  --online                  use Maven Central, OSV.dev, CISA KEV and EPSS (cached in ~/.cpdra/cache)",
            "  --repo <dir>              extra local Maven repository (repeatable), e.g. samples/mock-repo",
            "  --no-m2                   don't read ~/.m2/repository",
            "  --no-transitive           only direct dependencies",
            "  --tree-file <file>        use 'mvn dependency:tree' output instead of resolving",
            "  --max-depth <n>           folder scan depth (default 12)",
            "  --scan-src                also scan build files inside module src/ folders (test fixtures)",
            "  --test-scope include|downweight|exclude   test/provided vulnerabilities (default downweight)",
            "Fixing:",
            "  --fix-plan                print the ranked fix plan",
            "  --patches <dir>           write unified-diff .patch files (your poms are never changed)",
            "  --insights                informational: outdated libraries, copyleft licenses, git change coupling",
            "Monte Carlo:",
            "  --trials <n>  --seed <n>  blast-radius simulation (default 10000 trials, seed 42; 0 = off)",
            "Other:",
            "  --quiet                   only the summary line",
            "  --help",
            "",
            "Exit codes: 0 = ok, 1 = findings at/above --fail-on (or new ones with --fail-on-new), 2 = usage or I/O error.");

    Path folder;
    String link;                       // a GitHub or https .zip link instead of a folder
    final List<Path> outputs = new ArrayList<>();
    final List<String[]> typedOutputs = new ArrayList<>(); // {format, path}
    Path renderPng;
    Severity failOn;
    Path baseline;
    boolean failOnNew;
    Path ignoreFile;
    Path policyFile;
    boolean online;
    final List<Path> repos = new ArrayList<>();
    boolean noM2;
    boolean noTransitive;
    Path treeFile;
    Integer maxDepth;
    boolean scanSrc;
    TestScopePolicy testScope;
    boolean fixPlan;
    String explain;                    // finding number (1 = first listed) or fingerprint
    String ai;                         // AI provider for --explain (null = auto)
    boolean insights;
    Path patchesDir;
    Integer trials;
    Long seed;
    boolean quiet;
    boolean help;

    private CliOptions() {
    }

    public static CliOptions parse(String[] args) throws UsageException {
        CliOptions o = new CliOptions();
        for (int i = 0; i < args.length; i++) {
            String a = args[i];
            switch (a) {
                case "--cli":
                    break;
                case "--help": case "-h":
                    o.help = true;
                    break;
                case "--out": o.outputs.add(path(args, ++i, a)); break;
                case "--html": case "--pdf": case "--csv": case "--json": case "--sarif": case "--sbom":
                    o.typedOutputs.add(new String[]{a.substring(2), path(args, ++i, a).toString()});
                    break;
                case "--render-png": o.renderPng = path(args, ++i, a); break;
                case "--fail-on":
                    o.failOn = Severity.parse(value(args, ++i, a));
                    if (o.failOn == null) throw new UsageException("--fail-on needs LOW, MEDIUM, HIGH or CRITICAL");
                    break;
                case "--baseline": o.baseline = path(args, ++i, a); break;
                case "--fail-on-new": o.failOnNew = true; break;
                case "--ignore-file": o.ignoreFile = path(args, ++i, a); break;
                case "--policy": o.policyFile = path(args, ++i, a); break;
                case "--online": o.online = true; break;
                case "--repo": o.repos.add(path(args, ++i, a)); break;
                case "--no-m2": o.noM2 = true; break;
                case "--no-transitive": o.noTransitive = true; break;
                case "--tree-file": o.treeFile = path(args, ++i, a); break;
                case "--max-depth": o.maxDepth = number(args, ++i, a); break;
                case "--scan-src": o.scanSrc = true; break;
                case "--test-scope":
                    try {
                        o.testScope = TestScopePolicy.valueOf(value(args, ++i, a).toUpperCase());
                    } catch (IllegalArgumentException e) {
                        throw new UsageException("--test-scope needs include, downweight or exclude");
                    }
                    break;
                case "--fix-plan": o.fixPlan = true; break;
                case "--explain": o.explain = value(args, ++i, a); break;
                case "--ai": o.ai = value(args, ++i, a); break;
                case "--insights": o.insights = true; break;
                case "--patches": o.patchesDir = path(args, ++i, a); break;
                case "--trials": o.trials = number(args, ++i, a); break;
                case "--seed": o.seed = (long) number(args, ++i, a); break;
                case "--quiet": case "-q": o.quiet = true; break;
                default:
                    if (a.startsWith("-")) throw new UsageException("unknown option " + a);
                    if (o.folder != null || o.link != null) throw new UsageException("only one folder can be analysed (got "
                            + (o.link != null ? o.link : o.folder) + " and " + a + ")");
                    if (com.cpdra.util.RepoDownloader.isLink(a)) o.link = a;
                    else o.folder = Paths.get(a);
            }
        }
        if (!o.help && o.folder == null && o.link == null) throw new UsageException("no folder given");
        if (o.failOnNew && o.baseline == null) throw new UsageException("--fail-on-new needs --baseline <old.json>");
        return o;
    }

    private static String value(String[] args, int i, String option) throws UsageException {
        if (i >= args.length || args[i].startsWith("--")) throw new UsageException(option + " needs a value");
        return args[i];
    }

    private static Path path(String[] args, int i, String option) throws UsageException {
        return Paths.get(value(args, i, option));
    }

    private static int number(String[] args, int i, String option) throws UsageException {
        try {
            int n = Integer.parseInt(value(args, i, option));
            if (n < 0) throw new NumberFormatException();
            return n;
        } catch (NumberFormatException e) {
            throw new UsageException(option + " needs a whole number >= 0");
        }
    }
}

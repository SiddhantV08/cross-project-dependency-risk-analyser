package com.cpdra;

import com.cpdra.analysis.BaselineComparison;
import com.cpdra.analysis.ProjectScore;
import com.cpdra.analysis.RiskAnalyzer;
import com.cpdra.analysis.RiskReport;
import com.cpdra.analysis.ScoringModel;
import com.cpdra.cli.CliRunner;
import com.cpdra.config.AnalysisConfig;
import com.cpdra.config.SuppressionFile;
import com.cpdra.graph.DependencyGraph;
import com.cpdra.risk.RiskFinding;
import com.cpdra.risk.Severity;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import static com.cpdra.RiskRulesTest.graph;
import static com.cpdra.RiskRulesTest.project;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The scoring model, suppressions and baseline comparison. */
class ScoringAndCiTest {

    private static final ScoringModel MODEL = new ScoringModel(AnalysisConfig.defaults());

    private static List<RiskFinding> criticals(String project, int n) {
        List<RiskFinding> out = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            out.add(RiskFinding.builder("test", "Test", Severity.CRITICAL).project(project).library("x:l" + i).version("1").problem("p").build());
        }
        return out;
    }

    private static ProjectScore score(List<ProjectScore> all, String key) {
        return all.stream().filter(s -> s.getProject().getKey().equals(key)).findFirst().orElseThrow();
    }

    @Test
    void scoreSaturatesInsteadOfCapping() {
        // version 1: 3 criticals = 5 criticals = 100
        DependencyGraph g = graph(project("a"), project("b"));
        int three = score(MODEL.score(g, criticals("t:a", 3)), "t:a").getScore();
        int five = score(MODEL.score(g, criticals("t:b", 5)), "t:b").getScore();
        assertTrue(three < five, three + " < " + five);
        assertTrue(five <= 100);
        assertEquals(0, score(MODEL.score(g, List.of()), "t:a").getScore());
    }

    @Test
    void riskPropagatesThroughDependencies() {
        // app -> core -> toxic: app has no findings of its own, but it is not "clean" any more
        DependencyGraph g = graph(project("toxic"), project("core", "toxic"), project("app", "core"));
        List<ProjectScore> s = MODEL.score(g, criticals("t:toxic", 3));
        double toxic = score(s, "t:toxic").getOwnRisk();
        assertEquals(toxic * 0.5, score(s, "t:core").getInheritedRisk(), 1e-6, "one hop: half");
        assertEquals(toxic * 0.25, score(s, "t:app").getInheritedRisk(), 1e-6, "two hops: a quarter");
        assertEquals("toxic", score(s, "t:core").getInheritedFrom(), "name of the project the risk comes from");
        assertTrue(score(s, "t:app").getScore() > 0);
    }

    @Test
    void criticalityRaisesSharedProjects() {
        DependencyGraph g = graph(project("core"), project("a", "core"), project("b", "core"), project("leaf"));
        List<RiskFinding> f = new ArrayList<>(criticals("t:core", 1));
        f.add(RiskFinding.builder("test", "Test", Severity.CRITICAL).project("t:leaf").library("x:z").version("1").problem("p").build());
        List<ProjectScore> s = MODEL.score(g, f);
        assertTrue(score(s, "t:core").getScore() > score(s, "t:leaf").getScore(), "same findings, but core breaks 2 others");
        assertTrue(score(s, "t:core").getCriticalityBonus() > 0);
    }

    @Test
    void overallIsNotHiddenByManyCleanProjects() {
        List<com.cpdra.model.Project> ps = new ArrayList<>();
        for (int i = 0; i < 20; i++) ps.add(project("clean" + i));
        ps.add(project("disaster"));
        DependencyGraph g = new DependencyGraph(ps);
        List<ProjectScore> s = MODEL.score(g, criticals("t:disaster", 5));
        int overall = MODEL.overall(s);
        double plainMean = s.stream().mapToInt(ProjectScore::getScore).average().orElse(0);
        assertTrue(plainMean < 10, "version 1 would report about " + plainMean);
        assertTrue(overall >= 45, "blend of max and mean: " + overall);
    }

    @Test
    void combineIsProbabilisticOr() {
        assertEquals(0, ScoringModel.combine(0, 0), 1e-9);
        assertEquals(75, ScoringModel.combine(50, 50), 1e-9);
        assertEquals(100, ScoringModel.combine(100, 20), 1e-9);
    }

    // ----- suppressions

    @Test
    void suppressionFile() {
        RiskFinding a = RiskFinding.builder("vulnerable-library", "V", Severity.HIGH).project("g:a").library("x:y").version("1").problem("p").build();
        RiskFinding b = RiskFinding.builder("snapshot-dependency", "S", Severity.LOW).project("g:b").problem("p").build();
        RiskFinding c = RiskFinding.builder("snapshot-dependency", "S", Severity.LOW).project("g:c").problem("p").build();
        String text = "# comment\n"
                + "fp:" + a.getFingerprint() + " | accepted: not reachable from user input | 2099-01-01\n"
                + "rule:snapshot-dependency project:g:b | internal pre-release, released next sprint\n"
                + "rule:snapshot-dependency\n"
                + "rule:version-conflict | old one | 2020-01-01\n"
                + "rule:x | bad date | soon\n";
        SuppressionFile sf = SuppressionFile.parse(text, ".cpdra-ignore", LocalDate.of(2026, 12, 1));
        SuppressionFile.Result r = sf.apply(List.of(a, b, c));
        assertEquals(List.of(c), r.active());
        assertEquals(2, r.suppressed().size());
        assertEquals(LocalDate.of(2099, 1, 1), r.suppressed().get(0).expires());
        String w = String.join("\n", sf.getWarnings());
        assertTrue(w.contains("line 4") && w.contains("reason is required"), w);
        assertTrue(w.contains("line 5") && w.contains("EXPIRED"), w);
        assertTrue(w.contains("line 6") && w.contains("expiry"), w);
    }

    @Test
    void ignoreFileInTheFolderIsUsed(@TempDir Path tmp) throws Exception {
        Path s2 = tmp.resolve("bank");
        copy(Path.of("samples", "sample2-circular-banking"), s2);
        Files.writeString(s2.resolve(".cpdra-ignore"), "rule:snapshot-dependency | credit-score 1.0 ships next week\n");
        RiskReport r = analyse(s2);
        assertTrue(r.getFindings().stream().noneMatch(f -> f.getRuleId().equals("snapshot-dependency")));
        assertEquals(1, r.getSuppressed().size());
        assertEquals("credit-score 1.0 ships next week", r.getSuppressed().get(0).reason());
    }

    // ----- baseline

    @Test
    void baselineShowsNewResolvedAndUnchanged(@TempDir Path tmp) throws Exception {
        Path proj = tmp.resolve("hospital");
        copy(Path.of("samples", "sample3-vulnerable-hospital"), proj);
        Path base = tmp.resolve("base.json");
        assertEquals(0, cli("--cli", proj.toString(), "--no-m2", "--trials", "0", "--quiet", "--json", base.toString()));

        // fix Log4Shell, add Spring4Shell somewhere new
        Path patient = proj.resolve("patient-service/pom.xml");
        Files.writeString(patient, Files.readString(patient).replace("2.14.1", "2.17.2"));
        Path lab = proj.resolve("lab-service/pom.xml");
        Files.writeString(lab, Files.readString(lab).replace("</dependencies>",
                "<dependency><groupId>org.springframework</groupId><artifactId>spring-beans</artifactId><version>5.3.10</version></dependency></dependencies>"));

        RiskReport now = analyse(proj);
        BaselineComparison cmp = BaselineComparison.compare(now, base);
        assertEquals(1, cmp.getNewFindings().size(), cmp.getNewFindings().toString());
        assertEquals("CVE-2022-22965", cmp.getNewFindings().get(0).getCveId());
        assertTrue(cmp.getResolved().stream().anyMatch(f -> f.problem().contains("CVE-2021-44228")));
        assertTrue(cmp.getUnchanged().size() > 5);

        assertEquals(1, cli("--cli", proj.toString(), "--no-m2", "--trials", "0", "--quiet", "--baseline", base.toString(),
                "--fail-on-new", "--fail-on", "HIGH"), "a new CRITICAL fails the build");
        // lab on the fixed 5.3.18: no new vulnerability, but a NEW version conflict (patient-service still has 5.3.10)
        Files.writeString(lab, Files.readString(lab).replace("<version>5.3.10</version>", "<version>5.3.18</version>"));
        assertEquals(1, cli("--cli", proj.toString(), "--no-m2", "--trials", "0", "--quiet", "--baseline", base.toString(),
                "--fail-on-new"), "--fail-on-new alone fails on any new finding (default LOW)");
        // the old CRITICALs are unchanged, so they don't fail the build with --fail-on-new
        assertEquals(0, cli("--cli", proj.toString(), "--no-m2", "--trials", "0", "--quiet", "--baseline", base.toString(),
                "--fail-on-new", "--fail-on", "HIGH"));
        assertEquals(2, cli("--cli", proj.toString(), "--baseline", tmp.resolve("nope.json").toString()));
        Files.writeString(tmp.resolve("bad.json"), "{\"hello\":1}");
        assertEquals(2, cli("--cli", proj.toString(), "--baseline", tmp.resolve("bad.json").toString()));
    }

    private static RiskReport analyse(Path folder) {
        return RiskAnalyzer.withDefaultRules(AnalysisConfig.builder().monteCarloTrials(0).build()).analyzeFolder(folder);
    }

    private static int cli(String... args) {
        PrintStream sink = new PrintStream(new ByteArrayOutputStream(), true, StandardCharsets.UTF_8);
        return new CliRunner(sink, sink).run(args);
    }

    static void copy(Path from, Path to) throws Exception {
        try (var files = Files.walk(from)) {
            for (Path p : (Iterable<Path>) files::iterator) {
                Path target = to.resolve(from.relativize(p).toString());
                if (Files.isDirectory(p)) Files.createDirectories(target);
                else Files.copy(p, target);
            }
        }
    }
}

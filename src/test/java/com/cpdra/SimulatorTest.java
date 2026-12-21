package com.cpdra;

import com.cpdra.analysis.RiskAnalyzer;
import com.cpdra.analysis.RiskReport;
import com.cpdra.config.AnalysisConfig;
import com.cpdra.risk.RiskFinding;
import com.cpdra.risk.rules.CircularDependencyRule;
import com.cpdra.sim.AutoFix;
import com.cpdra.sim.Commands;
import com.cpdra.sim.FixPlanner;
import com.cpdra.sim.PatchGenerator;
import com.cpdra.sim.PomEdit;
import com.cpdra.sim.SimulationDelta;
import com.cpdra.sim.WhatIfSimulator;
import com.cpdra.util.UnifiedDiff;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.stream.Stream;

import static com.cpdra.TestFiles.dep;
import static com.cpdra.TestFiles.deps;
import static com.cpdra.TestFiles.pom;
import static com.cpdra.TestFiles.write;
import static org.junit.jupiter.api.Assertions.*;

/** Phase 3: what-if simulator (Command + undo/redo), fix plan, and auto-fix patches. */
class SimulatorTest {

    private static final Path SAMPLE2 = Path.of("samples", "sample2-circular-banking");
    private static final Path SAMPLE3 = Path.of("samples", "sample3-vulnerable-hospital");

    private static RiskReport analyse(Path folder, Path... repos) {
        AnalysisConfig.Builder b = AnalysisConfig.builder().monteCarloTrials(0);
        for (Path r : repos) b.addRepository(r);
        return RiskAnalyzer.withDefaultRules(b.build()).analyzeFolder(folder);
    }

    /** A parent defines log4j.version; two children use it. */
    private static Path parentPropertyWorkspace(Path dir) throws IOException {
        write(dir, "pom.xml", pom("<groupId>org.demo</groupId><artifactId>parent</artifactId><version>1</version>"
                + "<packaging>pom</packaging><properties><log4j.version>2.14.1</log4j.version></properties>"));
        for (String child : List.of("a", "b")) {
            write(dir, child + "/pom.xml", pom("<parent><groupId>org.demo</groupId><artifactId>parent</artifactId>"
                    + "<version>1</version></parent><artifactId>" + child + "</artifactId>"
                    + deps(dep("org.apache.logging.log4j", "log4j-core", "${log4j.version}"))));
        }
        return dir;
    }

    @Test
    void bumpThroughAParentPropertyIsOneEditAndFixesEveryChild(@TempDir Path dir) throws IOException {
        RiskReport before = analyse(parentPropertyWorkspace(dir));
        assertTrue(before.getFindings().stream().anyMatch(f -> "CVE-2021-44228".equals(f.getCveId())));

        WhatIfSimulator sim = new WhatIfSimulator(before);
        WhatIfSimulator.Step step = sim.execute(new Commands.BumpLibrary("org.apache.logging.log4j:log4j-core", "2.17.1"));
        assertEquals(List.of(new PomEdit.SetProperty("org.demo:parent", "log4j.version", "2.17.1")), step.edits(),
                "the version lives in the parent's property, so that is the one place to change");
        assertTrue(sim.current().getFindings().stream().noneMatch(f -> f.getCveId() != null));
        assertEquals(0, sim.current().getScoreFor("org.demo:a").getScore());
        assertEquals(0, sim.current().getScoreFor("org.demo:b").getScore());
        assertTrue(Files.readString(dir.resolve("pom.xml")).contains("2.14.1"), "files are never touched");
    }

    @Test
    void undoAndRedoWalkTheHistory() {
        RiskReport base = analyse(SAMPLE2);
        WhatIfSimulator sim = new WhatIfSimulator(base);
        assertFalse(sim.canUndo());

        sim.execute(new Commands.CutEdge("com.bharatbank:accounts", "com.bharatbank:payments"));
        RiskReport afterCut = sim.current();
        assertTrue(afterCut.getOverallScore() < base.getOverallScore());

        sim.undo();
        assertSame(base, sim.current());
        assertTrue(sim.canRedo());
        sim.redo();
        assertSame(afterCut, sim.current());

        sim.undo();
        sim.execute(new Commands.CutEdge("com.bharatbank:credit-score", "com.bharatbank:loans"));
        assertFalse(sim.canRedo(), "a new command clears the redo stack");
        assertEquals(1, sim.history().size());
    }

    @Test
    void cuttingTheSuggestedEdgeResolvesTheLoopFinding() {
        RiskReport base = analyse(SAMPLE2);
        WhatIfSimulator sim = new WhatIfSimulator(base);
        sim.execute(new Commands.CutEdge("com.bharatbank:accounts", "com.bharatbank:payments"));
        SimulationDelta d = sim.delta();
        assertTrue(d.getResolved().stream().anyMatch(f -> f.getRuleId().equals(CircularDependencyRule.ID)
                && f.getSeverity() == com.cpdra.risk.Severity.CRITICAL));
        assertTrue(d.getIntroduced().isEmpty());
        assertEquals(1, sim.current().getGraph().getCyclicGroups().size(), "only the loans/credit-score loop is left");
    }

    @Test
    void commandsThatChangeNothingAreIgnored() {
        WhatIfSimulator sim = new WhatIfSimulator(analyse(SAMPLE2));
        assertNull(sim.execute(new Commands.CutEdge("com.bharatbank:loans", "com.bharatbank:payments")));
        assertNull(sim.execute(new Commands.BumpLibrary("no.such:library", "1.0")));
        assertFalse(sim.canUndo());
    }

    @Test
    void fixPlanIsRankedAndEveryNumberComesFromASimulation() {
        RiskReport base = analyse(SAMPLE3);
        List<FixPlanner.FixAction> plan = new FixPlanner(base).plan(20);
        assertFalse(plan.isEmpty());
        assertEquals("Upgrade commons-text to 1.10.0", plan.get(0).command().describe(),
                "Text4Shell in billing-service is the biggest win for one line of change");
        for (int i = 1; i < plan.size(); i++) {
            assertTrue(plan.get(i - 1).priority() >= plan.get(i).priority());
        }
        // re-run one action independently: same result
        FixPlanner.FixAction log4j = plan.stream().filter(a -> a.command().describe().contains("log4j-core")).findFirst()
                .orElseThrow();
        assertEquals("2.17.2", ((Commands.BumpLibrary) log4j.command()).version(),
                "lab-service already uses 2.17.2, so we do not plan an older 2.17.1");
        WhatIfSimulator sim = new WhatIfSimulator(base);
        sim.execute(log4j.command());
        assertEquals(log4j.delta().getOverallAfter(), sim.current().getOverallScore());
        assertEquals(5, log4j.delta().getResolved().size());
    }

    @Test
    void guavaKeepsItsJreFlavour() {
        List<FixPlanner.FixAction> plan = new FixPlanner(analyse(SAMPLE3)).plan(20);
        assertTrue(plan.stream().anyMatch(a -> a.command().describe().equals("Upgrade guava to 32.0.0-jre")));
    }

    @Test
    void transitiveVulnerabilityIsPinnedAndNewerVersionsAreNotDowngraded() {
        RiskReport base = analyse(Path.of("samples", "sample5-transitive-shop"), Path.of("samples", "mock-repo"));
        List<PomEdit> log4j = new Commands.BumpLibrary("org.apache.logging.log4j:log4j-core", "2.17.2")
                .edits(base.getWorkspace());
        assertEquals(List.of(new PomEdit.AddManagedVersion("com.example.shop:storefront",
                "org.apache.logging.log4j:log4j-core", "2.17.2")), log4j, "checkout already has 2.17.2");

        List<PomEdit> jackson = new Commands.BumpLibrary("com.fasterxml.jackson.core:jackson-databind", "2.12.7.1")
                .edits(base.getWorkspace());
        assertTrue(jackson.stream().noneMatch(e -> e.pomKey().equals("com.example.shop:checkout")),
                "checkout manages 2.15.2: an 'upgrade' to 2.12.7.1 must not touch it");

        WhatIfSimulator sim = new WhatIfSimulator(base);
        sim.execute(new Commands.BumpLibrary("org.apache.logging.log4j:log4j-core", "2.17.2"));
        assertTrue(sim.current().getFindings().stream()
                .noneMatch(f -> "CVE-2021-44228".equals(f.getCveId())), "the pinned version wins over the transitive one");
    }

    @Test
    void patchesApplyToACopyAndTheScoreDropsAsSimulated(@TempDir Path tmp) throws IOException {
        Path copy = tmp.resolve("hospital");
        copyTree(SAMPLE3, copy);
        Map<Path, String> originals = snapshot(SAMPLE3);

        RiskReport before = analyse(copy);
        AutoFix.Result fix = AutoFix.run(before, 15);
        List<Path> patches = PatchGenerator.write(before.getWorkspace(), fix.edits(), tmp.resolve("patches"));
        assertTrue(patches.stream().anyMatch(p -> p.getFileName().toString().equals("all-fixes.patch")));

        // apply every per-pom patch to the copy, like "patch -p1"
        for (PatchGenerator.PomPatch p : PatchGenerator.build(before.getWorkspace(), fix.edits())) {
            Path target = copy.resolve(p.relativePath());
            Files.writeString(target, UnifiedDiff.apply(Files.readString(target), p.diff()));
        }
        RiskReport after = analyse(copy);
        assertEquals(fix.after().getOverallScore(), after.getOverallScore(), "the simulation predicted the real result");
        assertTrue(after.getOverallScore() < before.getOverallScore() - 50, before.getOverallScore() + " -> " + after.getOverallScore());
        assertEquals(originals, snapshot(SAMPLE3), "the sample poms were not modified");
    }

    @Test
    void cycleCutPatchesBreakTheLoopsForReal(@TempDir Path tmp) throws IOException {
        Path copy = tmp.resolve("bank");
        copyTree(SAMPLE2, copy);
        RiskReport before = analyse(copy);
        AutoFix.Result fix = AutoFix.run(before, 10);
        for (PatchGenerator.PomPatch p : PatchGenerator.build(before.getWorkspace(), fix.edits())) {
            Path target = copy.resolve(p.relativePath());
            Files.writeString(target, UnifiedDiff.apply(Files.readString(target), p.diff()));
            assertTrue(Files.readString(target).contains("<!-- removed by cpdra:"));
        }
        RiskReport after = analyse(copy);
        assertTrue(after.getGraph().getCyclicGroups().isEmpty());
        assertEquals(fix.after().getOverallScore(), after.getOverallScore());
    }

    // ------------------------------------------------------------------ pom text editing

    @Test
    void textEditsKeepLayoutAndSkipPluginDependencies() {
        String xml = String.join("\r\n",
                "<project>",
                "\t<properties>",
                "\t\t<lib.v>1.0</lib.v>",
                "\t</properties>",
                "\t<dependencies>",
                "\t\t<dependency>",
                "\t\t\t<groupId>g</groupId>",
                "\t\t\t<artifactId>a</artifactId>",
                "\t\t\t<version>1.0</version>",
                "\t\t</dependency>",
                "\t</dependencies>",
                "\t<build><plugins><plugin><dependencies><dependency><groupId>g</groupId><artifactId>b</artifactId>"
                        + "<version>9</version></dependency></dependencies></plugin></plugins></build>",
                "</project>", "");
        String v = new PomEdit.SetDependencyVersion("x", "g:a", "2.0", false).applyToText(xml, null);
        assertEquals(xml.replace("\t\t\t<version>1.0</version>", "\t\t\t<version>2.0</version>"), v,
                "only that version changed; tabs and CRLF line endings are kept");

        String plugin = new PomEdit.SetDependencyVersion("x", "g:b", "10", false).applyToText(xml, null);
        assertEquals(xml, plugin, "plugin dependencies inside <build> are not project dependencies");

        String prop = new PomEdit.SetProperty("x", "new.v", "3").applyToText(xml, null);
        assertTrue(prop.contains("\t\t<new.v>3</new.v>\r\n\t</properties>"));

        String managed = new PomEdit.AddManagedVersion("x", "g:c", "4").applyToText(xml, null);
        assertTrue(managed.indexOf("<dependencyManagement>") < managed.indexOf("\t<dependencies>"));
        assertTrue(managed.contains("\t\t\t\t<artifactId>c</artifactId>\r\n"));

        String removed = new PomEdit.RemoveDependency("x", "g:a", "test").applyToText(xml, null);
        assertFalse(removed.contains("<artifactId>a</artifactId>"));
        assertTrue(removed.contains("\t\t<!-- removed by cpdra: g:a (test) -->\r\n"));
    }

    @Test
    void parentVersionEdit() {
        String xml = "<project>\n  <parent>\n    <groupId>g</groupId>\n    <artifactId>p</artifactId>\n"
                + "    <version>1</version>\n  </parent>\n  <artifactId>c</artifactId>\n  <version>5</version>\n</project>\n";
        String out = new PomEdit.SetParentVersion("g:c", "2").applyToText(xml, null);
        assertTrue(out.contains("<version>2</version>\n  </parent>"));
        assertTrue(out.contains("<version>5</version>"), "the project's own version is untouched");
    }

    @Test
    void unifiedDiffRoundTrip() {
        Random r = new Random(7);
        for (int round = 0; round < 200; round++) {
            List<String> a = new ArrayList<>();
            for (int i = 0; i < r.nextInt(30); i++) a.add("line " + r.nextInt(8));
            List<String> b = new ArrayList<>(a);
            for (int e = 0; e < 4; e++) {
                int op = r.nextInt(3);
                if (op == 0 || b.isEmpty()) b.add(r.nextInt(b.size() + 1), "new " + r.nextInt(5));
                else if (op == 1) b.remove(r.nextInt(b.size()));
                else b.set(r.nextInt(b.size()), "changed " + r.nextInt(5));
            }
            String before = a.isEmpty() ? "" : String.join("\n", a) + "\n";
            String after = b.isEmpty() ? "" : String.join("\n", b) + "\n";
            String diff = UnifiedDiff.diff("f", before, after);
            assertEquals(after, diff.isEmpty() ? before : UnifiedDiff.apply(before, diff), "round " + round);
        }
    }

    // ------------------------------------------------------------------ helpers

    private static void copyTree(Path from, Path to) throws IOException {
        try (Stream<Path> s = Files.walk(from)) {
            for (Path p : (Iterable<Path>) s::iterator) {
                Path target = to.resolve(from.relativize(p).toString());
                if (Files.isDirectory(p)) Files.createDirectories(target);
                else Files.copy(p, target);
            }
        }
    }

    /** Every file's bytes (as ISO-8859-1 text, so the map can be compared with equals). */
    private static Map<Path, String> snapshot(Path folder) throws IOException {
        Map<Path, String> out = new LinkedHashMap<>();
        try (Stream<Path> s = Files.walk(folder)) {
            for (Path p : (Iterable<Path>) s::iterator) {
                if (Files.isRegularFile(p)) out.put(p, new String(Files.readAllBytes(p), StandardCharsets.ISO_8859_1));
            }
        }
        return out;
    }
}

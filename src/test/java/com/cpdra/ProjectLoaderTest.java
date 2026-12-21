package com.cpdra;

import com.cpdra.parser.LoadResult;
import com.cpdra.parser.ProjectLoader;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Random;

import static com.cpdra.TestFiles.dep;
import static com.cpdra.TestFiles.deps;
import static com.cpdra.TestFiles.pom;
import static com.cpdra.TestFiles.write;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** One bad file must be a warning, never a crash (bug #1 and the loader fixes). */
class ProjectLoaderTest {

    @TempDir
    Path tmp;

    private static String project(String a, String inner) {
        return pom("<groupId>g</groupId><artifactId>" + a + "</artifactId><version>1.0</version>" + inner);
    }

    @Test
    void hugeVersionNumberDoesNotKillTheScan() throws Exception {
        // version 1: NumberFormatException escaped the loader and the whole run died
        write(tmp, "a/pom.xml", project("a", deps(dep("x", "y", "20240101123456"))));
        write(tmp, "b/pom.xml", project("b", ""));
        LoadResult r = new ProjectLoader().load(tmp);
        assertEquals(2, r.getProjects().size());
    }

    @Test
    void brokenPomIsSkippedWithWarning() throws Exception {
        write(tmp, "ok/pom.xml", project("ok", ""));
        write(tmp, "bad/pom.xml", "<project><groupId>g</groupId><artifactId>cut");
        write(tmp, "nogroup/pom.xml", pom("<artifactId>orphan</artifactId>"));
        LoadResult r = new ProjectLoader().load(tmp);
        assertEquals(1, r.getProjects().size());
        assertEquals(2, r.getWarnings().size(), r.getWarnings().toString());
        assertTrue(r.getWarnings().stream().anyMatch(w -> w.contains("bad")));
    }

    @Test
    void duplicateKeysAreReportedWithBothVersions() throws Exception {
        write(tmp, "one/pom.xml", pom("<groupId>g</groupId><artifactId>same</artifactId><version>1.0</version>"));
        write(tmp, "two/pom.xml", pom("<groupId>g</groupId><artifactId>same</artifactId><version>2.0</version>"));
        LoadResult r = new ProjectLoader().load(tmp);
        assertEquals(1, r.getProjects().size());
        assertEquals("2.0", r.getProjects().get(0).getVersion().getText(), "the newer copy is kept");
        String w = String.join("\n", r.getWarnings());
        assertTrue(w.contains("1.0") && w.contains("2.0"), w);
    }

    @Test
    void tooDeepFoldersAreWarnedAbout() throws Exception {
        write(tmp, "a/b/c/d/pom.xml", project("deep", ""));
        LoadResult r = new ProjectLoader(2, com.cpdra.resolve.PomRepository.NONE).load(tmp);
        assertEquals(0, r.getProjects().size());
        assertTrue(r.getWarnings().stream().anyMatch(w -> w.toLowerCase().contains("deep")), r.getWarnings().toString());
    }

    @Test
    void buildFoldersAreIgnored() throws Exception {
        write(tmp, "app/pom.xml", project("app", ""));
        write(tmp, "app/target/classes/META-INF/maven/g/app/pom.xml", project("app", ""));
        write(tmp, "node_modules/x/pom.xml", project("x", ""));
        LoadResult r = new ProjectLoader().load(tmp);
        assertEquals(1, r.getProjects().size());
        assertTrue(r.getWarnings().isEmpty(), r.getWarnings().toString());
    }

    @Test
    void parentLoopDoesNotHang() throws Exception {
        write(tmp, "a/pom.xml", pom("<parent><groupId>g</groupId><artifactId>b</artifactId><version>1</version>"
                + "<relativePath>../b/pom.xml</relativePath></parent><artifactId>a</artifactId><version>1</version>"));
        write(tmp, "b/pom.xml", pom("<parent><groupId>g</groupId><artifactId>a</artifactId><version>1</version>"
                + "<relativePath>../a/pom.xml</relativePath></parent><artifactId>b</artifactId><version>1</version>"));
        LoadResult r = assertDoesNotThrow(() -> new ProjectLoader().load(tmp));
        assertEquals(2, r.getProjects().size() + 0);
        assertTrue(r.getWarnings().stream().anyMatch(w -> w.toLowerCase().contains("loop")), r.getWarnings().toString());
    }

    // ----- fuzz: random garbage must never throw out of the loader

    private static final String[] PIECES = {"<project>", "</project>", "<groupId>", "</groupId>", "g", "<artifactId>",
        "</artifactId>", "a", "<version>", "</version>", "${", "}", "${x}", "1.0", "20240101123456999999999", "[1.0,",
        "(,2]", "<dependencies>", "</dependencies>", "<dependency>", "</dependency>", "<parent>", "</parent>",
        "<relativePath>", "../../../../etc", "</relativePath>", "<properties>", "</properties>", "<x>", "</x>", "<scope>",
        "import", "</scope>", "<type>pom</type>", "&amp;", "&bogus;", "<!--", "-->", "<![CDATA[", "]]>", "\u0000", "é",
        "<dependencyManagement>", "</dependencyManagement>", "-SNAPSHOT", "..", ":", " ", "\n"};

    @RepeatedTest(40)
    void randomGarbageNeverThrows(org.junit.jupiter.api.RepetitionInfo info) throws Exception {
        Random rnd = new Random(1000L + info.getCurrentRepetition());
        Path dir = Files.createTempDirectory(tmp, "fuzz");
        for (int f = 0; f < 4; f++) {
            StringBuilder s = new StringBuilder(rnd.nextBoolean() ? "<project><groupId>g</groupId><artifactId>p" + f
                    + "</artifactId><version>1</version>" : "");
            int n = rnd.nextInt(60);
            for (int i = 0; i < n; i++) s.append(PIECES[rnd.nextInt(PIECES.length)]);
            if (rnd.nextBoolean()) s.append("</project>");
            Path p = dir.resolve("m" + f).resolve("pom.xml");
            Files.createDirectories(p.getParent());
            Files.writeString(p, s.toString(), StandardCharsets.UTF_8);
        }
        Files.write(dir.resolve("m0/pom.xml"), randomBytes(rnd), java.nio.file.StandardOpenOption.APPEND);
        LoadResult r = assertDoesNotThrow(() -> new ProjectLoader().load(dir));
        // and the rest of the pipeline survives too
        assertDoesNotThrow(() -> com.cpdra.analysis.RiskAnalyzer.withDefaultRules().analyze("fuzz", r.getProjects(), r.getWarnings()));
    }

    private static byte[] randomBytes(Random rnd) {
        byte[] b = new byte[rnd.nextInt(40)];
        rnd.nextBytes(b);
        return b;
    }
}

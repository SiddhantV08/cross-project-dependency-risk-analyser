package com.cpdra;

import com.cpdra.analysis.Insights;
import com.cpdra.analysis.RiskAnalyzer;
import com.cpdra.analysis.RiskReport;
import com.cpdra.config.AnalysisConfig;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static com.cpdra.TestFiles.dep;
import static com.cpdra.TestFiles.deps;
import static com.cpdra.TestFiles.pom;
import static com.cpdra.TestFiles.write;
import static org.junit.jupiter.api.Assertions.*;

/** Stretch features: copyleft license check and hidden change coupling from git history (informational only). */
class InsightsTest {

    private static RiskReport analyse(Path folder, Path... repos) {
        AnalysisConfig.Builder b = AnalysisConfig.builder().monteCarloTrials(0);
        for (Path r : repos) b.addRepository(r);
        return RiskAnalyzer.withDefaultRules(b.build()).analyzeFolder(folder);
    }

    @Test
    void gplLibraryIsReportedWithItsPath() {
        RiskReport r = analyse(Path.of("samples", "sample5-transitive-shop"), Path.of("samples", "mock-repo"));
        List<Map<String, Object>> lic = Insights.copyleftLicenses(r);
        assertEquals(1, lic.size(), lic.toString());
        assertEquals("com.example.shop:storefront", lic.get(0).get("project"));
        assertEquals("org.acme.legacy:legacy-utils:2.0", lic.get(0).get("library"));
        int before = r.getOverallScore();
        assertEquals(before, r.withInsights(Insights.compute(r, 10)).getOverallScore(), "insights never change scores");
    }

    @Test
    void copyleftClassification() {
        assertTrue(invokeIsCopyleft("GNU General Public License v3.0"));
        assertTrue(invokeIsCopyleft("AGPL-3.0"));
        assertFalse(invokeIsCopyleft("GNU Lesser General Public License"));
        assertFalse(invokeIsCopyleft("GPL-2.0 with Classpath Exception"));
        assertFalse(invokeIsCopyleft("Apache License, Version 2.0"));
    }

    private static boolean invokeIsCopyleft(String l) {
        try {
            java.lang.reflect.Method m = Insights.class.getDeclaredMethod("isCopyleft", String.class);
            m.setAccessible(true);
            return (Boolean) m.invoke(null, l);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    @Test
    void projectsThatAlwaysChangeTogetherAreFlagged(@TempDir Path dir) throws Exception {
        Assumptions.assumeTrue(git(dir, "init", "-q") == 0, "git is not installed");
        git(dir, "config", "user.email", "test@example.invalid");
        git(dir, "config", "user.name", "test");
        git(dir, "config", "commit.gpgsign", "false");
        write(dir, "orders/pom.xml", pom("<groupId>g</groupId><artifactId>orders</artifactId><version>1</version>"));
        write(dir, "billing/pom.xml", pom("<groupId>g</groupId><artifactId>billing</artifactId><version>1</version>"));
        write(dir, "web/pom.xml", pom("<groupId>g</groupId><artifactId>web</artifactId><version>1</version>"
                + deps(dep("g", "orders", "1"))));
        commit(dir, "start");
        for (int i = 0; i < 4; i++) {
            // orders and billing share a database table: every schema change touches both
            write(dir, "orders/schema.sql", "v" + i);
            write(dir, "billing/schema.sql", "v" + i);
            commit(dir, "schema " + i);
            write(dir, "web/page" + i + ".html", "x");
            write(dir, "orders/api" + i + ".txt", "x");
            commit(dir, "feature " + i);
        }
        RiskReport r = analyse(dir);
        List<Map<String, Object>> cc = Insights.changeCoupling(r, 100);
        assertEquals(1, cc.size(), cc.toString());
        assertEquals(List.of("g:billing", "g:orders"), cc.get(0).get("projects"));
        assertEquals(5, cc.get(0).get("changedTogether"), "4 schema commits + the first commit");
        // web + orders change together too, but web declares the dependency: not hidden
    }

    @Test
    void notAGitRepositoryGivesNoCouplingAndNoError(@TempDir Path dir) throws IOException {
        write(dir, "a/pom.xml", pom("<groupId>g</groupId><artifactId>a</artifactId><version>1</version>"));
        assertTrue(Insights.changeCoupling(analyse(dir), 100).isEmpty());
    }

    private static void commit(Path dir, String msg) throws Exception {
        git(dir, "add", "-A");
        assertEquals(0, git(dir, "commit", "-q", "-m", msg));
    }

    private static int git(Path dir, String... args) throws Exception {
        List<String> cmd = new ArrayList<>(List.of("git", "-C", dir.toString()));
        cmd.addAll(List.of(args));
        try {
            Process p = new ProcessBuilder(cmd).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
            return p.waitFor();
        } catch (IOException e) {
            return -1;
        }
    }
}

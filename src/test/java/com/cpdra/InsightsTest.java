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
    void stalenessComesFromMavenMetadata() {
        RiskReport r = analyse(Path.of("samples", "sample3-vulnerable-hospital"), Path.of("samples", "mock-repo"));
        List<Map<String, Object>> st = Insights.staleness(r);
        Map<String, Object> guava = find(st, "org.medicare:lab-service", "com.google.guava:guava");
        assertEquals("33.4.0-jre", guava.get("latest"), "the -jre flavour stays -jre (33.4.0-android is ignored)");
        assertEquals(2, guava.get("majorsBehind"));
        assertEquals("major", guava.get("kind"));
        Map<String, Object> cc = find(st, "org.medicare:reports-service", "commons-collections:commons-collections");
        assertEquals("3.2.2", cc.get("latest"), "date-style versions like 20040616 are not 'newer'");
        assertEquals(1, cc.get("newerReleases"));
        Map<String, Object> log4j = find(st, "org.medicare:patient-service", "org.apache.logging.log4j:log4j-core");
        assertEquals("2.24.3", log4j.get("latest"), "3.0.0-beta2 is a pre-release and is ignored");
        assertEquals("minor", log4j.get("kind"));
        assertTrue(st.stream().noneMatch(x -> x.get("library").equals("mysql:mysql-connector-java")),
                "no version list available = not reported (never guessed)");
        assertEquals("major", st.get(0).get("kind"), "sorted: most major versions behind first");
    }

    @Test
    void noMetadataMeansNoStalenessAndNoNetwork() {
        assertTrue(Insights.staleness(analyse(Path.of("samples", "sample3-vulnerable-hospital"))).isEmpty());
    }

    @Test
    void stalenessOnlineUsesCentralMetadataAndCachesIt(@TempDir Path cache) throws Exception {
        FakeTransport net = new FakeTransport(Path.of("samples", "mock-repo"));   // plays Maven Central
        com.cpdra.resolve.RemoteRepository central =
                new com.cpdra.resolve.RemoteRepository(com.cpdra.resolve.RemoteRepository.MAVEN_CENTRAL, cache, net);
        assertTrue(central.availableVersions("org.yaml", "snakeyaml").contains("2.3"));
        assertTrue(java.nio.file.Files.isRegularFile(cache.resolve("org/yaml/snakeyaml/maven-metadata.xml")));
        int before = net.requests.size();
        new com.cpdra.resolve.RemoteRepository(com.cpdra.resolve.RemoteRepository.MAVEN_CENTRAL, cache, net)
                .availableVersions("org.yaml", "snakeyaml");
        assertEquals(before, net.requests.size(), "fresh metadata is read from the cache");
        assertTrue(central.availableVersions("no.such", "lib").isEmpty());
        assertTrue(central.availableVersions("..", "x").isEmpty(), "path tricks refused");
    }

    private static Map<String, Object> find(List<Map<String, Object>> list, String project, String library) {
        return list.stream().filter(x -> x.get("project").equals(project) && x.get("library").equals(library))
                .findFirst().orElseThrow(() -> new AssertionError(project + " " + library + " not in " + list));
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

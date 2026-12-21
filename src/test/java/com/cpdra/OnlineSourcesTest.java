package com.cpdra;

import com.cpdra.analysis.RiskAnalyzer;
import com.cpdra.analysis.RiskReport;
import com.cpdra.config.AnalysisConfig;
import com.cpdra.model.Version;
import com.cpdra.resolve.RemoteRepository;
import com.cpdra.risk.RiskFinding;
import com.cpdra.risk.Severity;
import com.cpdra.vuln.OsvClient;
import com.cpdra.vuln.VulnerabilityEntry;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** OSV.dev, CISA KEV, EPSS and Maven Central, all played back from recorded files (never the real network). */
class OnlineSourcesTest {

    @TempDir
    Path cache;

    private static Set<String> cves(List<VulnerabilityEntry> l) {
        return l.stream().map(VulnerabilityEntry::getCveId).collect(Collectors.toSet());
    }

    @Test
    void osvRangesAreCheckedLocally() throws Exception {
        OsvClient osv = new OsvClient(new FakeTransport(null), cache);
        String core = "org.apache.logging.log4j:log4j-core";
        Map<String, List<VulnerabilityEntry>> r = osv.lookup(List.of(core + ":2.14.1", core + ":2.16.0", core + ":2.17.1",
                core + ":2.12.2"));
        assertTrue(cves(r.get(core + ":2.14.1")).contains("CVE-2021-44228"));
        assertFalse(cves(r.get(core + ":2.16.0")).contains("CVE-2021-44228"), "the fake returns every id; ranges decide");
        assertTrue(cves(r.get(core + ":2.16.0")).contains("CVE-2021-45105"));
        assertFalse(cves(r.get(core + ":2.12.2")).contains("CVE-2021-44228"), "2.12.2 is a backport fix");
        assertFalse(cves(r.get(core + ":2.17.1")).contains("CVE-2021-44832"));
        VulnerabilityEntry log4shell = r.get(core + ":2.14.1").stream().filter(e -> e.hasId("CVE-2021-44228")).findFirst().orElseThrow();
        assertEquals(Severity.CRITICAL, log4shell.getSeverity());
        assertEquals(10.0, log4shell.getCvss());
        assertEquals("osv", log4shell.getSource());
        assertTrue(log4shell.getId().startsWith("GHSA-"), "OSV's id; the CVE is an alias");
        assertTrue(Files.isDirectory(cache.resolve("osv").resolve("vulns")), "records are cached");
    }

    @Test
    void onlineAnalysisUsesOsvKevAndEpss() throws Exception {
        FakeTransport net = new FakeTransport(null);
        AnalysisConfig config = AnalysisConfig.builder().online(true).cacheDir(cache).monteCarloTrials(0).build();
        RiskReport r = RiskAnalyzer.withDefaultRules(config).withTransport(net)
                .analyzeFolder(Path.of("samples", "sample3-vulnerable-hospital"));
        assertNotNull(r);
        assertTrue(r.getVulnerabilitySource().contains("OSV.dev"), r.getVulnerabilitySource());
        assertTrue(r.getVulnerabilitySource().contains("CISA KEV"));
        assertTrue(net.requests.stream().anyMatch(q -> q.startsWith("POST https://api.osv.dev/v1/querybatch")));
        RiskFinding log4shell = r.getFindings().stream().filter(f -> "CVE-2021-44228".equals(f.getCveId())).findFirst().orElseThrow();
        assertTrue(log4shell.isKnownExploited());
        // OSV knows more than the 16 built-in entries (e.g. older jackson-databind and snakeyaml CVEs)
        long offline = RiskAnalyzer.withDefaultRules(AnalysisConfig.builder().monteCarloTrials(0).build())
                .analyzeFolder(Path.of("samples", "sample3-vulnerable-hospital")).getFindings().size();
        assertTrue(r.getFindings().size() > offline, r.getFindings().size() + " vs " + offline);
        // same CVE → same fingerprint online and offline, so baselines work across modes
        RiskReport off = RiskAnalyzer.withDefaultRules(AnalysisConfig.builder().monteCarloTrials(0).build())
                .analyzeFolder(Path.of("samples", "sample3-vulnerable-hospital"));
        String fpOff = off.getFindings().stream().filter(f -> "CVE-2021-44228".equals(f.getCveId())).findFirst().orElseThrow().getFingerprint();
        assertEquals(fpOff, log4shell.getFingerprint());
    }

    @Test
    void networkDownFallsBackToBuiltInWithWarnings() throws Exception {
        FakeTransport net = new FakeTransport(null);
        net.down = true;
        AnalysisConfig config = AnalysisConfig.builder().online(true).cacheDir(cache).monteCarloTrials(0).build();
        RiskReport r = RiskAnalyzer.withDefaultRules(config).withTransport(net)
                .analyzeFolder(Path.of("samples", "sample3-vulnerable-hospital"));
        assertNotNull(r, "never fails because of the network");
        assertTrue(r.getWarnings().stream().anyMatch(w -> w.contains("OSV.dev not reachable")), r.getWarnings().toString());
        assertTrue(r.getWarnings().stream().anyMatch(w -> w.contains("KEV")));
        assertTrue(r.getFindings().stream().anyMatch(f -> "CVE-2021-44228".equals(f.getCveId())), "built-in data still works");
    }

    @Test
    void offlineByDefaultMeansNoRequests() throws Exception {
        FakeTransport net = new FakeTransport(null);
        RiskAnalyzer.withDefaultRules(AnalysisConfig.builder().monteCarloTrials(0).build()).withTransport(net)
                .analyzeFolder(Path.of("samples", "sample3-vulnerable-hospital"));
        assertTrue(net.requests.isEmpty(), net.requests.toString());
    }

    @Test
    void mavenCentralIsCachedOnDisk() throws Exception {
        FakeTransport net = new FakeTransport(TransitiveResolutionTest.MOCK_REPO);
        RemoteRepository central = new RemoteRepository(RemoteRepository.MAVEN_CENTRAL, cache, net);
        assertNotNull(central.find("org.acme", "acme-commons", "1.1"));
        assertNull(central.find("org.acme", "does-not-exist", "1"));
        assertNull(central.find("..", "x", "1"), "path tricks refused");
        assertTrue(Files.isRegularFile(cache.resolve("org/acme/acme-commons/1.1/acme-commons-1.1.pom")));
        int before = net.requests.size();
        RemoteRepository again = new RemoteRepository(RemoteRepository.MAVEN_CENTRAL, cache, net);
        assertNotNull(again.find("org.acme", "acme-commons", "1.1"));
        assertEquals(before, net.requests.size(), "second run reads the cache");
    }

    @Test
    void onlineTransitiveResolutionThroughMavenCentral() throws Exception {
        FakeTransport net = new FakeTransport(TransitiveResolutionTest.MOCK_REPO); // plays "Maven Central"
        AnalysisConfig config = AnalysisConfig.builder().online(true).cacheDir(cache).monteCarloTrials(0).build();
        RiskReport r = RiskAnalyzer.withDefaultRules(config).withTransport(net).analyzeFolder(TransitiveResolutionTest.SAMPLE5);
        assertTrue(r.getFindings().stream().anyMatch(f -> "CVE-2021-44228".equals(f.getCveId())
                && f.getEvidencePath().size() == 3));
    }

    @Test
    void osvRecordWithLastAffectedAndOpenRange() {
        Map<String, Object> rec = com.cpdra.util.Json.parseObject("{\"id\":\"X-1\",\"affected\":[{\"package\":{\"name\":\"a:b\",\"ecosystem\":\"Maven\"},"
                + "\"ranges\":[{\"type\":\"ECOSYSTEM\",\"events\":[{\"introduced\":\"1.0\"},{\"last_affected\":\"1.4\"},{\"introduced\":\"3.0\"}]}]},"
                + "{\"package\":{\"name\":\"other:pkg\",\"ecosystem\":\"Maven\"},\"ranges\":[{\"type\":\"ECOSYSTEM\",\"events\":[{\"introduced\":\"0\"}]}]}],"
                + "\"database_specific\":{\"severity\":\"MODERATE\"}}");
        VulnerabilityEntry e = OsvClient.toEntry(rec, "a:b");
        assertEquals(Severity.MEDIUM, e.getSeverity());
        assertTrue(e.affects(new Version("1.4")));
        assertFalse(e.affects(new Version("1.5")));
        assertTrue(e.affects(new Version("3.2")), "introduced with no end = still affected");
        assertNull(OsvClient.toEntry(rec, "not:there"));
    }
}

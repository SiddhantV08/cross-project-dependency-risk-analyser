package com.cpdra;

import com.cpdra.analysis.RiskAnalyzer;
import com.cpdra.analysis.RiskReport;
import com.cpdra.cli.CliRunner;
import com.cpdra.config.AnalysisConfig;
import com.cpdra.model.Version;
import com.cpdra.policy.Policy;
import com.cpdra.policy.PolicyGates;
import com.cpdra.policy.PolicyRule;
import com.cpdra.risk.RiskFinding;
import com.cpdra.risk.Severity;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** The team policy file: rules become scored findings, gates decide pass/fail. */
class PolicyTest {

    private static final Path SAMPLE3 = Path.of("samples", "sample3-vulnerable-hospital");
    private static final Path SAMPLE5 = Path.of("samples", "sample5-transitive-shop");
    private static final Path MOCK = Path.of("samples", "mock-repo");

    private static Policy policy(String json) {
        List<String> w = new ArrayList<>();
        Policy p = Policy.parse(json, null, w);
        assertTrue(w.isEmpty(), w.toString());
        return p;
    }

    private static RiskReport analyse(Path folder, Policy policy) {
        return RiskAnalyzer.withDefaultRules(AnalysisConfig.builder().monteCarloTrials(0).addRepository(MOCK)
                .policy(policy).build()).analyzeFolder(folder);
    }

    private static List<RiskFinding> policyFindings(RiskReport r) {
        return r.getFindings().stream().filter(f -> f.getRuleId().equals(PolicyRule.ID)).toList();
    }

    @Test
    void globsAndVersionBounds() {
        assertTrue(Policy.matches("org.apache.*:*", "org.apache.logging.log4j:log4j-core"));
        assertFalse(Policy.matches("org.apache.*:*", "org.yaml:snakeyaml"));
        assertTrue(Policy.matches("a.b:c?", "a.b:c1"));
        assertFalse(Policy.matches("a.b:c", "aXb:c"), "dots are literal, not regex");
        Policy.BannedLibrary b = new Policy.BannedLibrary("x:y", Version.parseOrNull("2.0"), Severity.HIGH, null);
        assertTrue(b.matches("x:y", Version.parseOrNull("1.9")));
        assertFalse(b.matches("x:y", Version.parseOrNull("2.0")));
    }

    @Test
    void bannedLibraryIsAScoredFinding() {
        RiskReport without = analyse(SAMPLE3, Policy.NONE);
        RiskReport with = analyse(SAMPLE3, policy("""
                {"rules": {"bannedLibraries": [{"library": "commons-collections:*", "below": "3.2.2",
                  "severity": "CRITICAL", "reason": "deserialization"}]}}"""));
        List<RiskFinding> f = policyFindings(with);
        assertEquals(1, f.size(), f.toString());
        assertEquals("org.medicare:reports-service", f.get(0).getProjectKey());
        assertEquals("3.2.2", f.get(0).getFixVersion());
        assertTrue(f.get(0).getProblem().contains("deserialization"));
        assertTrue(policyFindings(without).isEmpty());
        int before = without.getScores().stream().filter(s -> s.getProject().getArtifactId().equals("reports-service"))
                .findFirst().get().getScore();
        int after = with.getScores().stream().filter(s -> s.getProject().getArtifactId().equals("reports-service"))
                .findFirst().get().getScore();
        assertTrue(after > before, before + " -> " + after);
    }

    @Test
    void transitiveBannedLibraryShowsThePath() {
        RiskReport r = analyse(SAMPLE5, policy("""
                {"rules": {"bannedLibraries": [{"library": "org.apache.commons:commons-text"}]}}"""));
        RiskFinding f = policyFindings(r).get(0);
        assertTrue(f.getEvidencePath().size() > 2, f.getEvidencePath().toString());
        assertTrue(f.getProblem().contains("brought in via"));
    }

    @Test
    void bannedLicenseAndStaleness() {
        List<RiskFinding> lic = policyFindings(analyse(SAMPLE5, policy("""
                {"rules": {"bannedLicenses": {"match": ["GPL"]}}}""")));
        assertEquals(1, lic.size(), lic.toString());
        assertEquals("org.acme.legacy:legacy-utils", lic.get(0).getLibraryKey());
        assertEquals(Severity.HIGH, lic.get(0).getSeverity());

        List<RiskFinding> old = policyFindings(analyse(SAMPLE3, policy("""
                {"rules": {"maxMajorsBehind": {"value": 1, "severity": "LOW"}}}""")));
        assertEquals(1, old.size(), "only guava is 2 majors behind; snakeyaml is 1");
        assertEquals("com.google.guava:guava", old.get(0).getLibraryKey());
        assertEquals(Severity.LOW, old.get(0).getSeverity());
    }

    @Test
    void lesserGplIsAllowedByDefault() {
        Policy.LicenseRule r = policy("""
                {"rules": {"bannedLicenses": {"match": ["GPL"]}}}""").getBannedLicenses();
        assertTrue(r.matches("GNU General Public License v3.0"));
        assertFalse(r.matches("GNU Lesser General Public License"));
        assertFalse(r.matches("GPL v2 with Classpath Exception"));
        assertFalse(r.matches("Apache License 2.0"));
    }

    @Test
    void gatesPassAndFail() {
        RiskReport r = analyse(SAMPLE3, policy("""
                {"gates": {"maxOverallScore": 95, "maxProjectScore": [{"projects": "*-service", "max": 50},
                  {"projects": "nothing-*", "max": 1}], "maxFindings": {"CRITICAL": 0, "low": 10}}}"""));
        Map<String, Boolean> byName = new java.util.LinkedHashMap<>();
        for (Map<String, Object> g : r.getPolicyGates()) byName.put((String) g.get("gate"), (Boolean) g.get("passed"));
        assertEquals(List.of(true, false, true, true, false), new ArrayList<>(byName.values()), byName.toString());
        assertTrue(PolicyGates.anyFailed(r.getPolicyGates()));
        assertTrue(analyse(SAMPLE3, Policy.NONE).getPolicyGates().isEmpty());
    }

    @Test
    void badPolicyFilesWarnButNeverCrash() {
        List<String> w = new ArrayList<>();
        assertSame(Policy.NONE, Policy.parse("{ not json", null, w));
        assertEquals(1, w.size());
        w.clear();
        Policy p = Policy.parse("""
                {"rulez": {}, "rules": {"bannedLibraries": [{"library": "nocolon"}, {"library": "a:b", "below": "x y z!"},
                 {"library": "c:d", "severity": "SCARY"}]}, "gates": {"maxFindings": {"HUGE": 1}}}""", null, w);
        assertEquals(1, p.getBannedLibraries().size());
        assertEquals(Severity.HIGH, p.getBannedLibraries().get(0).severity());
        assertEquals(5, w.size(), w.toString());
    }

    @Test
    void cliFailsOnAGateAndReadsTheFolderPolicy(@TempDir Path tmp) throws Exception {
        Path folder = tmp.resolve("shop");
        for (Path f : (Iterable<Path>) Files.walk(SAMPLE3)::iterator) {
            Path t = folder.resolve(SAMPLE3.relativize(f).toString());
            if (Files.isDirectory(f)) Files.createDirectories(t); else Files.copy(f, t);
        }
        Files.writeString(folder.resolve(Policy.DEFAULT_NAME), "{\"gates\": {\"maxOverallScore\": 10}}");
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        Path json = tmp.resolve("r.json");
        int code = new CliRunner(new PrintStream(out, true), new PrintStream(new ByteArrayOutputStream(), true))
                .run(new String[]{"--cli", folder.toString(), "--quiet", "--trials", "0", "--no-m2", "--json", json.toString()});
        assertEquals(CliRunner.FINDINGS, code, out.toString());
        assertTrue(out.toString().contains("[FAIL] Overall score at most 10"), out.toString());
        assertTrue(Files.readString(json).contains("\"policyGates\""));

        Files.writeString(folder.resolve(Policy.DEFAULT_NAME), "{\"gates\": {\"maxOverallScore\": 100}}");
        assertEquals(CliRunner.OK, new CliRunner(new PrintStream(new ByteArrayOutputStream()),
                new PrintStream(new ByteArrayOutputStream())).run(
                new String[]{"--cli", folder.toString(), "--quiet", "--trials", "0", "--no-m2"}));
    }
}

package com.cpdra;

import com.cpdra.analysis.ProjectScore;
import com.cpdra.analysis.RiskAnalyzer;
import com.cpdra.analysis.RiskLevel;
import com.cpdra.analysis.RiskReport;
import com.cpdra.config.AnalysisConfig;
import com.cpdra.risk.RiskFinding;
import com.cpdra.risk.Severity;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.List;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Golden tests for the four sample inputs (TC-18 to TC-21 in version 1).
 * The numbers differ from version 1 because of the bug fixes and the new scoring model; see CHANGES.md.
 * Offline, no ~/.m2, no Monte Carlo, so the numbers are the same on every machine.
 */
class SampleInputsTest {

    static RiskReport analyse(String sample) {
        AnalysisConfig config = AnalysisConfig.builder().monteCarloTrials(0).build();
        RiskReport r = RiskAnalyzer.withDefaultRules(config).analyzeFolder(Path.of("samples", sample));
        assertNotNull(r, sample);
        return r;
    }

    static ProjectScore score(RiskReport r, String artifactId) {
        return r.getScores().stream().filter(s -> s.getProject().getArtifactId().equals(artifactId)).findFirst().orElseThrow();
    }

    static List<String> ids(RiskReport r, String ruleId) {
        return r.getFindings().stream().filter(f -> f.getRuleId().equals(ruleId)).map(RiskFinding::getProjectKey)
                .collect(Collectors.toList());
    }

    @Test
    void sample1_healthyShopIsClean() {
        RiskReport r = analyse("sample1-healthy-shop");
        assertEquals(3, r.getScores().size());
        assertEquals(0, r.getOverallScore());
        assertTrue(r.getFindings().isEmpty(), r.getFindings().toString());
        assertTrue(r.getWarnings().isEmpty());
    }

    @Test
    void sample2_circularBanking() {
        RiskReport r = analyse("sample2-circular-banking");
        assertEquals(5, r.getScores().size());
        // one finding per loop group (version 1: 3 CRITICAL + 2 HIGH duplicates)
        assertEquals(1, r.countBySeverity().get(Severity.CRITICAL));
        assertEquals(1, r.countBySeverity().get(Severity.HIGH));
        assertEquals(2, r.getGraph().getCyclicGroups().size());
        assertEquals(3, ids(r, "single-point-of-failure").size());
        assertEquals(1, ids(r, "snapshot-dependency").size());
        assertEquals(56, r.getOverallScore());
        assertEquals(57, score(r, "accounts").getScore());
        assertEquals(RiskLevel.HIGH, score(r, "accounts").getLevel());
        assertEquals(45, score(r, "loans").getScore());
        assertEquals(42, score(r, "credit-score").getScore());
    }

    @Test
    void sample3_vulnerableHospital() {
        RiskReport r = analyse("sample3-vulnerable-hospital");
        assertEquals(4, r.getScores().size());
        assertEquals(7, r.countBySeverity().get(Severity.CRITICAL));
        // Log4Shell family is found on patient-service only (lab uses a fixed log4j)
        List<String> log4shell = r.getFindings().stream().filter(f -> "CVE-2021-44228".equals(f.getCveId()))
                .map(RiskFinding::getProjectKey).collect(Collectors.toList());
        assertEquals(List.of("org.medicare:patient-service"), log4shell);
        // reports-service depends on patient-service, so it inherits risk (version 1 ignored this)
        assertTrue(score(r, "reports-service").getInheritedRisk() >= 49);
        assertEquals(89, r.getOverallScore());
        assertEquals(100, score(r, "patient-service").getScore());
        assertEquals(RiskLevel.MEDIUM, score(r, "lab-service").getLevel());
        // junit 4.12 is test scope: reported but down-weighted
        RiskFinding junit = r.getFindings().stream().filter(f -> "CVE-2020-15250".equals(f.getCveId())).findFirst().orElseThrow();
        assertEquals(0.25, junit.getWeightFactor(), 1e-9);
    }

    @Test
    void sample4_collegeErp() {
        RiskReport r = analyse("sample4-college-erp");
        assertEquals(8, r.getScores().size());
        RiskFinding spof = r.getFindings().stream().filter(f -> f.getRuleId().equals("single-point-of-failure")).findFirst().orElseThrow();
        assertEquals("in.ac.campus.erp:erp-core", spof.getProjectKey());
        assertEquals(Severity.HIGH, spof.getSeverity());
        assertEquals(6, score(r, "erp-core").getAffectedProjects());
        assertTrue(r.getWarnings().stream().anyMatch(w -> w.contains("legacy-fees")), "broken pom skipped with a warning");
        assertEquals(39, r.getOverallScore());
        assertEquals(48, score(r, "faculty-portal").getScore());
        // projects that only depend on ERP Core now inherit some of its risk
        assertTrue(score(r, "student-portal").getInheritedRisk() > 0);
    }
}

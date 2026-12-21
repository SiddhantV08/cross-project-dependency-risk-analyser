package com.cpdra;

import com.cpdra.analysis.RiskAnalyzer;
import com.cpdra.analysis.RiskReport;
import com.cpdra.config.AnalysisConfig;
import com.cpdra.risk.RiskFinding;
import com.cpdra.risk.Severity;
import com.cpdra.risk.rules.MissingVersionRule;
import com.cpdra.risk.rules.SnapshotDependencyRule;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;

import static com.cpdra.TestFiles.dep;
import static com.cpdra.TestFiles.deps;
import static com.cpdra.TestFiles.pom;
import static com.cpdra.TestFiles.write;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Regression tests for problems found by running the analyser on real open-source repositories
 * (spring-petclinic-microservices and Apache Maven) instead of the hand-made samples.
 */
class RealWorldLayoutTest {

    private static RiskReport analyse(Path folder, boolean scanSrc) {
        return RiskAnalyzer.withDefaultRules(AnalysisConfig.builder().monteCarloTrials(0)
                .scanSourceFolders(scanSrc).build()).analyzeFolder(folder);
    }

    private static List<RiskFinding> byRule(RiskReport r, String ruleId) {
        return r.getFindings().stream().filter(f -> f.getRuleId().equals(ruleId)).toList();
    }

    /** A multi-module build: root aggregator + two modules at the same SNAPSHOT version. */
    private static void reactor(Path root) throws Exception {
        write(root, "pom.xml", pom("<groupId>g</groupId><artifactId>root</artifactId><version>1.0-SNAPSHOT</version>"
                + "<packaging>pom</packaging><modules><module>core</module><module>app</module></modules>"));
        String parent = "<parent><groupId>g</groupId><artifactId>root</artifactId><version>1.0-SNAPSHOT</version></parent>";
        write(root, "core/pom.xml", pom(parent + "<artifactId>core</artifactId>"));
        write(root, "app/pom.xml", pom(parent + "<artifactId>app</artifactId>"
                + deps(dep("g", "core", "${project.version}"), dep("org.other", "lib", "2.0-SNAPSHOT"))));
    }

    @Test
    void siblingModulesAtTheSameSnapshotAreNotFlagged(@TempDir Path root) throws Exception {
        reactor(root);
        List<RiskFinding> snaps = byRule(analyse(root, false), SnapshotDependencyRule.ID);
        assertEquals(1, snaps.size(), snaps.toString());
        assertEquals("org.other:lib", snaps.get(0).getLibraryKey(), "an outside SNAPSHOT is still a risk");
    }

    @Test
    void separateProjectOnASnapshotIsStillFlagged() throws Exception {
        // sample2: loans 1.0.0 depends on credit-score 0.9.0-SNAPSHOT (not the same build)
        RiskReport r = analyse(Path.of("samples", "sample2-circular-banking"), false);
        assertEquals(1, byRule(r, SnapshotDependencyRule.ID).size());
    }

    @Test
    void pomsInsideSrcAreTestFixturesAndSkippedByDefault(@TempDir Path root) throws Exception {
        reactor(root);
        write(root, "core/src/test/resources/fixture/pom.xml",
                pom("<groupId>fixture</groupId><artifactId>broken-on-purpose</artifactId><version>1</version>"));
        assertEquals(3, analyse(root, false).getWorkspace().getProjects().size());
        assertEquals(4, analyse(root, true).getWorkspace().getProjects().size(), "--scan-src includes them");
    }

    @Test
    void unreadableParentGivesOneLowFindingPerProject(@TempDir Path root) throws Exception {
        String parent = "<parent><groupId>org.springframework.boot</groupId><artifactId>spring-boot-starter-parent</artifactId>"
                + "<version>3.3.0</version></parent>";
        write(root, "svc/pom.xml", pom(parent + "<groupId>g</groupId><artifactId>svc</artifactId><version>1</version>"
                + deps(dep("org.springframework.boot", "spring-boot-starter-web", null),
                       dep("org.springframework.boot", "spring-boot-starter-test", null),
                       dep("com.h2database", "h2", null))));
        List<RiskFinding> f = byRule(analyse(root, false), MissingVersionRule.ID);
        assertEquals(1, f.size(), f.toString());
        assertEquals(Severity.LOW, f.get(0).getSeverity());
        assertTrue(f.get(0).getProblem().startsWith("3 dependency version(s) could not be checked"), f.get(0).getProblem());
    }

    @Test
    void nameWithPropertyIsResolved(@TempDir Path root) throws Exception {
        write(root, "pom.xml", pom("<groupId>g</groupId><artifactId>shop-api</artifactId><version>1</version>"
                + "<name>${project.artifactId}</name>"));
        assertEquals("shop-api", analyse(root, false).getWorkspace().getProjects().get(0).getName());
    }
}

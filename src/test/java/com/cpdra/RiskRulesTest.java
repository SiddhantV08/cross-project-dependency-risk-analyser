package com.cpdra;

import com.cpdra.config.AnalysisConfig;
import com.cpdra.config.TestScopePolicy;
import com.cpdra.graph.DependencyGraph;
import com.cpdra.model.Dependency;
import com.cpdra.model.Library;
import com.cpdra.model.Project;
import com.cpdra.model.Scope;
import com.cpdra.model.Version;
import com.cpdra.model.VersionSource;
import com.cpdra.risk.AnalysisContext;
import com.cpdra.risk.RiskFinding;
import com.cpdra.risk.Severity;
import com.cpdra.risk.rules.CircularDependencyRule;
import com.cpdra.risk.rules.MissingVersionRule;
import com.cpdra.risk.rules.SinglePointOfFailureRule;
import com.cpdra.risk.rules.VersionConflictRule;
import com.cpdra.risk.rules.VulnerableLibraryRule;
import com.cpdra.vuln.AffectedRange;
import com.cpdra.vuln.VulnerabilityDatabase;
import com.cpdra.vuln.VulnerabilityEntry;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** TC-11 to TC-17 (version 1, adapted) plus tests for the new rule behaviour. */
class RiskRulesTest {

    static Project project(String name, String... deps) {
        Project.Builder p = new Project.Builder("t", name).version(new Version("1.0.0")).name(name);
        for (String d : deps) {
            String[] parts = d.split(":"); // "artifactId" or "groupId:artifactId:version[:scope]"
            if (parts.length == 1) {
                p.addDependency(new Dependency(new Library("t", parts[0]), new Version("1.0.0"), null, "1.0.0"));
            } else {
                Version v = parts[2].equals("-") ? null : new Version(parts[2]);
                p.addDependency(new Dependency(new Library(parts[0], parts[1]), v, parts.length > 3 ? parts[3] : null, null));
            }
        }
        return p.build();
    }

    static DependencyGraph graph(Project... projects) {
        return new DependencyGraph(Arrays.asList(projects));
    }

    // ----- version-1 tests (adapted where the fix changed the expected result)

    @Test
    void findsThreeProjectCycle() {
        DependencyGraph g = graph(project("a", "b"), project("b", "c"), project("c", "a"));
        assertEquals(1, g.findCycles().size());
        List<RiskFinding> f = new CircularDependencyRule().check(g);
        // version 1 produced 3 identical findings (one per member); now ONE finding names all members
        assertEquals(1, f.size());
        assertEquals(Severity.CRITICAL, f.get(0).getSeverity());
        assertEquals(List.of("t:a", "t:b", "t:c"), f.get(0).getRelatedProjects());
    }

    @Test
    void noCycleInAStraightLine() {
        DependencyGraph g = graph(project("a", "b"), project("b", "c"), project("c"));
        assertTrue(new CircularDependencyRule().check(g).isEmpty());
    }

    @Test
    void findsVersionConflict() {
        DependencyGraph g = graph(project("a", "x:lib:1.0"), project("b", "x:lib:2.0"));
        List<RiskFinding> f = new VersionConflictRule().check(g);
        assertEquals(1, f.size());
        assertEquals("t:a", f.get(0).getProjectKey()); // only the project on the OLD version is flagged
        assertEquals("2.0", f.get(0).getFixVersion());
    }

    @Test
    void sameVersionIsNotAConflict() {
        DependencyGraph g = graph(project("a", "x:lib:1.0"), project("b", "x:lib:1.0.0"));
        assertTrue(new VersionConflictRule().check(g).isEmpty());
    }

    @Test
    void findsVulnerableVersionOnlyBelowFix() {
        VulnerabilityDatabase db = new VulnerabilityDatabase();
        db.add(new VulnerabilityEntry("x:lib", "2.0", "CVE-TEST-1", Severity.HIGH, "test"));
        VulnerableLibraryRule rule = new VulnerableLibraryRule(db);
        assertEquals(1, rule.check(graph(project("a", "x:lib:1.9"))).size());
        assertEquals(0, rule.check(graph(project("a", "x:lib:2.0"))).size());
    }

    @Test
    void findsSinglePointOfFailure() {
        DependencyGraph g = graph(project("core"), project("a", "core"), project("b", "core"), project("c", "core"));
        List<RiskFinding> f = new SinglePointOfFailureRule().check(g);
        assertEquals(1, f.size());
        assertEquals("t:core", f.get(0).getProjectKey());
    }

    @Test
    void findsMissingVersion() {
        DependencyGraph g = graph(project("a", "x:lib:-"));
        assertEquals(1, new MissingVersionRule().check(g).size());
    }

    // ----- bug #3: the version-1 DFS missed cycles

    @Test
    void findsEveryElementaryCycle() {
        // A->B, A->C, B->C, C->A: two loops (A,B,C) and (A,C). Version 1 only reported the first.
        DependencyGraph g = graph(project("a", "b", "c"), project("b", "c"), project("c", "a"));
        List<List<String>> cycles = g.findCycles();
        assertEquals(2, cycles.size(), cycles.toString());
        assertTrue(cycles.contains(List.of("t:a", "t:b", "t:c")));
        assertTrue(cycles.contains(List.of("t:a", "t:c")));
        RiskFinding f = new CircularDependencyRule().check(g).get(0);
        assertTrue(f.getProblem().contains("2 loops"), f.getProblem());
        assertTrue(f.getFix().contains("c -> a"), "cutting C->A breaks both loops: " + f.getFix());
    }

    @Test
    void twoProjectLoopIsHighAndSeparateGroupsGetSeparateFindings() {
        DependencyGraph g = graph(project("a", "b"), project("b", "a"), project("x", "y"), project("y", "z"), project("z", "x"));
        List<RiskFinding> f = new CircularDependencyRule().check(g);
        assertEquals(2, f.size());
        assertTrue(f.stream().anyMatch(r -> r.getSeverity() == Severity.HIGH && r.getRelatedProjects().size() == 2));
        assertTrue(f.stream().anyMatch(r -> r.getSeverity() == Severity.CRITICAL && r.getRelatedProjects().size() == 3));
    }

    @Test
    void testScopedInternalDependencyIsNotACycle() {
        DependencyGraph g = graph(project("a", "t:b:1.0.0"), project("b", "t:a:1.0.0:test"));
        assertTrue(g.findCycles().isEmpty(), "a test-only dependency doesn't ship, so it can't form a production loop");
        DependencyGraph all = new DependencyGraph(List.of(project("a", "t:b:1.0.0"), project("b", "t:a:1.0.0:test")), true, 200);
        assertEquals(1, all.findCycles().size());
    }

    // ----- new SPOF: shared external libraries

    @Test
    void heavilySharedExternalLibraryIsFlagged() {
        DependencyGraph g = graph(project("a", "org:lib:1.0"), project("b", "org:lib:1.0"), project("c", "org:lib:1.0"),
                project("d"));
        List<RiskFinding> f = new SinglePointOfFailureRule().check(g);
        assertEquals(1, f.size(), "3 of 4 projects = 75% >= 70%");
        assertNull(f.get(0).getProjectKey());
        assertEquals("org:lib", f.get(0).getLibraryKey());
        assertEquals(Severity.LOW, f.get(0).getSeverity());
    }

    // ----- missing version is only LOW and "unverifiable" when the parent pom is unknown

    @Test
    void missingVersionWithUnknownParentIsLow() {
        Project p = new Project.Builder("t", "a").parent("org.springframework.boot:spring-boot-starter-parent", "3.2.0", false)
                .addDependency(new Dependency(new Library("org.x", "lib"), null, null, Scope.COMPILE, false, Set.of(),
                        VersionSource.MISSING, null, null)).build();
        List<RiskFinding> all = new MissingVersionRule().check(graph(p));
        assertEquals(1, all.size(), "one summary finding per project, not one per dependency");
        RiskFinding f = all.get(0);
        assertEquals(Severity.LOW, f.getSeverity());
        assertTrue(f.getProblem().contains("unverifiable"));
        assertTrue(f.getProblem().contains("spring-boot-starter-parent:3.2.0"), f.getProblem());
    }

    @Test
    void versionRangeIsReportedAsUnpinned() {
        Project p = new Project.Builder("t", "a").addDependency(new Dependency(new Library("org.x", "lib"), null, "[1.0,2.0)",
                Scope.COMPILE, false, Set.of(), VersionSource.DECLARED, null,
                com.cpdra.model.VersionRange.parse("[1.0,2.0)"))).build();
        RiskFinding f = new MissingVersionRule().check(graph(p)).get(0);
        assertTrue(f.getProblem().contains("range"));
    }

    // ----- test-scope policy (version 1 flagged test deps at full weight by default)

    @Test
    void testScopePolicy() {
        VulnerabilityDatabase db = new VulnerabilityDatabase();
        db.add(new VulnerabilityEntry("x:lib", "2.0", "CVE-TEST-1", Severity.HIGH, "test"));
        DependencyGraph g = graph(project("a", "x:lib:1.0:test"));
        RiskFinding dflt = new VulnerableLibraryRule(db).check(AnalysisContext.of(g)).get(0);
        assertEquals(0.25, dflt.getWeightFactor(), 1e-9, "default: reported but down-weighted");
        assertEquals(Scope.TEST, dflt.getScope());
        AnalysisConfig exclude = AnalysisConfig.builder().testScopePolicy(TestScopePolicy.EXCLUDE).build();
        assertTrue(new VulnerableLibraryRule(db).check(AnalysisContext.of(g, exclude)).isEmpty());
        AnalysisConfig include = AnalysisConfig.builder().testScopePolicy(TestScopePolicy.INCLUDE).build();
        assertEquals(1.0, new VulnerableLibraryRule(db).check(AnalysisContext.of(g, include)).get(0).getWeightFactor());
    }

    @Test
    void knownExploitedBumpsSeverity() {
        VulnerabilityDatabase db = new VulnerabilityDatabase();
        db.add(new VulnerabilityEntry("x:lib", "CVE-KEV", List.of(), Severity.HIGH, 8.0, null,
                List.of(new AffectedRange(null, new Version("2.0"), null)), "exploited", List.of(), true, -1, "test"));
        RiskFinding f = new VulnerableLibraryRule(db).check(graph(project("a", "x:lib:1.0"))).get(0);
        assertEquals(Severity.CRITICAL, f.getSeverity());
        assertTrue(f.isKnownExploited());
    }

    @Test
    void fingerprintsAreStableAndIgnoreWording() {
        RiskFinding a = RiskFinding.builder("r", "R", Severity.LOW).project("p").library("l").version("1").problem("one").build();
        RiskFinding b = RiskFinding.builder("r", "R", Severity.LOW).project("p").library("l").version("1").problem("two").build();
        RiskFinding c = RiskFinding.builder("r", "R", Severity.LOW).project("p").library("l").version("2").problem("one").build();
        assertEquals(a.getFingerprint(), b.getFingerprint());
        assertFalse(a.getFingerprint().equals(c.getFingerprint()));
        assertEquals(16, a.getFingerprint().length());
    }
}

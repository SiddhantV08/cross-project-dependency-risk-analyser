package com.cpdra;

import com.cpdra.analysis.RiskAnalyzer;
import com.cpdra.analysis.RiskReport;
import com.cpdra.config.AnalysisConfig;
import com.cpdra.model.Scope;
import com.cpdra.parser.ProjectLoader;
import com.cpdra.resolve.DependencyResolution;
import com.cpdra.resolve.DependencyTreeParser;
import com.cpdra.resolve.LocalRepository;
import com.cpdra.resolve.ResolvedDependency;
import com.cpdra.resolve.TransitiveResolver;
import com.cpdra.risk.RiskFinding;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static com.cpdra.TestFiles.dep;
import static com.cpdra.TestFiles.deps;
import static com.cpdra.TestFiles.pom;
import static com.cpdra.TestFiles.write;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Transitive resolution against the bundled mock repository, and mvn dependency:tree import. */
class TransitiveResolutionTest {

    static final Path MOCK_REPO = Path.of("samples", "mock-repo");
    static final Path SAMPLE5 = Path.of("samples", "sample5-transitive-shop");

    private static Map<String, DependencyResolution> resolveSample5() throws Exception {
        var loaded = new ProjectLoader(12, new LocalRepository(MOCK_REPO)).load(SAMPLE5);
        java.util.Set<String> internal = loaded.getProjects().stream().map(p -> p.getKey()).collect(Collectors.toSet());
        TransitiveResolver r = new TransitiveResolver(new LocalRepository(MOCK_REPO), loaded.getRawModels(), internal::contains, 20);
        return loaded.getProjects().stream().collect(Collectors.toMap(p -> p.getArtifactId(), r::resolve));
    }

    @Test
    void transitiveLibrariesAreFoundWithTheirPath() throws Exception {
        DependencyResolution store = resolveSample5().get("storefront");
        ResolvedDependency log4j = store.find("org.apache.logging.log4j:log4j-core");
        assertNotNull(log4j, "log4j-core comes in through acme-http-client");
        assertEquals("2.14.1", log4j.version().getText(), "version from the library's own parent property");
        assertEquals(2, log4j.depth());
        assertEquals(List.of("com.example.shop:storefront:1.0.0", "org.acme.http:acme-http-client:1.4.0",
                "org.apache.logging.log4j:log4j-core:2.14.1"), log4j.path());
        assertEquals(3, store.find("org.apache.commons:commons-text").depth());
        assertEquals("2.12.3", store.find("com.fasterxml.jackson.core:jackson-databind").version().getText());
        assertEquals(4, store.find("org.apache.commons:commons-lang3").depth());
    }

    @Test
    void optionalTestProvidedAndExcludedAreNotInherited() throws Exception {
        DependencyResolution store = resolveSample5().get("storefront");
        assertNull(store.find("com.h2database:h2"), "optional dependency of a library");
        assertNull(store.find("junit:junit"), "test dependency of a library");
        assertNull(store.find("org.acme:acme-devtools"), "provided dependency of a library");
        assertNull(store.find("commons-collections:commons-collections"), "excluded by storefront");
        assertNotNull(store.find("commons-io:commons-io"), "the rest of legacy-utils still comes in");
        assertEquals("1.33", store.find("org.yaml:snakeyaml").version().getText(), "version from the imported BOM");
        assertTrue(store.getUnresolved().isEmpty(), store.getUnresolved().toString());
    }

    @Test
    void nearestWinsAndManagedVersionsOverrideTransitiveOnes() throws Exception {
        DependencyResolution checkout = resolveSample5().get("checkout");
        assertEquals("2.17.2", checkout.find("org.apache.logging.log4j:log4j-core").version().getText(), "direct 2.17.2 beats the client's 2.14.1");
        assertEquals(1, checkout.find("org.apache.logging.log4j:log4j-core").depth());
        assertEquals("2.17.2", checkout.find("org.apache.logging.log4j:log4j-api").version().getText());
        assertEquals("2.15.2", checkout.find("com.fasterxml.jackson.core:jackson-databind").version().getText(),
                "dependencyManagement of the project overrides the transitive version");
        assertNull(checkout.find("com.example.shop:storefront"), "internal projects are not expanded");
    }

    @Test
    void scopePropagation(@TempDir Path tmp, @TempDir Path repo) throws Exception {
        write(repo, "x/lib/1/lib-1.pom", pom("<groupId>x</groupId><artifactId>lib</artifactId><version>1</version>"
                + deps(dep("x", "inner", "1"))));
        write(repo, "x/inner/1/inner-1.pom", pom("<groupId>x</groupId><artifactId>inner</artifactId><version>1</version>"));
        write(tmp, "a/pom.xml", pom("<groupId>g</groupId><artifactId>a</artifactId><version>1</version><dependencies>"
                + "<dependency><groupId>x</groupId><artifactId>lib</artifactId><version>1</version><scope>test</scope></dependency>"
                + "</dependencies>"));
        var loaded = new ProjectLoader().load(tmp);
        DependencyResolution r = new TransitiveResolver(new LocalRepository(repo), loaded.getRawModels(), k -> false, 20)
                .resolve(loaded.getProjects().get(0));
        assertEquals(Scope.TEST, r.find("x:inner").scope(), "the transitive dependency of a test dependency is test-only");
    }

    @Test
    void productionPathWinsOverTestPath(@TempDir Path tmp, @TempDir Path repo) throws Exception {
        write(repo, "x/lib/1/lib-1.pom", pom("<groupId>x</groupId><artifactId>lib</artifactId><version>1</version>"
                + deps(dep("x", "shared", "1"))));
        write(repo, "x/shared/1/shared-1.pom", pom("<groupId>x</groupId><artifactId>shared</artifactId><version>1</version>"));
        write(tmp, "a/pom.xml", pom("<groupId>g</groupId><artifactId>a</artifactId><version>1</version><dependencies>"
                + "<dependency><groupId>x</groupId><artifactId>shared</artifactId><version>1</version><scope>test</scope></dependency>"
                + dep("x", "lib", "1") + "</dependencies>"));
        var loaded = new ProjectLoader().load(tmp);
        DependencyResolution r = new TransitiveResolver(new LocalRepository(repo), loaded.getRawModels(), k -> false, 20)
                .resolve(loaded.getProjects().get(0));
        assertEquals(Scope.COMPILE, r.find("x:shared").scope(), "it also ships through lib, so it is production");
    }

    @Test
    void sample5EndToEnd() {
        AnalysisConfig config = AnalysisConfig.builder().addRepository(MOCK_REPO).monteCarloTrials(0).build();
        RiskReport r = RiskAnalyzer.withDefaultRules(config).analyzeFolder(SAMPLE5);
        assertNotNull(r);
        List<RiskFinding> checkout = r.getFindings().stream()
                .filter(f -> "com.example.shop:checkout".equals(f.getProjectKey())).toList();
        assertEquals(1, checkout.size(), checkout.toString());
        RiskFinding text4shell = checkout.get(0);
        assertEquals("CVE-2022-42889", text4shell.getCveId());
        assertEquals(4, text4shell.getEvidencePath().size());
        assertTrue(text4shell.getFix().contains("acme-commons") || text4shell.getFix().contains("acme-http-client"),
                "the fix names the library that pulls it in: " + text4shell.getFix());
        assertTrue(r.getFindings().stream().anyMatch(f -> "CVE-2021-44228".equals(f.getCveId())
                && "com.example.shop:storefront".equals(f.getProjectKey())));
        assertTrue(r.getScoreFor("com.example.shop:checkout").getInheritedRisk() > 0, "checkout uses storefront");
        assertEquals(85, r.getOverallScore());
        assertTrue(r.getWarnings().isEmpty(), r.getWarnings().toString());

        // without the repository the transitive problems are invisible (version-1 behaviour)
        RiskReport direct = RiskAnalyzer.withDefaultRules(AnalysisConfig.builder().monteCarloTrials(0).build()).analyzeFolder(SAMPLE5);
        assertTrue(direct.getFindings().stream().noneMatch(f -> "CVE-2021-44228".equals(f.getCveId())));
    }

    // ----- mvn dependency:tree

    static final List<String> TREE = List.of(
            "[INFO] Scanning for projects...",
            "[INFO] ------------------< com.example.shop:storefront >-------------------",
            "[INFO] --- dependency:3.6.1:tree (default-cli) @ storefront ---",
            "[INFO] com.example.shop:storefront:jar:1.0.0",
            "[INFO] +- org.acme.http:acme-http-client:jar:1.4.0:compile",
            "[INFO] |  +- org.apache.logging.log4j:log4j-core:jar:2.14.1:compile",
            "[INFO] |  |  \\- org.apache.logging.log4j:log4j-api:jar:2.14.1:compile",
            "[INFO] |  \\- (org.yaml:snakeyaml:jar:1.33:compile - omitted for duplicate)",
            "[INFO] +- com.example.shop:shared:jar:1.0.0:compile",
            "[INFO] |  \\- org.hidden:only-in-shared:jar:9:compile",
            "[INFO] +- io.netty:netty-transport-native-epoll:jar:linux-x86_64:4.1.100.Final:runtime",
            "[INFO] \\- junit:junit:jar:4.12:test",
            "[INFO] ",
            "[INFO] com.example.shop:checkout:jar:1.0.0",
            "[INFO] \\- org.apache.commons:commons-text:jar:1.9:compile",
            "[INFO] BUILD SUCCESS");

    @Test
    void readsMavenDependencyTree() {
        Map<String, DependencyResolution> trees = DependencyTreeParser.parse(TREE, k -> k.startsWith("com.example.shop:"));
        assertEquals(2, trees.size());
        DependencyResolution store = trees.get("com.example.shop:storefront");
        assertEquals(DependencyResolution.Source.DEPENDENCY_TREE, store.getSource());
        ResolvedDependency api = store.find("org.apache.logging.log4j:log4j-api");
        assertEquals(3, api.depth());
        assertEquals(List.of("com.example.shop:storefront:1.0.0", "org.acme.http:acme-http-client:1.4.0",
                "org.apache.logging.log4j:log4j-core:2.14.1", "org.apache.logging.log4j:log4j-api:2.14.1"), api.path());
        assertNull(store.find("org.yaml:snakeyaml"), "omitted entries are skipped");
        assertNull(store.find("org.hidden:only-in-shared"), "the sub-tree of an internal project is skipped");
        assertEquals("4.1.100.Final", store.find("io.netty:netty-transport-native-epoll").version().getText(), "classifier handled");
        assertEquals(Scope.RUNTIME, store.find("io.netty:netty-transport-native-epoll").scope());
        assertEquals(Scope.TEST, store.find("junit:junit").scope());
        assertEquals(1, trees.get("com.example.shop:checkout").getDependencies().size());
    }

    @Test
    void treeFileIsUsedByTheAnalysis(@TempDir Path tmp) throws Exception {
        Path tree = tmp.resolve("tree.txt");
        java.nio.file.Files.write(tree, TREE);
        AnalysisConfig config = AnalysisConfig.builder().dependencyTreeFile(tree).monteCarloTrials(0).build();
        RiskReport r = RiskAnalyzer.withDefaultRules(config).analyzeFolder(SAMPLE5);
        assertTrue(r.getFindings().stream().anyMatch(f -> "CVE-2022-42889".equals(f.getCveId())
                && "com.example.shop:checkout".equals(f.getProjectKey())));
        assertTrue(r.getWarnings().stream().anyMatch(w -> w.contains("no tree for 1 project")), r.getWarnings().toString());
    }
}

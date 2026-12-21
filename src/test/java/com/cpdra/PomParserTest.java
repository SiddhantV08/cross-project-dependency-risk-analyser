package com.cpdra;

import com.cpdra.model.Dependency;
import com.cpdra.model.Project;
import com.cpdra.model.Scope;
import com.cpdra.model.VersionSource;
import com.cpdra.parser.InvalidPomException;
import com.cpdra.parser.LoadResult;
import com.cpdra.parser.PomParser;
import com.cpdra.parser.ProjectLoader;
import com.cpdra.resolve.LocalRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static com.cpdra.TestFiles.dep;
import static com.cpdra.TestFiles.deps;
import static com.cpdra.TestFiles.pom;
import static com.cpdra.TestFiles.write;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** TC-06 to TC-10 (version 1) plus parent-chain resolution (bug #2). */
class PomParserTest {

    private final PomParser parser = new PomParser();

    @TempDir
    Path tmp;

    private Path writePom(String xml) throws Exception {
        Path dir = Files.createTempDirectory(tmp, "pomtest");
        Path file = dir.resolve("pom.xml");
        Files.writeString(file, xml);
        return file;
    }

    // ----- version-1 tests

    @Test
    void readsBasicProjectAndDependencies() throws Exception {
        Path file = writePom("<project><groupId>com.a</groupId><artifactId>app</artifactId><version>1.0</version>"
                + "<dependencies><dependency><groupId>org.x</groupId><artifactId>lib</artifactId>"
                + "<version>2.0</version><scope>test</scope></dependency></dependencies></project>");
        Project p = parser.parse(file);
        assertEquals("com.a:app", p.getKey());
        assertEquals("1.0", p.getVersion().getText());
        assertEquals(1, p.getDependencies().size());
        Dependency d = p.getDependencies().get(0);
        assertEquals("org.x:lib", d.getKey());
        assertTrue(d.isTestOnly());
    }

    @Test
    void replacesProperties() throws Exception {
        Path file = writePom("<project><groupId>g</groupId><artifactId>a</artifactId><version>3.1</version>"
                + "<properties><lib.version>4.5.6</lib.version></properties>"
                + "<dependencies>"
                + "<dependency><groupId>x</groupId><artifactId>y</artifactId><version>${lib.version}</version></dependency>"
                + "<dependency><groupId>g</groupId><artifactId>b</artifactId><version>${project.version}</version></dependency>"
                + "</dependencies></project>");
        Project p = parser.parse(file);
        assertEquals("4.5.6", p.getDependencies().get(0).getVersion().getText());
        assertEquals(VersionSource.PROPERTY, p.getDependencies().get(0).getVersionSource());
        assertEquals("3.1", p.getDependencies().get(1).getVersion().getText());
    }

    @Test
    void unknownPropertyGivesNoVersion() throws Exception {
        Path file = writePom("<project><groupId>g</groupId><artifactId>a</artifactId><version>1</version>"
                + "<dependencies><dependency><groupId>x</groupId><artifactId>y</artifactId>"
                + "<version>${nope}</version></dependency></dependencies></project>");
        Dependency d = parser.parse(file).getDependencies().get(0);
        assertFalse(d.hasVersion());
        assertEquals("${nope}", d.getRawVersion());
    }

    @Test
    void inheritsGroupAndVersionFromParent() throws Exception {
        Path file = writePom("<project><parent><groupId>edu.erp</groupId><artifactId>erp-parent</artifactId>"
                + "<version>2.1.0</version></parent><artifactId>core</artifactId></project>");
        Project p = parser.parse(file);
        assertEquals("edu.erp:core", p.getKey());
        assertEquals("2.1.0", p.getVersion().getText());
        assertEquals("edu.erp:erp-parent", p.getParentKey());
        assertNull(p.getManagedVersion("x:y"));
        assertFalse(p.isParentFound(), "parent was not available to the stand-alone parser");
    }

    @Test
    void brokenXmlThrowsInvalidPomException() throws Exception {
        Path file = writePom("<project><groupId>g</groupId><artifactId>cut-off");
        assertThrows(InvalidPomException.class, () -> parser.parse(file));
    }

    // ----- bug #2: properties defined only in a parent

    private static final String PARENT = pom("<groupId>org.acme</groupId><artifactId>parent</artifactId><version>3.0</version>"
            + "<packaging>pom</packaging><properties><lib.v>2.17.1</lib.v><guava.v>32.1.2-jre</guava.v></properties>"
            + "<dependencyManagement>" + deps(dep("com.google.guava", "guava", "${guava.v}")) + "</dependencyManagement>");

    private static String child(String name, String inner) {
        return pom("<parent><groupId>org.acme</groupId><artifactId>parent</artifactId><version>3.0</version></parent>"
                + "<artifactId>" + name + "</artifactId>" + inner);
    }

    @Test
    void propertyFromParentResolvesInChild() throws Exception {
        write(tmp, "parent/pom.xml", PARENT);
        write(tmp, "parent/app/pom.xml", child("app", deps(dep("org.apache.logging.log4j", "log4j-core", "${lib.v}"))));
        LoadResult r = new ProjectLoader().load(tmp);
        Project app = r.getProjects().stream().filter(p -> p.getArtifactId().equals("app")).findFirst().orElseThrow();
        Dependency log4j = app.getDependencies().get(0);
        assertTrue(log4j.hasVersion(), "version-1 reported a false 'Missing version' here");
        assertEquals("2.17.1", log4j.getVersion().getText());
        assertTrue(log4j.getVersionOrigin().contains("parent"), log4j.getVersionOrigin());
    }

    @Test
    void managedVersionWithPropertyInParentIsUsed() throws Exception {
        write(tmp, "parent/pom.xml", PARENT);
        write(tmp, "core/pom.xml", child("core", "<build/>" + deps(dep("com.google.guava", "guava", null))));
        Project core = new ProjectLoader().load(tmp).getProjects().stream()
                .filter(p -> p.getArtifactId().equals("core")).findFirst().orElseThrow();
        Dependency guava = core.getDependencies().get(0);
        assertEquals("32.1.2-jre", guava.getVersion().getText());
        assertEquals(VersionSource.PARENT_MANAGED, guava.getVersionSource());
        assertTrue(core.isParentFound());
    }

    @Test
    void childOverridesParentPropertyAndGrandparentsWork() throws Exception {
        write(tmp, "grand/pom.xml", pom("<groupId>org.acme</groupId><artifactId>grand</artifactId><version>1</version>"
                + "<properties><x.v>1.0</x.v><y.v>9.9</y.v></properties>"));
        write(tmp, "mid/pom.xml", pom("<parent><groupId>org.acme</groupId><artifactId>grand</artifactId><version>1</version>"
                + "<relativePath>../grand/pom.xml</relativePath></parent><artifactId>mid</artifactId>"
                + "<properties><x.v>2.0</x.v></properties>"));
        write(tmp, "leaf/pom.xml", pom("<parent><groupId>org.acme</groupId><artifactId>mid</artifactId><version>1</version>"
                + "<relativePath>../mid/pom.xml</relativePath></parent><artifactId>leaf</artifactId>"
                + deps(dep("a", "x", "${x.v}"), dep("a", "y", "${y.v}"), dep("a", "z", "${project.parent.version}"))));
        Project leaf = new ProjectLoader().load(tmp).getProjects().stream()
                .filter(p -> p.getArtifactId().equals("leaf")).findFirst().orElseThrow();
        assertEquals("2.0", leaf.getDependency("a:x").getVersion().getText(), "nearest parent wins");
        assertEquals("9.9", leaf.getDependency("a:y").getVersion().getText(), "grandparent property");
        assertEquals("1", leaf.getDependency("a:z").getVersion().getText());
    }

    @Test
    void dependenciesDeclaredInParentAreInherited() throws Exception {
        write(tmp, "parent/pom.xml", pom("<groupId>g</groupId><artifactId>parent</artifactId><version>1</version>"
                + deps(dep("org.slf4j", "slf4j-api", "2.0.9"))));
        write(tmp, "parent/kid/pom.xml", pom("<parent><groupId>g</groupId><artifactId>parent</artifactId><version>1</version></parent>"
                + "<artifactId>kid</artifactId>"));
        Project kid = new ProjectLoader().load(tmp).getProjects().stream()
                .filter(p -> p.getArtifactId().equals("kid")).findFirst().orElseThrow();
        assertNotNull(kid.getDependency("org.slf4j:slf4j-api"));
    }

    @Test
    void parentFromLocalRepositoryAndBomImport(@TempDir Path repo) throws Exception {
        // an external parent (like spring-boot-starter-parent) and a BOM, both only in the repository
        write(repo, "org/ext/ext-parent/5/ext-parent-5.pom", pom("<groupId>org.ext</groupId><artifactId>ext-parent</artifactId>"
                + "<version>5</version><properties><jackson.v>2.15.3</jackson.v></properties>"));
        write(repo, "org/ext/ext-bom/1.0/ext-bom-1.0.pom", pom("<groupId>org.ext</groupId><artifactId>ext-bom</artifactId>"
                + "<version>1.0</version><packaging>pom</packaging><dependencyManagement>"
                + deps(dep("org.yaml", "snakeyaml", "2.2")) + "</dependencyManagement>"));
        write(tmp, "svc/pom.xml", pom("<parent><groupId>org.ext</groupId><artifactId>ext-parent</artifactId><version>5</version>"
                + "</parent><groupId>me</groupId><artifactId>svc</artifactId><dependencyManagement><dependencies>"
                + "<dependency><groupId>org.ext</groupId><artifactId>ext-bom</artifactId><version>1.0</version>"
                + "<type>pom</type><scope>import</scope></dependency></dependencies></dependencyManagement>"
                + deps(dep("com.fasterxml.jackson.core", "jackson-databind", "${jackson.v}"), dep("org.yaml", "snakeyaml", null))));
        Project svc = new ProjectLoader(12, new LocalRepository(repo)).load(tmp).getProjects().get(0);
        assertTrue(svc.isParentFound());
        assertEquals("2.15.3", svc.getDependency("com.fasterxml.jackson.core:jackson-databind").getVersion().getText());
        assertEquals("2.2", svc.getDependency("org.yaml:snakeyaml").getVersion().getText());
        assertEquals(VersionSource.BOM, svc.getDependency("org.yaml:snakeyaml").getVersionSource());
    }

    @Test
    void scopeOptionalAndExclusionsAreRead() throws Exception {
        Path file = writePom(pom("<groupId>g</groupId><artifactId>a</artifactId><version>1</version><dependencies>"
                + "<dependency><groupId>x</groupId><artifactId>y</artifactId><version>1</version><scope>provided</scope>"
                + "<optional>true</optional><exclusions><exclusion><groupId>bad</groupId><artifactId>*</artifactId>"
                + "</exclusion></exclusions></dependency></dependencies>"));
        Dependency d = parser.parse(file).getDependencies().get(0);
        assertEquals(Scope.PROVIDED, d.getScopeType());
        assertTrue(d.isOptional());
        assertTrue(d.excludes("bad:anything"));
        assertFalse(d.excludes("good:anything"));
    }

    @Test
    void xxeIsRefused() throws Exception {
        Path file = writePom("<?xml version=\"1.0\"?><!DOCTYPE p [<!ENTITY x SYSTEM \"file:///etc/passwd\">]>"
                + "<project><groupId>g</groupId><artifactId>&x;</artifactId></project>");
        assertThrows(InvalidPomException.class, () -> parser.parse(file));
    }
}

package com.cpdra.parser;

import com.cpdra.model.Dependency;
import com.cpdra.model.Library;
import com.cpdra.model.Project;
import com.cpdra.model.Scope;
import com.cpdra.model.Version;
import com.cpdra.model.VersionSource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Basic Gradle support (build.gradle and build.gradle.kts), done with regular expressions.
 * A Gradle build is a program, so this only understands the common, literal forms:
 * <pre>
 *   group = 'com.acme'            version = "1.2.0"
 *   implementation 'g:a:1.0'      testImplementation("g:a:1.0")      implementation project(':core')
 * </pre>
 * The artifactId is the folder name (Gradle's default project name).
 */
public class GradleParser implements ProjectParser {

    private static final Pattern GROUP = Pattern.compile("(?m)^\\s*group\\s*=?\\s*['\"]([^'\"]+)['\"]");
    private static final Pattern VERSION = Pattern.compile("(?m)^\\s*version\\s*=?\\s*['\"]([^'\"]+)['\"]");
    private static final Pattern DEP = Pattern.compile(
            "(?m)^\\s*(implementation|api|compile|compileOnly|runtimeOnly|runtime|testImplementation|testCompile|testRuntimeOnly)"
                    + "\\s*\\(?\\s*['\"]([^'\":]+):([^'\":]+)(?::([^'\"]+))?['\"]");
    private static final Pattern PROJECT_DEP = Pattern.compile(
            "(?m)^\\s*(implementation|api|compile|testImplementation)\\s*\\(?\\s*project\\s*\\(\\s*['\"]:?([^'\"]+)['\"]");
    private static final Map<String, Scope> SCOPES = Map.of(
            "implementation", Scope.COMPILE, "api", Scope.COMPILE, "compile", Scope.COMPILE,
            "compileOnly", Scope.PROVIDED, "runtimeOnly", Scope.RUNTIME, "runtime", Scope.RUNTIME,
            "testImplementation", Scope.TEST, "testCompile", Scope.TEST, "testRuntimeOnly", Scope.TEST);

    @Override
    public boolean canParse(Path file) {
        if (file == null || file.getFileName() == null) return false;
        String n = file.getFileName().toString();
        return n.equals("build.gradle") || n.equals("build.gradle.kts");
    }

    @Override
    public String ecosystem() {
        return "gradle";
    }

    @Override
    public Project parse(Path file) throws InvalidPomException {
        String text;
        try {
            text = Files.readString(file);
        } catch (IOException e) {
            throw new InvalidPomException(file, "could not be read (" + e.getMessage() + ")", e);
        }
        String group = find(GROUP, text, "gradle");
        Path dir = file.toAbsolutePath().getParent();
        String artifact = dir == null || dir.getFileName() == null ? "project" : dir.getFileName().toString();
        Project.Builder b = new Project.Builder(group, artifact).name(artifact).sourceFile(file)
                .version(safe(find(VERSION, text, null))).ecosystem("gradle");
        Matcher m = DEP.matcher(text);
        while (m.find()) {
            Version v = safe(m.group(4));
            b.addDependency(new Dependency(new Library(m.group(2), m.group(3)), v, m.group(4),
                    SCOPES.getOrDefault(m.group(1), Scope.COMPILE), false, Set.of(),
                    v == null ? VersionSource.MISSING : VersionSource.DECLARED, null, null));
        }
        Matcher p = PROJECT_DEP.matcher(text);
        while (p.find()) {
            String name = p.group(2).substring(p.group(2).lastIndexOf(':') + 1);
            b.addDependency(new Dependency(new Library(group, name), null, null,
                    SCOPES.getOrDefault(p.group(1), Scope.COMPILE), false, Set.of(), VersionSource.DECLARED,
                    "Gradle project dependency (always the current version)", null));
        }
        return b.build();
    }

    private static String find(Pattern p, String text, String fallback) {
        Matcher m = p.matcher(text);
        return m.find() ? m.group(1) : fallback;
    }

    private static Version safe(String text) {
        try {
            return Version.parseOrNull(text);
        } catch (RuntimeException e) {
            return null;
        }
    }
}

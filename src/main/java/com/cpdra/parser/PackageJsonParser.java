package com.cpdra.parser;

import com.cpdra.model.Dependency;
import com.cpdra.model.Library;
import com.cpdra.model.Project;
import com.cpdra.model.Scope;
import com.cpdra.model.Version;
import com.cpdra.model.VersionSource;
import com.cpdra.util.Json;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Set;

/**
 * Basic npm support: reads package.json (name, version, dependencies, devDependencies, peerDependencies).
 * npm packages get the groupId "npm" so they never clash with Maven keys, e.g. "npm:lodash".
 *
 * Semver ranges like "^4.17.20" are reduced to their base version (4.17.20) and remembered as raw text.
 */
public class PackageJsonParser implements ProjectParser {

    public static final String NPM_GROUP = "npm";

    @Override
    public boolean canParse(Path file) {
        if (file == null || file.getFileName() == null) return false;
        return file.getFileName().toString().equals("package.json")
                && !file.toString().replace('\\', '/').contains("/node_modules/");
    }

    @Override
    public String ecosystem() {
        return "npm";
    }

    @Override
    public Project parse(Path file) throws InvalidPomException {
        Map<String, Object> root;
        try {
            root = Json.parseObject(Files.readString(file));
        } catch (IOException | RuntimeException e) {
            throw new InvalidPomException(file, "not valid package.json (" + e.getMessage() + ")", e);
        }
        String name = Json.str(root, "name");
        if (name == null || name.isBlank()) throw new InvalidPomException(file, "package.json has no \"name\"");
        Project.Builder b = new Project.Builder(NPM_GROUP, name)
                .version(baseVersion(Json.str(root, "version")))
                .name(name).sourceFile(file).ecosystem("npm").packaging("npm");
        add(b, Json.obj(root, "dependencies"), Scope.COMPILE);
        add(b, Json.obj(root, "devDependencies"), Scope.TEST);
        add(b, Json.obj(root, "peerDependencies"), Scope.PROVIDED);
        String license = Json.str(root, "license");
        if (license != null) b.licenses(java.util.List.of(license));
        return b.build();
    }

    private void add(Project.Builder b, Map<String, Object> deps, Scope scope) {
        for (Map.Entry<String, Object> e : deps.entrySet()) {
            String raw = String.valueOf(e.getValue());
            Version v = baseVersion(raw);
            b.addDependency(new Dependency(new Library(NPM_GROUP, e.getKey()), v, raw, scope, false, Set.of(),
                    v == null ? VersionSource.MISSING : VersionSource.DECLARED, null, null));
        }
    }

    /** "^1.2.3" -> 1.2.3, "~2.0" -> 2.0, "*" / "latest" / git urls -> null. */
    static Version baseVersion(String raw) {
        if (raw == null) return null;
        String t = raw.trim().replaceFirst("^[\\^~=v>]+=?", "").trim();
        if (!t.matches("\\d[\\w.\\-+]*")) return null;
        try {
            return new Version(t);
        } catch (RuntimeException e) {
            return null;
        }
    }
}

package com.cpdra.resolve;

import com.cpdra.model.Scope;
import com.cpdra.model.Version;

import java.util.List;

/**
 * One library on a project's (resolved) classpath.
 *
 * @param key      "groupId:artifactId"
 * @param version  the version Maven would pick (nearest wins), or null if unknown
 * @param scope    effective scope after propagation
 * @param depth    1 = declared directly in the project's pom, 2 = brought in by a direct dependency, ...
 * @param path     how it got there, e.g. ["org.acme:app:1.0", "org.x:client:2.1", "org.apache.logging.log4j:log4j-core:2.14.1"]
 */
public record ResolvedDependency(String key, Version version, Scope scope, int depth, List<String> path) {

    public ResolvedDependency {
        path = List.copyOf(path);
    }

    public boolean isDirect() {
        return depth == 1;
    }

    public boolean isNonProduction() {
        return scope != null && scope.isNonProduction();
    }

    /** "g:a:v" as shown in paths. */
    public String coordinate() {
        return key + ":" + (version == null ? "?" : version.getText());
    }
}

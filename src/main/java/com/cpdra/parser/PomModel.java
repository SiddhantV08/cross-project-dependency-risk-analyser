package com.cpdra.parser;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Exactly what one pom.xml says, BEFORE inheritance and ${property} resolution.
 * {@link EffectiveModelBuilder} turns a PomModel (plus its parents) into a {@link com.cpdra.model.Project}.
 *
 * Keeping the raw model separate is what lets us resolve properties through the whole parent chain
 * (the original resolved each pom on its own, which caused false "Missing version" findings).
 *
 * OOM concepts: a plain data holder with nested value classes; immutable after parsing.
 */
public final class PomModel {

    /** A &lt;dependency&gt; as written (strings may still contain ${...}). */
    public static final class RawDependency {
        public final String groupId;
        public final String artifactId;
        public final String version;
        public final String scope;
        public final String type;
        public final boolean optional;
        public final List<String> exclusions;

        public RawDependency(String groupId, String artifactId, String version, String scope, String type,
                             boolean optional, List<String> exclusions) {
            this.groupId = groupId;
            this.artifactId = artifactId;
            this.version = version;
            this.scope = scope;
            this.type = type;
            this.optional = optional;
            this.exclusions = Collections.unmodifiableList(new ArrayList<>(exclusions));
        }

        public boolean isBomImport() {
            return "import".equalsIgnoreCase(scope) && "pom".equalsIgnoreCase(type);
        }
    }

    /** The &lt;parent&gt; element. relativePath defaults to "../pom.xml" like in Maven. */
    public static final class ParentRef {
        public final String groupId;
        public final String artifactId;
        public final String version;
        public final String relativePath;

        public ParentRef(String groupId, String artifactId, String version, String relativePath) {
            this.groupId = groupId;
            this.artifactId = artifactId;
            this.version = version;
            this.relativePath = relativePath == null ? "../pom.xml" : relativePath;
        }

        public String key() {
            return groupId + ":" + artifactId;
        }
    }

    final Path file;
    final String groupId;
    final String artifactId;
    final String version;
    final String name;
    final String packaging;
    final ParentRef parent;
    final Map<String, String> properties;
    final List<RawDependency> dependencies;
    final List<RawDependency> managedDependencies;
    final List<String> modules;
    final List<String> licenses;
    final List<String> warnings;

    PomModel(Path file, String groupId, String artifactId, String version, String name, String packaging,
             ParentRef parent, Map<String, String> properties, List<RawDependency> dependencies,
             List<RawDependency> managedDependencies, List<String> modules, List<String> licenses,
             List<String> warnings) {
        this.file = file;
        this.groupId = groupId;
        this.artifactId = artifactId;
        this.version = version;
        this.name = name;
        this.packaging = packaging;
        this.parent = parent;
        this.properties = Collections.unmodifiableMap(new LinkedHashMap<>(properties));
        this.dependencies = List.copyOf(dependencies);
        this.managedDependencies = List.copyOf(managedDependencies);
        this.modules = List.copyOf(modules);
        this.licenses = List.copyOf(licenses);
        this.warnings = List.copyOf(warnings);
    }

    public Path getFile() {
        return file;
    }

    public String getGroupId() {
        return groupId;
    }

    /** groupId, falling back to the parent's (Maven inherits it). */
    public String getEffectiveGroupId() {
        return groupId != null ? groupId : (parent == null ? null : parent.groupId);
    }

    public String getArtifactId() {
        return artifactId;
    }

    /** Raw version text, falling back to the parent's. May still contain ${...}. */
    public String getEffectiveVersionText() {
        return version != null ? version : (parent == null ? null : parent.version);
    }

    public String getKey() {
        return getEffectiveGroupId() + ":" + artifactId;
    }

    public ParentRef getParent() {
        return parent;
    }

    public Map<String, String> getProperties() {
        return properties;
    }

    public List<RawDependency> getDependencies() {
        return dependencies;
    }

    public List<RawDependency> getManagedDependencies() {
        return managedDependencies;
    }

    public List<String> getModules() {
        return modules;
    }

    public List<String> getLicenses() {
        return licenses;
    }

    /** Non-fatal problems found while reading (e.g. a dependency without artifactId was skipped). */
    public List<String> getWarnings() {
        return warnings;
    }

    public String getPackaging() {
        return packaging;
    }

    public String getName() {
        return name;
    }
}

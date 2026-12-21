package com.cpdra.model;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * One project read from one build file (pom.xml).
 * A project can also be used as a dependency by other projects (an "internal" dependency).
 *
 * Immutable: build one with {@link Builder}; the what-if simulator changes projects by making copies.
 * That also makes a Project safe to share between the analysis thread and the GUI thread.
 *
 * OOM concepts: inheritance (extends Component), composition (HAS-A list of Dependency),
 * encapsulation (lists given out read-only), Builder pattern, immutability.
 */
public final class Project extends Component {

    private final Version version;
    private final String name;
    private final Path sourceFile;
    private final String packaging;
    private final String ecosystem;                 // "maven", "npm", "gradle"
    private final List<Dependency> dependencies;
    private final Map<String, Version> managedVersions; // effective <dependencyManagement> (incl. parents and BOMs)
    private final String parentKey;                 // groupId:artifactId of the parent pom, or null
    private final String parentVersion;
    private final boolean parentFound;              // false if a parent is declared but could not be read
    private final List<String> licenses;
    /** Parents and BOMs this project's build uses but that could not be read (e.g. spring-boot-starter-parent offline). */
    private final List<String> unavailablePoms;

    /** Short constructor kept from version 1 (tests and simple callers). */
    public Project(String groupId, String artifactId, Version version, String name, Path sourceFile) {
        this(new Builder(groupId, artifactId).version(version).name(name).sourceFile(sourceFile));
    }

    private Project(Builder b) {
        super(b.groupId, b.artifactId);
        this.version = b.version;
        this.name = isBlank(b.name) ? b.artifactId.trim() : b.name.trim();
        this.sourceFile = b.sourceFile;
        this.packaging = b.packaging == null ? "jar" : b.packaging;
        this.ecosystem = b.ecosystem == null ? "maven" : b.ecosystem;
        List<Dependency> deps = new ArrayList<>();
        for (Dependency d : b.dependencies) {
            if (d != null && !d.getKey().equals(getKey())) deps.add(d); // a project cannot depend on itself
        }
        this.dependencies = Collections.unmodifiableList(deps);
        this.managedVersions = Collections.unmodifiableMap(new LinkedHashMap<>(b.managedVersions));
        this.parentKey = b.parentKey;
        this.parentVersion = b.parentVersion;
        this.parentFound = b.parentFound;
        this.licenses = List.copyOf(b.licenses);
        this.unavailablePoms = List.copyOf(b.unavailablePoms);
    }

    @Override
    public String getType() {
        return "PROJECT";
    }

    public Version getVersion() {
        return version;
    }

    public String getName() {
        return name;
    }

    public Path getSourceFile() {
        return sourceFile;
    }

    public String getPackaging() {
        return packaging;
    }

    public String getEcosystem() {
        return ecosystem;
    }

    public List<Dependency> getDependencies() {
        return dependencies;
    }

    public Dependency getDependency(String key) {
        for (Dependency d : dependencies) {
            if (d.getKey().equals(key)) return d;
        }
        return null;
    }

    public Version getManagedVersion(String key) {
        return managedVersions.get(key);
    }

    public Map<String, Version> getManagedVersions() {
        return managedVersions;
    }

    public String getParentKey() {
        return parentKey;
    }

    public String getParentVersion() {
        return parentVersion;
    }

    /** False when a &lt;parent&gt; is declared but was neither scanned nor found in a repository. */
    public boolean isParentFound() {
        return parentKey == null || parentFound;
    }

    public List<String> getLicenses() {
        return licenses;
    }

    /**
     * "groupId:artifactId:version" of parents and imported BOMs that were needed but not found. When this is
     * not empty, a missing version may simply be defined there: the analysis cannot tell.
     */
    public List<String> getUnavailablePoms() {
        return unavailablePoms;
    }

    /** A builder pre-filled with this project's values, to make a changed copy. */
    public Builder toBuilder() {
        Builder b = new Builder(getGroupId(), getArtifactId())
                .version(version).name(name).sourceFile(sourceFile).packaging(packaging).ecosystem(ecosystem)
                .parent(parentKey, parentVersion, parentFound).licenses(licenses);
        b.unavailablePoms.addAll(unavailablePoms);
        b.dependencies.addAll(dependencies);
        b.managedVersions.putAll(managedVersions);
        return b;
    }

    public Project withDependencies(List<Dependency> newDependencies) {
        Builder b = toBuilder();
        b.dependencies.clear();
        b.dependencies.addAll(newDependencies);
        return b.build();
    }

    @Override
    public String toString() {
        return name + " (" + getKey() + ":" + (version == null ? "?" : version) + ")";
    }

    /** Step-by-step construction of an immutable Project. Design pattern: Builder. */
    public static final class Builder {
        private final String groupId;
        private final String artifactId;
        private Version version;
        private String name;
        private Path sourceFile;
        private String packaging;
        private String ecosystem;
        private final List<Dependency> dependencies = new ArrayList<>();
        private final Map<String, Version> managedVersions = new LinkedHashMap<>();
        private String parentKey;
        private String parentVersion;
        private boolean parentFound = true;
        private List<String> licenses = new ArrayList<>();
        private final List<String> unavailablePoms = new ArrayList<>();

        public Builder(String groupId, String artifactId) {
            this.groupId = groupId;
            this.artifactId = artifactId;
        }

        public Builder version(Version v) {
            this.version = v;
            return this;
        }

        public Builder name(String n) {
            this.name = n;
            return this;
        }

        public Builder sourceFile(Path p) {
            this.sourceFile = p;
            return this;
        }

        public Builder packaging(String p) {
            this.packaging = p;
            return this;
        }

        public Builder ecosystem(String e) {
            this.ecosystem = e;
            return this;
        }

        public Builder addDependency(Dependency d) {
            if (d != null) dependencies.add(d);
            return this;
        }

        public Builder managedVersion(String key, Version v) {
            if (key != null && v != null) managedVersions.putIfAbsent(key, v);
            return this;
        }

        public Builder unavailablePom(String coordinate) {
            if (coordinate != null && !unavailablePoms.contains(coordinate)) unavailablePoms.add(coordinate);
            return this;
        }

        public Builder parent(String key, String version, boolean found) {
            this.parentKey = key;
            this.parentVersion = version;
            this.parentFound = found;
            return this;
        }

        public Builder licenses(List<String> l) {
            this.licenses = new ArrayList<>(l);
            return this;
        }

        public Project build() {
            return new Project(this);
        }
    }
}

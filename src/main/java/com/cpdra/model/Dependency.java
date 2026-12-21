package com.cpdra.model;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * One line of a pom.xml &lt;dependencies&gt; section: "this project uses library X at version Y".
 *
 * Immutable: the "with..." methods return a changed copy (used by the what-if simulator).
 *
 * OOM concepts: composition (a Dependency HAS-A Library and a Version), encapsulation, immutability.
 */
public final class Dependency {

    private final Library library;
    private final Version version;          // null when missing / unresolved / a range
    private final String rawVersion;        // exactly what was written in the pom, e.g. "${log4j.version}"
    private final Scope scope;
    private final boolean optional;
    private final Set<String> exclusions;   // "groupId:artifactId", '*' allowed
    private final VersionSource versionSource;
    private final String versionOrigin;     // human text: "property log4j.version in erp-parent/pom.xml"
    private final VersionRange range;       // set when rawVersion is a range like [1.0,2.0)
    private final String versionPom;        // key of the pom whose text holds the version (for fixes and patches)
    private final String versionProperty;   // the property name when the version comes from ${...}

    /** Short constructor kept from version 1 (used by tests). */
    public Dependency(Library library, Version version, String scope, String rawVersion) {
        this(library, version, rawVersion, Scope.parse(scope), false, Collections.emptySet(),
                version == null ? VersionSource.MISSING : VersionSource.DECLARED, null, null);
    }

    public Dependency(Library library, Version version, String rawVersion, Scope scope, boolean optional,
                      Set<String> exclusions, VersionSource versionSource, String versionOrigin, VersionRange range) {
        if (library == null) throw new IllegalArgumentException("library is required");
        this.library = library;
        this.version = version;
        this.rawVersion = rawVersion;
        this.scope = scope == null ? Scope.COMPILE : scope;
        this.optional = optional;
        this.exclusions = Collections.unmodifiableSet(new LinkedHashSet<>(exclusions == null ? Set.of() : exclusions));
        this.versionSource = versionSource == null ? VersionSource.MISSING : versionSource;
        this.versionOrigin = versionOrigin;
        this.range = range;
        this.versionPom = null;
        this.versionProperty = null;
    }

    private Dependency(Dependency d, String versionPom, String versionProperty) {
        this.library = d.library;
        this.version = d.version;
        this.rawVersion = d.rawVersion;
        this.scope = d.scope;
        this.optional = d.optional;
        this.exclusions = d.exclusions;
        this.versionSource = d.versionSource;
        this.versionOrigin = d.versionOrigin;
        this.range = d.range;
        this.versionPom = versionPom;
        this.versionProperty = versionProperty;
    }

    /**
     * A copy that remembers WHERE its version is written: the pom key, and the property name if any.
     * Version sources: DECLARED = the &lt;version&gt; of this dependency in pom {@code pomKey};
     * PROPERTY = property {@code property} in pom {@code pomKey}; MANAGED / PARENT_MANAGED = the
     * &lt;dependencyManagement&gt; entry in pom {@code pomKey}; BOM = an imported BOM (not editable here).
     */
    public Dependency withVersionLocation(String pomKey, String property) {
        return new Dependency(this, pomKey, property);
    }

    public String getVersionPom() {
        return versionPom;
    }

    public String getVersionProperty() {
        return versionProperty;
    }

    public Library getLibrary() {
        return library;
    }

    public String getKey() {
        return library.getKey();
    }

    public Version getVersion() {
        return version;
    }

    public boolean hasVersion() {
        return version != null;
    }

    public String getRawVersion() {
        return rawVersion;
    }

    /** Scope name in lower case, e.g. "compile" (kept for version-1 callers). */
    public String getScope() {
        return scope.label();
    }

    public Scope getScopeType() {
        return scope;
    }

    public boolean isTestOnly() {
        return scope == Scope.TEST;
    }

    /** test, provided or system: not shipped to production. */
    public boolean isNonProduction() {
        return scope.isNonProduction();
    }

    public boolean isOptional() {
        return optional;
    }

    public Set<String> getExclusions() {
        return exclusions;
    }

    /** Does this dependency's &lt;exclusions&gt; list remove the given "g:a"? Supports '*' wildcards. */
    public boolean excludes(String key) {
        for (String ex : exclusions) {
            if (matchesExclusion(ex, key)) return true;
        }
        return false;
    }

    public static boolean matchesExclusion(String exclusion, String key) {
        String[] e = exclusion.split(":", 2);
        String[] k = key.split(":", 2);
        if (e.length < 2 || k.length < 2) return exclusion.equals(key);
        return (e[0].equals("*") || e[0].equals(k[0])) && (e[1].equals("*") || e[1].equals(k[1]));
    }

    public VersionSource getVersionSource() {
        return versionSource;
    }

    public String getVersionOrigin() {
        return versionOrigin;
    }

    /** True if the version was filled in from a parent pom or BOM. */
    public boolean isVersionFromParent() {
        return versionSource == VersionSource.PARENT_MANAGED || versionSource == VersionSource.BOM;
    }

    public VersionRange getRange() {
        return range;
    }

    public boolean isRange() {
        return range != null;
    }

    /** A copy with another version (the what-if simulator's "bump library" uses this). */
    public Dependency withVersion(Version newVersion) {
        return new Dependency(library, newVersion, newVersion == null ? null : newVersion.getText(), scope,
                optional, exclusions, newVersion == null ? VersionSource.MISSING : VersionSource.DECLARED,
                "what-if edit", null);
    }

    /** Two dependencies are equal when they resolve the same way (where the version text lives does not matter). */
    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof Dependency)) return false;
        Dependency d = (Dependency) o;
        return library.equals(d.library) && java.util.Objects.equals(version, d.version)
                && java.util.Objects.equals(rawVersion, d.rawVersion) && scope == d.scope && optional == d.optional
                && exclusions.equals(d.exclusions) && java.util.Objects.equals(String.valueOf(range), String.valueOf(d.range));
    }

    @Override
    public int hashCode() {
        return java.util.Objects.hash(library, version, scope, optional);
    }

    @Override
    public String toString() {
        return getKey() + ":" + (version == null ? "?" : version.getText());
    }
}

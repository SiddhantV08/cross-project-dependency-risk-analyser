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

    @Override
    public String toString() {
        return getKey() + ":" + (version == null ? "?" : version.getText());
    }
}

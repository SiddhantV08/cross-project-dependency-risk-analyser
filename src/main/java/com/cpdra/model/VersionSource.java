package com.cpdra.model;

/** Where a dependency's version came from. Shown in the UI and used by the auto-fixer to know WHICH file to patch. */
public enum VersionSource {
    /** Written directly in the dependency: &lt;version&gt;1.2&lt;/version&gt;. */
    DECLARED,
    /** A ${property}; the property may live in this pom or in a parent. */
    PROPERTY,
    /** This pom's own &lt;dependencyManagement&gt;. */
    MANAGED,
    /** A parent pom's &lt;dependencyManagement&gt;. */
    PARENT_MANAGED,
    /** A BOM imported with scope=import. */
    BOM,
    /** No version could be worked out. */
    MISSING
}

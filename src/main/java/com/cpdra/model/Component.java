package com.cpdra.model;

/**
 * Base class for anything that can appear in the dependency graph.
 * A component is identified by its Maven groupId and artifactId.
 *
 * OOM concepts: abstraction (abstract class), encapsulation (private fields), inheritance root.
 */
public abstract class Component {

    private final String groupId;
    private final String artifactId;

    protected Component(String groupId, String artifactId) {
        if (isBlank(groupId) || isBlank(artifactId)) {
            throw new IllegalArgumentException("groupId and artifactId are required");
        }
        this.groupId = groupId.trim();
        this.artifactId = artifactId.trim();
    }

    public String getGroupId() {
        return groupId;
    }

    public String getArtifactId() {
        return artifactId;
    }

    /** "groupId:artifactId". The same library at any version has the same key. */
    public String getKey() {
        return groupId + ":" + artifactId;
    }

    /** Each subclass says what kind of component it is (PROJECT or LIBRARY). */
    public abstract String getType();

    @Override
    public boolean equals(Object other) {
        if (this == other) return true;
        if (!(other instanceof Component)) return false;
        return getKey().equals(((Component) other).getKey());
    }

    @Override
    public int hashCode() {
        return getKey().hashCode();
    }

    @Override
    public String toString() {
        return getKey();
    }

    protected static boolean isBlank(String s) {
        return s == null || s.trim().isEmpty();
    }

    /** "g:a" from two parts. */
    public static String key(String groupId, String artifactId) {
        return groupId + ":" + artifactId;
    }
}

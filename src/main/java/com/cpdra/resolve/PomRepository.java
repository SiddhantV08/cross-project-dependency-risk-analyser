package com.cpdra.resolve;

import com.cpdra.parser.PomModel;

import java.util.List;

/**
 * Somewhere poms of external libraries and parents can be found: a local ~/.m2 folder,
 * the bundled mock repository, or Maven Central (online, cached).
 *
 * Design pattern: Strategy + Composite ({@link ChainRepository} asks several in order).
 */
public interface PomRepository {

    /** The raw pom for these coordinates, or null if this repository doesn't have it. Never throws. */
    PomModel find(String groupId, String artifactId, String version);

    /**
     * Every version of this library the repository knows about (from maven-metadata.xml), or an empty list.
     * Used by the staleness check. Never throws.
     */
    default List<String> availableVersions(String groupId, String artifactId) {
        return List.of();
    }

    /** For messages, e.g. "local repository C:/Users/x/.m2/repository". */
    String describe();

    PomRepository NONE = new PomRepository() {
        @Override
        public PomModel find(String groupId, String artifactId, String version) {
            return null;
        }

        @Override
        public String describe() {
            return "no repository";
        }
    };

    /** Standard Maven layout: org/apache/logging/log4j/log4j-core/2.14.1/log4j-core-2.14.1.pom */
    static String layoutPath(String groupId, String artifactId, String version) {
        return groupId.replace('.', '/') + "/" + artifactId + "/" + version + "/" + artifactId + "-" + version + ".pom";
    }
}

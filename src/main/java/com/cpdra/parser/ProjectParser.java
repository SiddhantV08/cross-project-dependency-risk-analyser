package com.cpdra.parser;

import com.cpdra.model.Project;

import java.nio.file.Path;

/**
 * Anything that can turn a build file into a Project.
 * PomParser (Maven), PackageJsonParser (npm) and GradleParser (Gradle) implement it;
 * new ecosystems can be added without changing the loader or the rules.
 *
 * OOM concepts: interface, abstraction, open/closed principle.
 */
public interface ProjectParser {

    /** Can this parser read the given file? */
    boolean canParse(Path file);

    /** Read the file on its own and build a Project from it. */
    Project parse(Path file) throws InvalidPomException;

    /** Short name for messages, e.g. "Maven". */
    default String ecosystem() {
        return getClass().getSimpleName();
    }
}

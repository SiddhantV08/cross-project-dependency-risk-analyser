package com.cpdra.parser;

import java.nio.file.Path;
import java.util.List;

/**
 * Picks the right parser for a file.
 * Callers never write "new PomParser()" themselves; they ask the factory.
 * Adding an ecosystem = adding one line here (open/closed principle).
 *
 * Design pattern: Factory.
 */
public final class ParserFactory {

    private static final List<ProjectParser> PARSERS = List.of(
            new PomParser(),
            new PackageJsonParser(),
            new GradleParser());

    private ParserFactory() {
        // static helper class, no objects needed
    }

    /** Returns a parser for this file, or null if no parser understands it. */
    public static ProjectParser getParser(Path file) {
        for (ProjectParser parser : PARSERS) {
            if (parser.canParse(file)) return parser;
        }
        return null;
    }

    public static boolean isSupported(Path file) {
        return getParser(file) != null;
    }
}

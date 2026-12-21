package com.cpdra;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** Helpers to build little project folders on disk for tests. */
final class TestFiles {

    private TestFiles() {
    }

    /** Writes text to root/relative, creating folders. */
    static Path write(Path root, String relative, String text) throws IOException {
        Path file = root.resolve(relative);
        Files.createDirectories(file.getParent());
        Files.writeString(file, text, StandardCharsets.UTF_8);
        return file;
    }

    /** A minimal pom. {@code inner} goes inside &lt;project&gt;. */
    static String pom(String inner) {
        return "<?xml version=\"1.0\"?><project xmlns=\"http://maven.apache.org/POM/4.0.0\"><modelVersion>4.0.0</modelVersion>"
                + inner + "</project>";
    }

    static String dep(String g, String a, String v) {
        return "<dependency><groupId>" + g + "</groupId><artifactId>" + a + "</artifactId>"
                + (v == null ? "" : "<version>" + v + "</version>") + "</dependency>";
    }

    static String deps(String... d) {
        return "<dependencies>" + String.join("", d) + "</dependencies>";
    }
}

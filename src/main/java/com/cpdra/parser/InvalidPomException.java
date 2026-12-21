package com.cpdra.parser;

import java.nio.file.Path;

/**
 * Thrown when a build file is broken or missing required information.
 *
 * OOM concepts: custom checked exception (inheritance from Exception).
 */
public class InvalidPomException extends Exception {

    private final Path file;

    public InvalidPomException(Path file, String message) {
        super(message);
        this.file = file;
    }

    public InvalidPomException(Path file, String message, Throwable cause) {
        super(message, cause);
        this.file = file;
    }

    public Path getFile() {
        return file;
    }

    @Override
    public String getMessage() {
        return (file == null ? "" : file + ": ") + super.getMessage();
    }
}

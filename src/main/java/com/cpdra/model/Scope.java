package com.cpdra.model;

import java.util.Locale;

/** Maven dependency scopes. Unknown or missing scope text means COMPILE (Maven's default). */
public enum Scope {
    COMPILE, PROVIDED, RUNTIME, TEST, SYSTEM, IMPORT;

    public static Scope parse(String text) {
        if (text == null || text.isBlank()) return COMPILE;
        try {
            return valueOf(text.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return COMPILE;
        }
    }

    /** test / provided code does not ship in the production artifact. */
    public boolean isNonProduction() {
        return this == TEST || this == PROVIDED || this == SYSTEM;
    }

    /**
     * Maven's scope propagation table: if I depend on X with scope {@code this}, and X depends on Y
     * with scope {@code transitive}, what scope does Y get for me? Returns null if Y is left out.
     */
    public Scope propagate(Scope transitive) {
        if (transitive != COMPILE && transitive != RUNTIME) return null; // provided/test deps are not transitive
        switch (this) {
            case COMPILE: return transitive;            // compile->compile, runtime->runtime
            case RUNTIME: return RUNTIME;
            case PROVIDED: return PROVIDED;
            case TEST: return TEST;
            default: return null;
        }
    }

    public String label() {
        return name().toLowerCase(Locale.ROOT);
    }
}

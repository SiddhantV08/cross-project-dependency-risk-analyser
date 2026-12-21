package com.cpdra.risk;

import java.util.Locale;

/**
 * How bad a single finding is. Ordered from least to most severe, so compareTo works.
 * The default scoring weight of each level is documented in docs/SCORING.md.
 */
public enum Severity {
    LOW(1),
    MEDIUM(3),
    HIGH(7),
    CRITICAL(15);

    private final double weight;

    Severity(double weight) {
        this.weight = weight;
    }

    /** Default weight used by the scoring model (before scope / exploit adjustments). */
    public double getWeight() {
        return weight;
    }

    /** One level worse (CRITICAL stays CRITICAL). Used when a CVE is known to be exploited in the wild. */
    public Severity bump() {
        return this == CRITICAL ? CRITICAL : values()[ordinal() + 1];
    }

    public boolean isAtLeast(Severity other) {
        return compareTo(other) >= 0;
    }

    /** Accepts LOW/MEDIUM/MODERATE/HIGH/CRITICAL in any case. Unknown text gives null. */
    public static Severity parse(String text) {
        if (text == null) return null;
        String t = text.trim().toUpperCase(Locale.ROOT);
        if (t.equals("MODERATE")) return MEDIUM;
        try {
            return valueOf(t);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /** NVD's CVSS bands: 9.0+ critical, 7.0+ high, 4.0+ medium, else low. */
    public static Severity fromCvss(double score) {
        if (score >= 9.0) return CRITICAL;
        if (score >= 7.0) return HIGH;
        if (score >= 4.0) return MEDIUM;
        return LOW;
    }
}

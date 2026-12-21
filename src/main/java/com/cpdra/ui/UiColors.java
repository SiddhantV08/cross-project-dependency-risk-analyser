package com.cpdra.ui;

import com.cpdra.analysis.RiskLevel;
import com.cpdra.risk.Severity;

import java.awt.Color;

/** All the colours the GUI uses, in one place. */
final class UiColors {

    static final Color LOW = new Color(22, 163, 74);
    static final Color MEDIUM = new Color(245, 158, 11);
    static final Color HIGH = new Color(220, 38, 38);
    static final Color CRITICAL = new Color(127, 29, 29);
    static final Color LIBRARY = new Color(148, 163, 184);
    static final Color EDGE = new Color(100, 116, 139);
    static final Color HEADER = new Color(30, 41, 59);

    private UiColors() {
    }

    static Color of(RiskLevel level) {
        switch (level) {
            case HIGH: return HIGH;
            case MEDIUM: return MEDIUM;
            default: return LOW;
        }
    }

    static Color of(Severity severity) {
        switch (severity) {
            case CRITICAL: return CRITICAL;
            case HIGH: return HIGH;
            case MEDIUM: return MEDIUM;
            default: return LOW;
        }
    }

    /** A pale version of a colour, for table row backgrounds. */
    static Color light(Color c) {
        return new Color((c.getRed() + 3 * 255) / 4, (c.getGreen() + 3 * 255) / 4, (c.getBlue() + 3 * 255) / 4);
    }
}

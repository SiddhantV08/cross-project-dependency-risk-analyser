package com.cpdra.ui.charts;

import com.cpdra.analysis.RiskLevel;

import java.awt.Color;
import java.awt.Font;

/**
 * Colours and fonts shared by the charts. Risk levels use reserved "status" colours and are ALWAYS paired
 * with a text label or letter, so the meaning never depends on colour alone. Magnitudes use one blue.
 */
public final class ChartStyle {

    public static final Color SURFACE = Color.WHITE;
    public static final Color INK = new Color(30, 41, 59);
    public static final Color MUTED = new Color(100, 116, 139);
    public static final Color GRID = new Color(226, 232, 240);
    public static final Color BAR = new Color(0x23, 0x70, 0xcd);          // one hue for "how much"
    public static final Color BAR_HIGHLIGHT = new Color(0x0e, 0x3d, 0x7e);
    public static final Color LOW = new Color(22, 163, 74);
    public static final Color MEDIUM = new Color(245, 158, 11);
    public static final Color HIGH = new Color(220, 38, 38);
    public static final Color LOOP = new Color(127, 29, 29);

    public static final Font LABEL = new Font(Font.SANS_SERIF, Font.PLAIN, 12);
    public static final Font SMALL = new Font(Font.SANS_SERIF, Font.PLAIN, 10);
    public static final Font TITLE = new Font(Font.SANS_SERIF, Font.BOLD, 13);

    private ChartStyle() {
    }

    public static Color of(RiskLevel level) {
        switch (level) {
            case HIGH: return HIGH;
            case MEDIUM: return MEDIUM;
            default: return LOW;
        }
    }

    /** A pale tint, for cell backgrounds that must stay readable. */
    public static Color tint(Color c, double amount) {
        return new Color((int) (255 - (255 - c.getRed()) * amount), (int) (255 - (255 - c.getGreen()) * amount),
                (int) (255 - (255 - c.getBlue()) * amount));
    }
}

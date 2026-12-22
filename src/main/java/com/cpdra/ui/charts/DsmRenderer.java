package com.cpdra.ui.charts;

import com.cpdra.analysis.RiskLevel;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;

/**
 * Paints a {@link DsmModel}. Shared by the DSM tab and the --render-png output, so both look the same.
 *
 * Reading it: row R, column C marked = R uses C. Diagonal = the project itself, tinted by risk level with its
 * letter (L/M/H). Marks are tinted by the risk of the project being USED. Dark red cells are loop edges, with
 * "x" on the suggested cuts; outlined squares are test/provided-only uses. Red frames on the diagonal are loops.
 */
public final class DsmRenderer {

    /** Where the matrix landed, for hit-testing mouse clicks. */
    public record Layout(int left, int top, int cell, int n) {
        /** {row, col} under the point, or null. */
        public int[] cellAt(int x, int y) {
            if (cell <= 0 || x < left || y < top) return null;
            int col = (x - left) / cell;
            int row = (y - top) / cell;
            return row < n && col < n ? new int[]{row, col} : null;
        }
    }

    private static final int LEGEND = 52;

    /** Width and height the matrix needs at full cell size (to size an image to its content). */
    public static java.awt.Dimension preferredSize(DsmModel m, Graphics2D g) {
        g.setFont(ChartStyle.LABEL);
        FontMetrics fm = g.getFontMetrics();
        int labelWidth = 0;
        for (int i = 0; i < m.size(); i++) labelWidth = Math.max(labelWidth, fm.stringWidth(rowLabel(m, i)));
        int left = 12 + Math.min(labelWidth, 260) + 8;
        return new java.awt.Dimension(Math.max(820, left + m.size() * MAX_CELL + 24), 34 + m.size() * MAX_CELL + LEGEND + 24);
    }
    private static final int MAX_CELL = 56;

    private DsmRenderer() {
    }

    /** @param selected {row, col} to highlight, or null */
    public static Layout paint(Graphics2D g, DsmModel m, int width, int height, int[] selected) {
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setColor(ChartStyle.SURFACE);
        g.fillRect(0, 0, width, height);
        int n = m.size();
        if (n == 0) {
            g.setColor(ChartStyle.MUTED);
            g.setFont(ChartStyle.LABEL);
            g.drawString("No projects to show.", 20, 30);
            return new Layout(0, 0, 0, 0);
        }
        g.setFont(ChartStyle.LABEL);
        FontMetrics fm = g.getFontMetrics();
        int labelWidth = 0;
        for (int i = 0; i < n; i++) labelWidth = Math.max(labelWidth, fm.stringWidth(rowLabel(m, i)));
        labelWidth = Math.min(labelWidth, 260);
        int pad = 12;
        int top = 34;
        int left = pad + labelWidth + 8;
        int cell = Math.min(MAX_CELL, Math.min((width - left - pad) / n, (height - top - LEGEND - pad) / n));
        cell = Math.max(3, cell);
        Layout layout = new Layout(left, top, cell, n);
        boolean text = cell >= 14;

        // highlighted row and column band
        if (selected != null) {
            g.setColor(new Color(241, 245, 249));
            g.fillRect(0, top + selected[0] * cell, left + n * cell, cell);
            g.fillRect(left + selected[1] * cell, top - 24, cell, n * cell + 24);
        }

        // row labels and column numbers
        g.setColor(ChartStyle.INK);
        for (int i = 0; i < n; i++) {
            if (cell >= 10) {
                String label = clip(rowLabel(m, i), fm, labelWidth);
                g.drawString(label, pad, top + i * cell + (cell + fm.getAscent()) / 2 - 2);
            }
            if (cell >= 16 || (cell >= 10 && i % 5 == 4)) {
                g.setFont(ChartStyle.SMALL);
                String num = String.valueOf(i + 1);
                FontMetrics sm = g.getFontMetrics();
                g.setColor(ChartStyle.MUTED);
                g.drawString(num, left + i * cell + (cell - sm.stringWidth(num)) / 2, top - 6);
                g.setColor(ChartStyle.INK);
                g.setFont(ChartStyle.LABEL);
            }
        }

        // cells
        for (int i = 0; i < n; i++) {
            for (int j = 0; j < n; j++) {
                int x = left + j * cell;
                int y = top + i * cell;
                if (i == j) {
                    g.setColor(ChartStyle.tint(ChartStyle.of(m.level(i)), 0.55));
                    g.fillRect(x, y, cell, cell);
                    if (text) letter(g, letter(m.level(i)), x, y, cell, ChartStyle.INK);
                    continue;
                }
                DsmModel.Mark mark = m.mark(i, j);
                if (mark == DsmModel.Mark.NONE) continue;
                int inset = Math.max(1, cell / 6);
                if (mark == DsmModel.Mark.LOOP) {
                    g.setColor(ChartStyle.LOOP);
                    g.fillRect(x + 1, y + 1, cell - 2, cell - 2);
                    if (text && m.isSuggestedCut(i, j)) letter(g, "x", x, y, cell, Color.WHITE);
                } else {
                    Color c = ChartStyle.of(m.level(j));
                    if (mark == DsmModel.Mark.USES) {
                        g.setColor(c);
                        g.fillRoundRect(x + inset, y + inset, cell - 2 * inset, cell - 2 * inset, 4, 4);
                    } else {
                        g.setColor(c);
                        g.setStroke(new BasicStroke(1.5f));
                        g.drawRoundRect(x + inset, y + inset, cell - 2 * inset, cell - 2 * inset, 4, 4);
                    }
                }
            }
        }

        // grid (quiet) and loop blocks (strong)
        if (cell >= 6) {
            g.setColor(ChartStyle.GRID);
            g.setStroke(new BasicStroke(1f));
            for (int i = 0; i <= n; i++) {
                g.drawLine(left, top + i * cell, left + n * cell, top + i * cell);
                g.drawLine(left + i * cell, top, left + i * cell, top + n * cell);
            }
        }
        g.setColor(ChartStyle.HIGH);
        g.setStroke(new BasicStroke(2f));
        for (DsmModel.Block b : m.blocks()) {
            int s = b.start() * cell;
            int size = (b.end() - b.start()) * cell;
            g.drawRect(left + s, top + s, size, size);
        }
        if (selected != null) {
            g.setColor(ChartStyle.INK);
            g.setStroke(new BasicStroke(2f));
            g.drawRect(left + selected[1] * cell, top + selected[0] * cell, cell, cell);
        }
        legend(g, m, top + n * cell + 12, left, width);
        return layout;
    }

    private static void legend(Graphics2D g, DsmModel m, int y, int x, int width) {
        g.setStroke(new BasicStroke(1f));
        g.setFont(ChartStyle.LABEL);
        FontMetrics fm = g.getFontMetrics();
        int cx = 12;
        cx = swatch(g, fm, cx, y, ChartStyle.MUTED, true, "row project uses column project (colour = risk of the used one)");
        cx = swatch(g, fm, cx, y, ChartStyle.MUTED, false, "used only by tests");
        swatch(g, fm, cx, y, ChartStyle.LOOP, true, "part of a loop (x = best link to cut)");
        int y2 = y + 20;
        g.setColor(ChartStyle.INK);
        int above = m.marksAboveDiagonal();
        g.drawString("Diagonal = the project itself (L / M / H = its risk level).   "
                + (above == 0 ? "No marks above the diagonal: no loops, the layering is clean."
                : above + " mark(s) above the diagonal: these links create loops."), 12, y2 + 10);
    }

    private static int swatch(Graphics2D g, FontMetrics fm, int x, int y, Color c, boolean filled, String text) {
        g.setColor(c);
        if (filled) g.fillRoundRect(x, y, 11, 11, 3, 3);
        else g.drawRoundRect(x, y, 11, 11, 3, 3);
        g.setColor(ChartStyle.INK);
        g.drawString(text, x + 16, y + 10);
        return x + 16 + fm.stringWidth(text) + 18;
    }

    private static String rowLabel(DsmModel m, int i) {
        return (i + 1) + "  " + m.name(i);
    }

    private static String letter(RiskLevel level) {
        return level.name().substring(0, 1);
    }

    private static void letter(Graphics2D g, String s, int x, int y, int cell, Color c) {
        g.setColor(c);
        g.setFont(cell >= 36 ? ChartStyle.TITLE : ChartStyle.SMALL);
        FontMetrics fm = g.getFontMetrics();
        g.drawString(s, x + (cell - fm.stringWidth(s)) / 2, y + (cell + fm.getAscent()) / 2 - 1);
        g.setFont(ChartStyle.LABEL);
    }

    private static String clip(String s, FontMetrics fm, int width) {
        if (fm.stringWidth(s) <= width) return s;
        while (s.length() > 1 && fm.stringWidth(s + "…") > width) s = s.substring(0, s.length() - 1);
        return s + "…";
    }
}

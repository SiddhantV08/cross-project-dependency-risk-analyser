package com.cpdra.ui.charts;

import com.cpdra.analysis.MonteCarloResult;
import com.cpdra.analysis.RiskReport;
import com.cpdra.model.Project;

import java.awt.BasicStroke;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Paints the Monte Carlo blast-radius result: left, how often k projects were broken in one trial (histogram);
 * right, the projects whose failure costs the most on average ("most critical"). One series each, one blue,
 * values labelled directly.
 */
public final class MonteCarloChart {

    private static final int TOP_PROJECTS = 10;

    private MonteCarloChart() {
    }

    public static void paint(Graphics2D g, RiskReport report, int width, int height) {
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setColor(ChartStyle.SURFACE);
        g.fillRect(0, 0, width, height);
        MonteCarloResult mc = report.getMonteCarlo();
        g.setFont(ChartStyle.LABEL);
        if (mc == null) {
            g.setColor(ChartStyle.MUTED);
            g.drawString("The Monte Carlo simulation is off (trials = 0).", 20, 30);
            return;
        }
        // headline
        g.setColor(ChartStyle.INK);
        g.setFont(ChartStyle.TITLE);
        g.drawString(String.format(java.util.Locale.ROOT, "On average %.1f project(s) go down per period. "
                        + "In %.0f%% of the simulated periods at least one project failed.",
                mc.expectedAffected(), mc.probabilityAnyFailure() * 100), 16, 24);
        g.setFont(ChartStyle.SMALL);
        g.setColor(ChartStyle.MUTED);
        g.drawString(String.format(java.util.Locale.ROOT, "%,d simulated periods. Riskier projects fail more often "
                + "(a score of 100 fails in %.0f%% of periods), and a failure also breaks every project that depends on it.",
                mc.trials(), report.getConfig().getMaxFailureProbability() * 100), 16, 42);

        int split = width / 2;
        histogram(g, mc, 16, 64, split - 32, height - 84);
        ranking(g, report, mc, split + 16, 64, width - split - 32, height - 84);
    }

    private static void histogram(Graphics2D g, MonteCarloResult mc, int x, int y, int w, int h) {
        g.setFont(ChartStyle.TITLE);
        g.setColor(ChartStyle.INK);
        g.drawString("How many projects broke in each simulated period", x, y);
        int[] hist = mc.histogram();
        int last = hist.length - 1;
        while (last > 0 && hist[last] == 0) last--;
        int bins = last + 1;
        double max = 0;
        int tallest = 0;
        for (int i = 0; i < bins; i++) {
            if (hist[i] > max) {
                max = hist[i];
                tallest = i;
            }
        }
        if (max == 0) return;
        int plotTop = y + 22;
        int plotBottom = y + h - 26;
        int plotH = plotBottom - plotTop;
        int left = x + 44;
        int plotW = w - 50;
        double barW = (double) plotW / bins;

        // recessive grid at "nice" percentages; the axis top is rounded up to the next tick
        double maxPct = 100.0 * max / mc.trials();
        double step = niceStep(maxPct / 4);
        double axisTop = Math.ceil(maxPct / step) * step;
        max = axisTop * mc.trials() / 100.0;
        g.setFont(ChartStyle.SMALL);
        FontMetrics fm = g.getFontMetrics();
        for (double t = 0; t <= axisTop + 1e-9; t += step) {
            int gy = (int) Math.round(plotBottom - plotH * t / axisTop);
            g.setColor(ChartStyle.GRID);
            g.drawLine(left, gy, left + plotW, gy);
            g.setColor(ChartStyle.MUTED);
            String label = String.format("%.0f%%", t);
            g.drawString(label, left - 6 - fm.stringWidth(label), gy + 4);
        }
        for (int i = 0; i < bins; i++) {
            int bh = (int) Math.round(plotH * hist[i] / max);
            int bx = (int) (left + i * barW + Math.max(1, barW * 0.15));
            int bw = (int) Math.max(2, barW * 0.7);
            g.setColor(ChartStyle.BAR);
            if (bh > 0) {
                g.fillRoundRect(bx, plotBottom - bh, bw, bh + 4, 4, 4);   // rounded top, square at the baseline
                g.fillRect(bx, plotBottom - Math.min(bh, 4), bw, Math.min(bh, 4));
            }
            if (bins <= 25 || i % 5 == 0) {
                g.setColor(ChartStyle.MUTED);
                String k = String.valueOf(i);
                g.drawString(k, bx + (bw - fm.stringWidth(k)) / 2, plotBottom + 14);
            }
            // direct label only on the tallest bar
            if (i == tallest) {
                g.setColor(ChartStyle.INK);
                String v = String.format("%.0f%%", 100.0 * hist[i] / mc.trials());
                g.drawString(v, bx + (bw - fm.stringWidth(v)) / 2, plotBottom - bh - 4);
            }
        }
        g.setColor(ChartStyle.MUTED);
        g.setStroke(new BasicStroke(1f));
        g.drawLine(left, plotBottom, left + plotW, plotBottom);
        g.drawString("projects broken (0 = nothing broke)   \u00b7   bar height = share of periods", left, plotBottom + 26);
    }

    private static void ranking(Graphics2D g, RiskReport report, MonteCarloResult mc, int x, int y, int w, int h) {
        g.setFont(ChartStyle.TITLE);
        g.setColor(ChartStyle.INK);
        g.drawString("Which failures do the most damage (projects broken per period, on average)", x, y);
        List<Map.Entry<String, Double>> top = new ArrayList<>();
        for (Map.Entry<String, Double> e : mc.expectedImpact().entrySet()) {
            if (top.size() == TOP_PROJECTS) break;
            if (e.getValue() > 0) top.add(e);
        }
        if (top.isEmpty()) {
            g.setFont(ChartStyle.LABEL);
            g.setColor(ChartStyle.MUTED);
            g.drawString("No project ever failed in the simulation (all scores are 0).", x, y + 30);
            return;
        }
        g.setFont(ChartStyle.LABEL);
        FontMetrics fm = g.getFontMetrics();
        int labelW = 0;
        for (Map.Entry<String, Double> e : top) labelW = Math.max(labelW, fm.stringWidth(name(report, e.getKey())));
        labelW = Math.min(labelW, w / 3);
        int rowH = Math.min(28, (h - 30) / top.size());
        double max = top.get(0).getValue();
        int barLeft = x + labelW + 10;
        int barMax = w - labelW - 70;
        for (int i = 0; i < top.size(); i++) {
            Map.Entry<String, Double> e = top.get(i);
            int ry = y + 18 + i * rowH;
            g.setColor(ChartStyle.INK);
            String name = name(report, e.getKey());
            while (name.length() > 1 && fm.stringWidth(name) > labelW) name = name.substring(0, name.length() - 1);
            g.drawString(name, x, ry + rowH / 2 + 4);
            int bw = (int) Math.max(2, barMax * e.getValue() / max);
            g.setColor(i == 0 ? ChartStyle.BAR_HIGHLIGHT : ChartStyle.BAR);
            int bh = Math.max(6, rowH - 10);
            g.fillRoundRect(barLeft, ry + (rowH - bh) / 2, bw, bh, 4, 4);
            g.fillRect(barLeft, ry + (rowH - bh) / 2, Math.min(4, bw), bh);   // square at the baseline
            g.setColor(ChartStyle.INK);
            g.drawString(String.format(java.util.Locale.ROOT, "%.2f", e.getValue()), barLeft + bw + 6, ry + rowH / 2 + 4);
        }
        int ty = y + 18 + top.size() * rowH + 26;
        g.setColor(ChartStyle.INK);
        g.setFont(ChartStyle.TITLE);
        g.drawString("Protect " + name(report, top.get(0).getKey()) + " first.", x, ty);
        g.setFont(ChartStyle.LABEL);
        g.setColor(ChartStyle.MUTED);
        g.drawString("Its failures cause the most damage: good tests, careful reviews and monitoring pay off most there.", x, ty + 18);
    }

    /** 1, 2, 5, 10, 20, 25, 50 ... : the smallest "round" step that is at least {@code raw}. */
    static double niceStep(double raw) {
        double[] steps = {1, 2, 5, 10, 20, 25, 50, 100};
        for (double s : steps) if (s >= raw) return s;
        return 100;
    }

    private static String name(RiskReport report, String key) {
        Project p = report.getGraph().getProject(key);
        return p == null ? key : p.getName();
    }
}

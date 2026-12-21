package com.cpdra.ui.graph;

import com.cpdra.analysis.RiskLevel;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.Shape;
import java.awt.geom.AffineTransform;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Line2D;
import java.awt.geom.Path2D;
import java.awt.geom.Point2D;
import java.awt.geom.RoundRectangle2D;
import java.util.Map;
import java.util.Set;

/**
 * Draws a {@link GraphModel} with Java2D. Used by the interactive panel AND by --render-png (headless),
 * so what the PNG shows is exactly what the window shows.
 *
 * Colours: node fill = risk level (green / amber / red), libraries are grey rounded squares (coloured if
 * vulnerable), loop edges are red, and with a selected node: orange = would break if it broke (blast radius),
 * blue = what it relies on; everything else fades.
 */
public final class GraphRenderer {

    public static final Color LOW = new Color(22, 163, 74);
    public static final Color MEDIUM = new Color(245, 158, 11);
    public static final Color HIGH = new Color(220, 38, 38);
    public static final Color LIBRARY = new Color(148, 163, 184);
    public static final Color EDGE = new Color(100, 116, 139);
    public static final Color CYCLE = new Color(220, 38, 38);
    public static final Color BLAST = new Color(234, 88, 12);
    public static final Color DEPENDS = new Color(37, 99, 235);
    public static final Color SEARCH = new Color(147, 51, 234);

    private GraphRenderer() {
    }

    public static Color colour(RiskLevel level) {
        switch (level) {
            case HIGH: return HIGH;
            case MEDIUM: return MEDIUM;
            default: return LOW;
        }
    }

    /** Node size in world units: bigger for projects many others depend on. */
    public static double radius(GraphModel.Node n) {
        if (n.library) return 9;
        return Math.min(30, 14 + 2.0 * n.blastRadius);
    }

    public static void paint(Graphics2D g, GraphModel model, Map<String, Point2D.Double> pos, ViewState v,
                             int width, int height) {
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, width, height);
        if (model.getNodes().isEmpty()) {
            g.setColor(Color.GRAY);
            g.drawString("Nothing to show yet: open a folder or load a sample.", 20, 30);
            return;
        }
        AffineTransform saved = g.getTransform();
        g.translate(v.tx(), v.ty());
        g.scale(v.scale(), v.scale());

        boolean focus = v.selected() != null;
        Set<String> rippled = rippled(v);
        boolean rippling = v.rippleStep() >= 0;

        // ---- edges (a pair A->B, B->A is drawn as two parallel arrows instead of one line with two heads)
        Set<String> linkSet = new java.util.HashSet<>();
        for (GraphModel.Link l : model.getLinks()) linkSet.add(l.from() + "\u0000" + l.to());
        for (GraphModel.Link l : model.getLinks()) {
            GraphModel.Node a = model.node(l.from());
            GraphModel.Node b = model.node(l.to());
            Point2D.Double p = pos.get(l.from());
            Point2D.Double q = pos.get(l.to());
            if (a == null || b == null || p == null || q == null || !v.visible(a) || !v.visible(b)) continue;
            Color c = l.cycle() ? CYCLE : l.library() ? LIBRARY : EDGE;
            float w = l.cycle() ? 2.6f : 1.3f;
            int alpha = 200;
            if (rippling) {
                boolean on = rippled.contains(l.from()) && rippled.contains(l.to());
                c = on ? BLAST : c;
                alpha = on ? 255 : 40;
            } else if (focus) {
                boolean blastEdge = (v.blast().contains(l.from()) || l.from().equals(v.selected()))
                        && (v.blast().contains(l.to()) || l.to().equals(v.selected())) && !l.library();
                boolean depEdge = (v.dependencies().contains(l.to()) || l.to().equals(v.selected()))
                        && (v.dependencies().contains(l.from()) || l.from().equals(v.selected()));
                if (blastEdge) {
                    c = BLAST;
                    w = 2.4f;
                } else if (depEdge) {
                    c = DEPENDS;
                    w = 2.0f;
                } else {
                    alpha = 35;
                }
            }
            if (l.nonProduction()) alpha = Math.min(alpha, 90);
            g.setColor(new Color(c.getRed(), c.getGreen(), c.getBlue(), alpha));
            g.setStroke(l.nonProduction() ? new BasicStroke(w, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND, 1f,
                    new float[]{5f, 4f}, 0f) : new BasicStroke(w));
            double offset = linkSet.contains(l.to() + "\u0000" + l.from()) ? 5 : 0;
            arrow(g, p, q, radius(a), radius(b), offset);
        }

        // ---- nodes
        Font font = new Font(Font.SANS_SERIF, Font.PLAIN, 12);
        Font bold = font.deriveFont(Font.BOLD);
        for (GraphModel.Node n : model.getNodes().values()) {
            Point2D.Double p = pos.get(n.key);
            if (p == null || !v.visible(n)) continue;
            double r = radius(n);
            boolean faded = rippling ? !rippled.contains(n.key)
                    : focus && !n.key.equals(v.selected()) && !v.blast().contains(n.key) && !v.dependencies().contains(n.key);
            Color fill = n.library ? (n.worst == null ? LIBRARY : colour(n.level)) : colour(n.level);
            if (rippling && rippled.contains(n.key) && !n.key.equals(v.selected())) fill = BLAST;
            if (faded) fill = new Color(fill.getRed(), fill.getGreen(), fill.getBlue(), 50);
            Shape shape = n.library
                    ? new RoundRectangle2D.Double(p.x - r, p.y - r, 2 * r, 2 * r, 6, 6)
                    : new Ellipse2D.Double(p.x - r, p.y - r, 2 * r, 2 * r);
            g.setColor(fill);
            g.fill(shape);
            Color ring = n.key.equals(v.selected()) ? Color.BLACK
                    : !rippling && focus && v.blast().contains(n.key) ? BLAST
                    : !rippling && focus && v.dependencies().contains(n.key) ? DEPENDS
                    : new Color(255, 255, 255, faded ? 60 : 220);
            g.setStroke(new BasicStroke(n.key.equals(v.selected()) ? 3f : 2f));
            g.setColor(ring);
            g.draw(shape);
            if (v.searchHits().contains(n.key)) {
                g.setColor(SEARCH);
                g.setStroke(new BasicStroke(3f));
                g.draw(new Ellipse2D.Double(p.x - r - 6, p.y - r - 6, 2 * r + 12, 2 * r + 12));
            }
            if (!n.library) {
                g.setFont(bold);
                g.setColor(faded ? new Color(255, 255, 255, 90) : Color.WHITE);
                centre(g, String.valueOf(n.score), p.x, p.y + 4);
            }
            g.setFont(n.library ? font.deriveFont(10f) : font);
            g.setColor(faded ? new Color(30, 41, 59, 70) : new Color(30, 41, 59));
            centre(g, n.label, p.x, p.y + r + 14);
        }
        g.setTransform(saved);
        legend(g, v, width, height);
    }

    /** Nodes reached by the ripple so far. */
    private static Set<String> rippled(ViewState v) {
        Set<String> s = new java.util.HashSet<>();
        for (int i = 0; i <= v.rippleStep() && i < v.rippleHops().size(); i++) s.addAll(v.rippleHops().get(i));
        return s;
    }

    /** An arrow between two node borders, shifted sideways by {@code offset} (for two-way pairs). */
    private static void arrow(Graphics2D g, Point2D.Double from, Point2D.Double to, double r1, double r2, double offset) {
        double dx = to.x - from.x;
        double dy = to.y - from.y;
        double len = Math.hypot(dx, dy);
        if (len < r1 + r2 + 2) return;
        double ux = dx / len;
        double uy = dy / len;
        double ox = -uy * offset;   // perpendicular: each direction gets its own side
        double oy = ux * offset;
        double sx = from.x + ux * r1 + ox;
        double sy = from.y + uy * r1 + oy;
        double ex = to.x - ux * (r2 + 2) + ox;
        double ey = to.y - uy * (r2 + 2) + oy;
        g.draw(new Line2D.Double(sx, sy, ex, ey));
        double size = 9;
        Path2D.Double head = new Path2D.Double();
        head.moveTo(ex, ey);
        head.lineTo(ex - ux * size - uy * size * 0.5, ey - uy * size + ux * size * 0.5);
        head.lineTo(ex - ux * size + uy * size * 0.5, ey - uy * size - ux * size * 0.5);
        head.closePath();
        g.fill(head);
    }

    private static void centre(Graphics2D g, String text, double x, double y) {
        FontMetrics fm = g.getFontMetrics();
        g.drawString(text, (float) (x - fm.stringWidth(text) / 2.0), (float) y);
    }

    /** Height of the legend strip at the bottom (the layout is fitted above it). */
    public static final int LEGEND_HEIGHT = 26;

    private static void legend(Graphics2D g, ViewState v, int width, int height) {
        String[] labels = {"Low risk", "Medium", "High", "Library", "Loop edge", "Breaks if selected breaks", "Selected depends on"};
        Color[] colours = {LOW, MEDIUM, HIGH, LIBRARY, CYCLE, BLAST, DEPENDS};
        g.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 11));
        int top = height - LEGEND_HEIGHT;
        g.setColor(new Color(248, 250, 252));
        g.fillRect(0, top, width, LEGEND_HEIGHT);
        g.setColor(new Color(226, 232, 240));
        g.drawLine(0, top, width, top);
        FontMetrics fm = g.getFontMetrics();
        int x = 12;
        int y = top + 17;
        for (int i = 0; i < labels.length; i++) {
            g.setColor(colours[i]);
            if (i >= 4) {
                g.setStroke(new BasicStroke(3f));
                g.drawLine(x, y - 4, x + 14, y - 4);
            } else if (i == 3) {
                g.fillRoundRect(x + 1, y - 10, 11, 11, 3, 3);
            } else {
                g.fillOval(x, y - 10, 12, 12);
            }
            g.setColor(new Color(30, 41, 59));
            g.drawString(labels[i], x + 20, y);
            x += 20 + fm.stringWidth(labels[i]) + 18;
        }
        if (v.scale() != 1) g.drawString(String.format(java.util.Locale.ROOT, "zoom %.0f%%", v.scale() * 100), x + 10, y);
    }

    /** Scale and offset that fit the whole layout into a w×h area with a margin. */
    public static double[] fit(Map<String, Point2D.Double> pos, int w, int h) {
        if (pos.isEmpty() || w <= 0 || h <= 0) return new double[]{1, 0, 0};
        double minX = Double.MAX_VALUE, minY = Double.MAX_VALUE, maxX = -Double.MAX_VALUE, maxY = -Double.MAX_VALUE;
        for (Point2D.Double p : pos.values()) {
            minX = Math.min(minX, p.x);
            minY = Math.min(minY, p.y);
            maxX = Math.max(maxX, p.x);
            maxY = Math.max(maxY, p.y);
        }
        double margin = 60;
        h -= LEGEND_HEIGHT;
        double s = Math.min((w - 2 * margin) / Math.max(1, maxX - minX), (h - 2 * margin) / Math.max(1, maxY - minY));
        s = Math.max(0.2, Math.min(2.0, s));
        double tx = (w - s * (minX + maxX)) / 2;
        double ty = (h - s * (minY + maxY)) / 2;
        return new double[]{s, tx, ty};
    }
}

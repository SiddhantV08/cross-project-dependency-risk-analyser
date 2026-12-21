package com.cpdra.ui;

import com.cpdra.analysis.ProjectScore;
import com.cpdra.analysis.RiskLevel;
import com.cpdra.analysis.RiskReport;
import com.cpdra.graph.DependencyGraph;
import com.cpdra.model.Dependency;
import com.cpdra.model.Project;

import javax.swing.JPanel;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Point;
import java.awt.RenderingHints;
import java.awt.event.MouseEvent;
import java.awt.geom.Line2D;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Draws the dependency graph.
 * Projects sit on an inner circle, coloured by risk level.
 * Third-party libraries (optional) sit on an outer circle in grey.
 * Red arrows are part of a circular dependency.
 *
 * OOM concepts: inheritance from JPanel, overriding paintComponent and getToolTipText.
 */
class GraphPanel extends JPanel {

    private static final int NODE = 46;

    private RiskReport report;
    private boolean showLibraries = false;
    private final Map<String, Point> positions = new LinkedHashMap<>();
    // Cached per report/size: version 1 recomputed the layout AND the cycle search on every repaint.
    private Set<String> cycleEdges = java.util.Collections.emptySet();
    private int layoutWidth = -1;
    private int layoutHeight = -1;
    private boolean layoutLibraries;

    GraphPanel() {
        setBackground(Color.WHITE);
        setPreferredSize(new Dimension(800, 560));
        setToolTipText(""); // turns tooltips on
    }

    void setReport(RiskReport report) {
        this.report = report;
        this.cycleEdges = report == null ? java.util.Collections.emptySet() : report.getGraph().getCycleEdges();
        this.layoutWidth = -1; // force a new layout
        repaint();
    }

    void setShowLibraries(boolean show) {
        this.showLibraries = show;
        repaint();
    }

    @Override
    protected void paintComponent(Graphics g) {
        super.paintComponent(g);
        Graphics2D g2 = (Graphics2D) g;
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);

        if (report == null || report.getGraph().getProjects().isEmpty()) {
            g2.setColor(Color.GRAY);
            g2.drawString("Open a folder of projects to see the graph.", 30, 40);
            return;
        }
        DependencyGraph graph = report.getGraph();
        if (layoutWidth != getWidth() || layoutHeight != getHeight() || layoutLibraries != showLibraries) {
            layoutNodes(graph);
            layoutWidth = getWidth();
            layoutHeight = getHeight();
            layoutLibraries = showLibraries;
        }

        // Project names first, so arrows stay visible on top of them
        g2.setFont(getFont().deriveFont(Font.BOLD, 12f));
        FontMetrics labelMetrics = g2.getFontMetrics();
        for (Project p : graph.getProjects()) {
            Point pt = positions.get(p.getKey());
            int labelWidth = labelMetrics.stringWidth(p.getName());
            g2.setColor(new Color(241, 245, 249));
            g2.fillRoundRect(pt.x - labelWidth / 2 - 4, pt.y + NODE / 2 + 4, labelWidth + 8, labelMetrics.getHeight(), 6, 6);
            g2.setColor(UiColors.HEADER);
            g2.drawString(p.getName(), pt.x - labelWidth / 2, pt.y + NODE / 2 + 4 + labelMetrics.getAscent());
        }

        // Edges next, then nodes on top
        for (Project p : graph.getProjects()) {
            Point from = positions.get(p.getKey());
            for (Dependency d : p.getDependencies()) {
                Point to = positions.get(d.getKey());
                if (to == null) continue;
                boolean inCycle = cycleEdges.contains(p.getKey() + "->" + d.getKey());
                boolean internal = graph.isInternal(d.getKey());
                g2.setColor(inCycle ? UiColors.HIGH : (internal ? UiColors.EDGE : new Color(203, 213, 225)));
                g2.setStroke(new BasicStroke(inCycle ? 3f : (internal ? 1.8f : 1f)));
                // If B also points back to A, shift both arrows sideways so they don't sit on top of each other
                boolean twoWay = internal && graph.getInternalDependencies(d.getKey()).contains(p.getKey());
                drawArrow(g2, from, to, internal, twoWay ? 7 : 0);
            }
        }

        // Library nodes
        g2.setFont(getFont().deriveFont(11f));
        for (Map.Entry<String, Point> e : positions.entrySet()) {
            if (graph.isInternal(e.getKey())) continue;
            Point pt = e.getValue();
            g2.setColor(UiColors.LIBRARY);
            g2.fillRoundRect(pt.x - 6, pt.y - 6, 12, 12, 4, 4);
            g2.setColor(new Color(71, 85, 105));
            String label = e.getKey().substring(e.getKey().indexOf(':') + 1);
            g2.drawString(label, pt.x + 9, pt.y + 4);
        }

        // Project nodes
        for (Project p : graph.getProjects()) {
            Point pt = positions.get(p.getKey());
            ProjectScore score = report.getScoreFor(p.getKey());
            RiskLevel level = score == null ? RiskLevel.LOW : score.getLevel();
            g2.setColor(UiColors.of(level));
            g2.fillOval(pt.x - NODE / 2, pt.y - NODE / 2, NODE, NODE);
            g2.setColor(Color.WHITE);
            g2.setStroke(new BasicStroke(3f));
            g2.drawOval(pt.x - NODE / 2, pt.y - NODE / 2, NODE, NODE);

            g2.setFont(getFont().deriveFont(Font.BOLD, 13f));
            String s = String.valueOf(score == null ? 0 : score.getScore());
            FontMetrics fm = g2.getFontMetrics();
            g2.drawString(s, pt.x - fm.stringWidth(s) / 2, pt.y + 5);
        }

        drawLegend(g2);
    }

    /** Projects on an inner circle, libraries on an outer circle. */
    private void layoutNodes(DependencyGraph graph) {
        positions.clear();
        int cx = getWidth() / 2;
        int cy = getHeight() / 2;
        int size = Math.min(getWidth(), getHeight());
        List<Project> projects = new ArrayList<>(graph.getProjects());

        int inner = showLibraries ? (int) (size * 0.24) : (int) (size * 0.34);
        if (projects.size() == 1) inner = 0;
        for (int i = 0; i < projects.size(); i++) {
            double angle = -Math.PI / 2 + 2 * Math.PI * i / projects.size();
            positions.put(projects.get(i).getKey(),
                    new Point(cx + (int) (inner * Math.cos(angle)), cy + (int) (inner * Math.sin(angle))));
        }

        if (showLibraries) {
            Set<String> libs = new LinkedHashSet<>();
            for (String key : graph.getAllUsedKeys()) {
                if (!graph.isInternal(key)) libs.add(key);
            }
            int outer = (int) (size * 0.43);
            int i = 0;
            for (String lib : libs) {
                double angle = -Math.PI / 2 + 2 * Math.PI * (i + 0.5) / libs.size();
                positions.put(lib, new Point(cx + (int) (outer * Math.cos(angle)), cy + (int) (outer * Math.sin(angle))));
                i++;
            }
        }
    }

    private void drawArrow(Graphics2D g2, Point from, Point to, boolean toProject, double sideShift) {
        double dx = to.x - from.x;
        double dy = to.y - from.y;
        double len = Math.hypot(dx, dy);
        if (len < 1) return;
        double ux = dx / len;
        double uy = dy / len;
        double sx = -uy * sideShift; // perpendicular shift
        double sy = ux * sideShift;
        double startGap = NODE / 2.0;
        double endGap = toProject ? NODE / 2.0 + 2 : 8;
        double x1 = from.x + ux * startGap + sx;
        double y1 = from.y + uy * startGap + sy;
        double x2 = to.x - ux * endGap + sx;
        double y2 = to.y - uy * endGap + sy;
        g2.draw(new Line2D.Double(x1, y1, x2, y2));

        double head = 10;
        double ax = x2 - ux * head;
        double ay = y2 - uy * head;
        int[] xs = {(int) x2, (int) (ax - uy * head / 2), (int) (ax + uy * head / 2)};
        int[] ys = {(int) y2, (int) (ay + ux * head / 2), (int) (ay - ux * head / 2)};
        g2.fillPolygon(xs, ys, 3);
    }

    private void drawLegend(Graphics2D g2) {
        int x = 14;
        int y = 18;
        g2.setFont(getFont().deriveFont(12f));
        Object[][] items = {
                {UiColors.LOW, "Low risk"}, {UiColors.MEDIUM, "Medium risk"},
                {UiColors.HIGH, "High risk"}, {UiColors.LIBRARY, "Library"}
        };
        for (Object[] item : items) {
            g2.setColor((Color) item[0]);
            g2.fillOval(x, y - 10, 12, 12);
            g2.setColor(UiColors.HEADER);
            g2.drawString((String) item[1], x + 18, y);
            y += 20;
        }
        g2.setColor(UiColors.HIGH);
        g2.setStroke(new BasicStroke(3f));
        g2.drawLine(x, y - 4, x + 12, y - 4);
        g2.setColor(UiColors.HEADER);
        g2.drawString("Circular dependency", x + 18, y);
    }

    @Override
    public String getToolTipText(MouseEvent event) {
        if (report == null) return null;
        for (Map.Entry<String, Point> e : positions.entrySet()) {
            if (e.getValue().distance(event.getPoint()) < NODE / 2.0) {
                ProjectScore s = report.getScoreFor(e.getKey());
                if (s == null) {
                    return e.getKey() + " - used by " + report.getGraph().getDirectDependents(e.getKey()).size() + " project(s)";
                }
                return "<html><b>" + s.getProject().getName() + "</b><br>" + e.getKey()
                        + "<br>Score: " + s.getScore() + " (" + s.getLevel() + ")"
                        + "<br>Findings: " + s.getFindings().size()
                        + "<br>Affected if it breaks: " + s.getAffectedProjects() + "</html>";
            }
        }
        return null;
    }
}

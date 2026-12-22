package com.cpdra.ui;

import com.cpdra.analysis.RiskReport;
import com.cpdra.ui.charts.DsmModel;
import com.cpdra.ui.charts.DsmRenderer;

import javax.swing.BorderFactory;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;

/**
 * The Dependency Structure Matrix tab. Painting is done by {@link DsmRenderer} (also used for PNG export);
 * this class only adds the mouse: click a cell to see what it means.
 */
class DsmPanel extends JPanel {

    private final Matrix matrix = new Matrix();
    private final javax.swing.JEditorPane guide = new javax.swing.JEditorPane("text/html", "");
    private final JLabel details = new JLabel(" Point at or click a cell to read it in words.");

    DsmPanel() {
        super(new BorderLayout());
        details.setBorder(BorderFactory.createEmptyBorder(8, 10, 8, 10));
        details.setFont(details.getFont().deriveFont(java.awt.Font.BOLD, 13f));
        add(new JScrollPane(matrix), BorderLayout.CENTER);
        add(details, BorderLayout.SOUTH);
        guide.setEditable(false);
        guide.setBorder(BorderFactory.createEmptyBorder(6, 12, 6, 12));
        JScrollPane side = new JScrollPane(guide);
        side.setPreferredSize(new Dimension(380, 100));
        side.setBorder(BorderFactory.createMatteBorder(0, 1, 0, 0, new java.awt.Color(0xC8D6E8)));
        add(side, BorderLayout.EAST);
    }

    void setReport(RiskReport report) {
        matrix.model = report == null ? null : new DsmModel(report);
        guide.setText(guideHtml(matrix.model));
        guide.setCaretPosition(0);
        matrix.selected = null;
        matrix.revalidate();
        matrix.repaint();
    }

    /** "How to read this grid", with an example sentence taken from the loaded projects. */
    static String guideHtml(DsmModel m) {
        StringBuilder h = new StringBuilder("<html><body style='font-family:sans-serif;font-size:11px'>");
        h.append("<h3 style='margin-top:4px'>How to read this grid</h3>");
        h.append("<p>Every project appears twice: once as a <b>row</b> (left) and once as a <b>column</b> (top), "
                + "in the same order and with the same number.</p>");
        h.append("<p>A coloured square in row <b>A</b> and column <b>B</b> means "
                + "<b>&ldquo;A uses B&rdquo;</b>. An empty square means A does not use B.</p>");
        if (m != null) {
            String example = null;
            int links = 0;
            for (int i = 0; i < m.size(); i++) {
                for (int j = 0; j < m.size(); j++) {
                    if (i != j && m.mark(i, j) != DsmModel.Mark.NONE) {
                        links++;
                        if (example == null) {
                            example = "Row " + (i + 1) + " (" + esc(m.name(i)) + "), column " + (j + 1) + " ("
                                    + esc(m.name(j)) + ") is filled, so <b>" + esc(m.name(i)) + " uses " + esc(m.name(j)) + "</b>.";
                        }
                    }
                }
            }
            if (example != null) h.append("<p style='background:#eef4fb;padding:4px'><b>Example from your projects:</b> ").append(example).append("</p>");
            h.append("<p><b>Here:</b> ").append(m.size()).append(" project(s), ").append(links).append(" link(s) between them, ")
             .append(m.blocks().size()).append(" loop(s).</p>");
        }
        h.append("<h3>Why the diagonal matters</h3>");
        h.append("<p>The order is chosen so that every project comes <i>after</i> the projects it uses. "
                + "Then all marks sit <b>below</b> the diagonal. A mark <b>above</b> the diagonal means two projects "
                + "need each other: a <b>loop</b>. Loops are framed in red, and the dark square marked <b>x</b> is "
                + "the link the app suggests cutting.</p>");
        h.append("<h3>Why a grid and not just the map?</h3>");
        h.append("<p>With 5 projects the map is easier. With 100 projects the map turns into spaghetti, "
                + "but the grid stays tidy: loops still show up as red blocks. Architects call it a "
                + "<i>Dependency Structure Matrix (DSM)</i>.</p>");
        return h.append("</body></html>").toString();
    }

    private static String esc(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    /** The drawing surface; grows with the number of projects so the scroll pane can scroll. */
    private final class Matrix extends JPanel {
        DsmModel model;
        int[] selected;
        DsmRenderer.Layout layout;

        Matrix() {
            setToolTipText("");   // turns tooltips on; the text comes from getToolTipText(MouseEvent)
            addMouseListener(new MouseAdapter() {
                @Override
                public void mouseClicked(MouseEvent e) {
                    if (layout == null || model == null) return;
                    int[] cell = layout.cellAt(e.getX(), e.getY());
                    selected = cell;
                    details.setText(cell == null ? " " : " " + model.describe(cell[0], cell[1]));
                    repaint();
                }
            });
        }

        @Override
        public String getToolTipText(MouseEvent e) {
            if (layout == null || model == null) return null;
            int[] cell = layout.cellAt(e.getX(), e.getY());
            return cell == null ? null : model.describe(cell[0], cell[1]);
        }

        @Override
        public Dimension getPreferredSize() {
            if (model == null) return new Dimension(400, 300);
            return DsmRenderer.preferredSize(model, (Graphics2D) new java.awt.image.BufferedImage(1, 1,
                    java.awt.image.BufferedImage.TYPE_INT_RGB).getGraphics());
        }

        @Override
        protected void paintComponent(Graphics g) {
            super.paintComponent(g);
            if (model == null) return;
            layout = DsmRenderer.paint((Graphics2D) g, model, getWidth(), getHeight(), selected);
        }
    }
}

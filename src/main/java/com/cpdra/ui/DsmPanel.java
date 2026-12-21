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
    private final JLabel details = new JLabel(" Click a cell: row uses column. Loops sit in red frames on the diagonal.");

    DsmPanel() {
        super(new BorderLayout());
        details.setBorder(BorderFactory.createEmptyBorder(6, 8, 6, 8));
        add(new JScrollPane(matrix), BorderLayout.CENTER);
        add(details, BorderLayout.SOUTH);
    }

    void setReport(RiskReport report) {
        matrix.model = report == null ? null : new DsmModel(report);
        matrix.selected = null;
        matrix.revalidate();
        matrix.repaint();
    }

    /** The drawing surface; grows with the number of projects so the scroll pane can scroll. */
    private final class Matrix extends JPanel {
        DsmModel model;
        int[] selected;
        DsmRenderer.Layout layout;

        Matrix() {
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

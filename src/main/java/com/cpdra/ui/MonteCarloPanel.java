package com.cpdra.ui;

import com.cpdra.analysis.RiskReport;
import com.cpdra.ui.charts.MonteCarloChart;

import javax.swing.JPanel;
import java.awt.Graphics;
import java.awt.Graphics2D;

/** The Monte Carlo blast radius tab: draws {@link MonteCarloChart} at the panel's size. */
class MonteCarloPanel extends JPanel {

    private RiskReport report;

    void setReport(RiskReport report) {
        this.report = report;
        repaint();
    }

    @Override
    protected void paintComponent(Graphics g) {
        super.paintComponent(g);
        if (report != null) MonteCarloChart.paint((Graphics2D) g, report, getWidth(), getHeight());
    }
}

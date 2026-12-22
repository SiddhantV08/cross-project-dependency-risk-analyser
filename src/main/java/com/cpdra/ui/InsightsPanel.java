package com.cpdra.ui;

import com.cpdra.analysis.Insights;
import com.cpdra.analysis.RiskReport;

import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.SwingWorker;
import java.awt.BorderLayout;
import java.awt.Font;
import java.util.List;
import java.util.Map;

/**
 * Informational insights (not scored): outdated libraries, copyleft licenses, hidden change coupling.
 * Computed in the background after each analysis because reading git history can take a moment.
 */
class InsightsPanel extends JPanel {

    private final JTextArea text = new JTextArea();
    private SwingWorker<Map<String, Object>, Void> running;

    InsightsPanel() {
        super(new BorderLayout());
        text.setEditable(false);
        text.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 13));
        add(new JScrollPane(text), BorderLayout.CENTER);
    }

    void setReport(RiskReport report) {
        if (running != null) running.cancel(true);
        if (report == null) {
            text.setText("");
            return;
        }
        text.setText("Computing insights (versions, licenses, git history) ...");
        running = new SwingWorker<>() {
            @Override
            protected Map<String, Object> doInBackground() {
                return Insights.compute(report, 2000);
            }

            @Override
            protected void done() {
                if (isCancelled()) return;
                try {
                    text.setText(gates(report) + format(get()));
                } catch (Exception e) {
                    text.setText("Could not compute insights: " + e);
                }
                text.setCaretPosition(0);
            }
        };
        running.execute();
    }

    /** Policy gate results first: they are what decides pass/fail. */
    static String gates(RiskReport report) {
        if (report.getPolicyGates().isEmpty()) return "";
        StringBuilder t = new StringBuilder("POLICY GATES (from .cpdra-policy.json)\n");
        for (Map<String, Object> g : report.getPolicyGates()) {
            t.append(Boolean.TRUE.equals(g.get("passed")) ? "  PASS  " : "  FAIL  ").append(g.get("gate"))
             .append(" - ").append(g.get("detail")).append('\n');
        }
        return t.append('\n').toString();
    }

    @SuppressWarnings("unchecked")
    static String format(Map<String, Object> in) {
        StringBuilder t = new StringBuilder("These are informational and do not change any score.\n\n");
        t.append("OUTDATED LIBRARIES (newest stable release from maven-metadata.xml; turn on Online for Maven Central)\n");
        List<Map<String, Object>> st = (List<Map<String, Object>>) in.get("staleness");
        if (st.isEmpty()) t.append("  none found, or no version lists available\n");
        for (Map<String, Object> x : st) {
            t.append(String.format("  %-6s %s uses %s %s -> newest %s (%s major behind, %s newer releases)%n",
                    x.get("kind"), x.get("project"), x.get("library"), x.get("current"), x.get("latest"),
                    x.get("majorsBehind"), x.get("newerReleases")));
        }
        t.append("\nCOPYLEFT LICENSES (GPL/AGPL in production dependencies)\n");
        List<Map<String, Object>> lic = (List<Map<String, Object>>) in.get("copyleftLicenses");
        if (lic.isEmpty()) t.append("  none found\n");
        for (Map<String, Object> l : lic) {
            t.append("  ").append(l.get("project")).append(" ships ").append(l.get("library")).append(" (")
             .append(l.get("license")).append(")\n");
        }
        t.append("\nHIDDEN CHANGE COUPLING (git history: changed together, no declared dependency)\n");
        List<Map<String, Object>> cc = (List<Map<String, Object>>) in.get("changeCoupling");
        if (cc.isEmpty()) t.append("  none found, or the folder is not a git repository\n");
        for (Map<String, Object> c : cc) {
            t.append("  ").append(String.join(" + ", (List<String>) c.get("projects"))).append(": ")
             .append(c.get("changedTogether")).append(" commits together\n");
        }
        return t.toString();
    }
}

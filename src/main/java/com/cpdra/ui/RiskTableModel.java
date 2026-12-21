package com.cpdra.ui;

import com.cpdra.analysis.ProjectScore;
import com.cpdra.analysis.RiskReport;
import com.cpdra.risk.RiskFinding;

import javax.swing.table.AbstractTableModel;
import java.util.ArrayList;
import java.util.List;

/** Feeds the "Risks" table: one row per finding. */
class RiskTableModel extends AbstractTableModel {

    private static final String[] COLUMNS = {"Severity", "Project", "Rule", "Problem", "Suggested fix"};

    private List<RiskFinding> rows = new ArrayList<>();
    private RiskReport report;

    void setReport(RiskReport report) {
        this.report = report;
        rows = report == null ? new ArrayList<>() : report.getFindings();
        fireTableDataChanged();
    }

    RiskFinding getRow(int index) {
        return index >= 0 && index < rows.size() ? rows.get(index) : null;
    }

    @Override
    public int getRowCount() {
        return rows.size();
    }

    @Override
    public int getColumnCount() {
        return COLUMNS.length;
    }

    @Override
    public String getColumnName(int column) {
        return COLUMNS[column];
    }

    @Override
    public Object getValueAt(int row, int column) {
        RiskFinding f = rows.get(row);
        switch (column) {
            case 0: return f.getSeverity().name();
            case 1:
                if (f.getProjectKey() == null) return "(all projects)";
                ProjectScore s = report.getScoreFor(f.getProjectKey());
                return s == null ? f.getProjectKey() : s.getProject().getName();
            case 2: return f.getRuleName();
            case 3: return f.getProblem();
            default: return f.getFix();
        }
    }
}

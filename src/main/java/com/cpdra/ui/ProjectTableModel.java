package com.cpdra.ui;

import com.cpdra.analysis.ProjectScore;
import com.cpdra.analysis.RiskReport;

import javax.swing.table.AbstractTableModel;
import java.util.ArrayList;
import java.util.List;

/** Feeds the "Projects" table. Extends Swing's AbstractTableModel (inheritance). */
class ProjectTableModel extends AbstractTableModel {

    private static final String[] COLUMNS = {
            "Project", "groupId:artifactId", "Version", "Dependencies", "Affected if it breaks", "Score", "Level"
    };

    private List<ProjectScore> rows = new ArrayList<>();

    void setReport(RiskReport report) {
        rows = report == null ? new ArrayList<>() : report.getScores();
        fireTableDataChanged();
    }

    ProjectScore getRow(int index) {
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
    public Class<?> getColumnClass(int column) {
        return (column == 3 || column == 4 || column == 5) ? Integer.class : String.class;
    }

    @Override
    public Object getValueAt(int row, int column) {
        ProjectScore s = rows.get(row);
        switch (column) {
            case 0: return s.getProject().getName();
            case 1: return s.getProject().getKey();
            case 2: return s.getProject().getVersion() == null ? "?" : s.getProject().getVersion().getText();
            case 3: return s.getProject().getDependencies().size();
            case 4: return s.getAffectedProjects();
            case 5: return s.getScore();
            default: return s.getLevel().name();
        }
    }
}

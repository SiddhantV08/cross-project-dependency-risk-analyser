package com.cpdra.ui;

import com.cpdra.analysis.RiskReport;
import com.cpdra.model.Dependency;
import com.cpdra.model.Project;
import com.cpdra.resolve.DependencyResolution;
import com.cpdra.resolve.ResolvedDependency;
import com.cpdra.risk.RiskFinding;
import com.cpdra.sim.AutoFix;
import com.cpdra.sim.Commands;
import com.cpdra.sim.FixPlanner;
import com.cpdra.sim.PatchGenerator;
import com.cpdra.sim.SimulationDelta;
import com.cpdra.sim.WhatIfCommand;
import com.cpdra.sim.WhatIfSimulator;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JFileChooser;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JTable;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.SwingWorker;
import javax.swing.table.DefaultTableModel;
import java.awt.BorderLayout;
import java.awt.Font;
import java.awt.FlowLayout;
import java.awt.GridLayout;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;
import java.util.function.Supplier;

/**
 * The what-if simulator tab. Pick a virtual change (upgrade a library, remove a dependency, cut an edge,
 * change a parent version), see every score recompute, undo/redo, and try the ranked fix plan.
 * Nothing on disk changes; "Save patches..." writes .patch files you can review and apply yourself.
 *
 * Heavy work (re-analysis, planning) runs in a SwingWorker; results are applied on the EDT.
 */
class WhatIfPanel extends JPanel {

    private static final String UPGRADE = "Upgrade library";
    private static final String REMOVE = "Remove dependency";
    private static final String CUT = "Cut project dependency";
    private static final String PARENT = "Change parent version";

    private final JComboBox<String> action = new JComboBox<>(new String[]{UPGRADE, REMOVE, CUT, PARENT});
    private final JComboBox<String> project = new JComboBox<>();
    private final JComboBox<String> target = new JComboBox<>();
    private final JTextField version = new JTextField(10);
    private final JButton apply = new JButton("Apply");
    private final JButton undo = new JButton("Undo");
    private final JButton redo = new JButton("Redo");
    private final JButton reset = new JButton("Reset");
    private final JButton plan = new JButton("Compute fix plan");
    private final JButton tryAction = new JButton("Try selected action");
    private final JButton applyAll = new JButton("Apply whole plan");
    private final JButton patches = new JButton("Save patches...");
    private final JLabel headline = new JLabel(" ");
    private final DefaultTableModel planModel = readOnly("#", "Action", "Effort", "Risk removed", "Overall after", "Resolves");
    private final DefaultTableModel deltaModel = readOnly("Project", "Before", "After", "Change");
    private final JTable planTable = new JTable(planModel);
    private final JTextArea changes = new JTextArea();

    private WhatIfSimulator sim;
    private List<FixPlanner.FixAction> currentPlan = List.of();
    private final List<String> keys = new ArrayList<>();

    WhatIfPanel() {
        super(new BorderLayout());
        JPanel controls = new JPanel(new FlowLayout(FlowLayout.LEFT));
        controls.add(action);
        controls.add(new JLabel("in"));
        controls.add(project);
        controls.add(target);
        target.setEditable(true);
        controls.add(new JLabel("version"));
        controls.add(version);
        controls.add(apply);
        controls.add(undo);
        controls.add(redo);
        controls.add(reset);
        headline.setFont(headline.getFont().deriveFont(Font.BOLD, 14f));
        headline.setBorder(BorderFactory.createEmptyBorder(4, 8, 4, 8));
        JPanel north = new JPanel(new GridLayout(2, 1));
        north.add(controls);
        north.add(headline);
        add(north, BorderLayout.NORTH);

        JPanel planPanel = new JPanel(new BorderLayout());
        JPanel planButtons = new JPanel(new FlowLayout(FlowLayout.LEFT));
        planButtons.add(plan);
        planButtons.add(tryAction);
        planButtons.add(applyAll);
        planButtons.add(patches);
        planButtons.add(new JLabel("  ranked by risk removed per unit of effort; every number is simulated"));
        planPanel.add(planButtons, BorderLayout.NORTH);
        planPanel.add(new JScrollPane(planTable), BorderLayout.CENTER);
        planTable.getColumnModel().getColumn(0).setMaxWidth(40);
        planTable.getColumnModel().getColumn(1).setPreferredWidth(420);

        changes.setEditable(false);
        changes.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12));
        JSplitPane bottom = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, new JScrollPane(new JTable(deltaModel)),
                new JScrollPane(changes));
        bottom.setResizeWeight(0.4);
        JSplitPane split = new JSplitPane(JSplitPane.VERTICAL_SPLIT, planPanel, bottom);
        split.setResizeWeight(0.45);
        add(split, BorderLayout.CENTER);

        action.addActionListener(e -> fillTargets());
        project.addActionListener(e -> fillTargets());
        apply.addActionListener(e -> applyManual());
        undo.addActionListener(e -> { sim.undo(); refresh(); });
        redo.addActionListener(e -> { sim.redo(); refresh(); });
        reset.addActionListener(e -> { sim.reset(); currentPlan = List.of(); planModel.setRowCount(0); refresh(); });
        plan.addActionListener(e -> computePlan());
        tryAction.addActionListener(e -> {
            int row = planTable.getSelectedRow();
            if (row >= 0 && row < currentPlan.size()) run(currentPlan.get(row).command());
        });
        applyAll.addActionListener(e -> applyWholePlan());
        patches.addActionListener(e -> savePatches());
        setReport(null);
    }

    void setReport(RiskReport report) {
        sim = report == null ? null : new WhatIfSimulator(report);
        currentPlan = List.of();
        planModel.setRowCount(0);
        keys.clear();
        project.removeAllItems();
        if (report != null) {
            for (Project p : report.getGraph().getProjects()) {
                keys.add(p.getKey());
                project.addItem(p.getName());
            }
        }
        fillTargets();
        refresh();
    }

    // ------------------------------------------------------------------ actions

    private void fillTargets() {
        target.removeAllItems();
        if (sim == null) return;
        String a = (String) action.getSelectedItem();
        Project p = selectedProject();
        project.setEnabled(!UPGRADE.equals(a));
        target.setEnabled(!PARENT.equals(a));
        version.setEnabled(UPGRADE.equals(a) || PARENT.equals(a));
        TreeSet<String> items = new TreeSet<>();
        if (UPGRADE.equals(a)) {
            for (DependencyResolution r : sim.current().getWorkspace().getResolutions().values()) {
                for (ResolvedDependency d : r.getDependencies()) {
                    if (!sim.current().getGraph().isInternal(d.key())) items.add(d.key());
                }
            }
            for (Project q : sim.current().getGraph().getProjects()) {
                for (Dependency d : q.getDependencies()) if (!sim.current().getGraph().isInternal(d.getKey())) items.add(d.getKey());
            }
        } else if (p != null && !PARENT.equals(a)) {
            for (Dependency d : p.getDependencies()) {
                boolean internal = sim.current().getGraph().isInternal(d.getKey());
                if (CUT.equals(a) == internal) items.add(d.getKey());
            }
        }
        for (String s : items) target.addItem(s);
        if (PARENT.equals(a) && p != null && p.getParentKey() != null) version.setText(p.getParentVersion());
    }

    private Project selectedProject() {
        int i = project.getSelectedIndex();
        return sim == null || i < 0 || i >= keys.size() ? null : sim.current().getGraph().getProject(keys.get(i));
    }

    private void applyManual() {
        String a = (String) action.getSelectedItem();
        Project p = selectedProject();
        String t = target.getSelectedItem() == null ? "" : target.getSelectedItem().toString().trim();
        String v = version.getText().trim();
        WhatIfCommand c;
        if (UPGRADE.equals(a)) {
            if (t.isEmpty() || v.isEmpty()) {
                message("Pick a library and type the version to move to.");
                return;
            }
            c = new Commands.BumpLibrary(t, v, false);
        } else if (p == null) {
            return;
        } else if (REMOVE.equals(a)) {
            c = new Commands.RemoveDependency(p.getKey(), t);
        } else if (CUT.equals(a)) {
            c = new Commands.CutEdge(p.getKey(), t);
        } else {
            if (v.isEmpty()) return;
            c = new Commands.ChangeParentVersion(p.getKey(), v);
        }
        run(c);
    }

    private void run(WhatIfCommand c) {
        background(() -> sim.execute(c), step -> {
            if (step == null) message("\"" + c.describe() + "\" changes nothing in this workspace.");
            refresh();
        });
    }

    private void computePlan() {
        background(() -> new FixPlanner(sim).plan(20), list -> {
            currentPlan = list;
            planModel.setRowCount(0);
            int n = 1;
            for (FixPlanner.FixAction f : list) {
                planModel.addRow(new Object[]{n++, f.command().describe(), f.effort(), f.riskRemoved(),
                        f.delta().getOverallAfter(), f.delta().getResolved().size() + " finding(s)"});
            }
            if (list.isEmpty()) message("Nothing left that an automatic fix can improve.");
        });
    }

    private void applyWholePlan() {
        background(() -> {
            // the simulator is only touched by one thread at a time: buttons are disabled while this runs
            AutoFix.Result r = AutoFix.run(sim.current(), 15);
            for (FixPlanner.FixAction a : r.applied()) sim.execute(a.command());
            return r;
        }, r -> {
            currentPlan = List.of();
            planModel.setRowCount(0);
            refresh();
        });
    }

    private void savePatches() {
        if (sim == null || !sim.canUndo()) {
            message("Apply some changes first (or the whole plan); patches are made from the applied changes.");
            return;
        }
        JFileChooser chooser = new JFileChooser();
        chooser.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
        chooser.setDialogTitle("Folder for the .patch files (your poms are never changed)");
        if (chooser.showSaveDialog(this) != JFileChooser.APPROVE_OPTION) return;
        Path dir = chooser.getSelectedFile().toPath();
        background(() -> {
            try {
                return PatchGenerator.write(sim.getBaseline().getWorkspace(), sim.allEdits(), dir);
            } catch (java.io.IOException e) {
                throw new IllegalStateException(e.getMessage(), e);
            }
        }, files -> message(files.isEmpty() ? "Nothing to patch (the changes only touch poms outside the folder)."
                : "Wrote " + files.size() + " file(s) to " + dir + ".\nApply with: git apply all-fixes.patch"));
    }

    // ------------------------------------------------------------------ display

    private void refresh() {
        boolean ready = sim != null;
        for (JButton b : new JButton[]{apply, reset, plan, applyAll}) b.setEnabled(ready);
        undo.setEnabled(ready && sim.canUndo());
        redo.setEnabled(ready && sim.canRedo());
        tryAction.setEnabled(ready && !currentPlan.isEmpty());
        patches.setEnabled(ready && sim.canUndo());
        deltaModel.setRowCount(0);
        if (!ready) {
            headline.setText(" Load a folder first.");
            changes.setText("");
            return;
        }
        SimulationDelta d = sim.delta();
        int diff = d.getOverallAfter() - d.getOverallBefore();
        headline.setText(String.format(" Overall score: %d  ->  %d   (%s%d)    |    %d finding(s) resolved, %d new",
                d.getOverallBefore(), d.getOverallAfter(), diff > 0 ? "+" : "", diff, d.getResolved().size(),
                d.getIntroduced().size()));
        for (SimulationDelta.ProjectChange c : d.getProjects()) {
            deltaModel.addRow(new Object[]{c.name(), c.before(), c.after(), c.change() == 0 ? "" : String.format("%+d", c.change())});
        }
        StringBuilder t = new StringBuilder("Applied changes (newest last):\n");
        if (sim.history().isEmpty()) t.append("  none yet\n");
        for (WhatIfSimulator.Step s : sim.history()) {
            t.append("  * ").append(s.command().describe()).append('\n');
            s.edits().forEach(e -> t.append("      - ").append(e.describe()).append('\n'));
        }
        t.append("\nResolved findings:\n");
        for (RiskFinding f : d.getResolved()) t.append("  - [").append(f.getSeverity()).append("] ").append(f.getProblem()).append('\n');
        if (!d.getIntroduced().isEmpty()) {
            t.append("\nNEW findings caused by the changes:\n");
            for (RiskFinding f : d.getIntroduced()) t.append("  + [").append(f.getSeverity()).append("] ").append(f.getProblem()).append('\n');
        }
        changes.setText(t.toString());
        changes.setCaretPosition(0);
    }

    private <T> void background(Supplier<T> work, java.util.function.Consumer<T> done) {
        if (sim == null) return;
        setCursor(java.awt.Cursor.getPredefinedCursor(java.awt.Cursor.WAIT_CURSOR));
        for (JButton b : new JButton[]{apply, undo, redo, reset, plan, tryAction, applyAll, patches}) b.setEnabled(false);
        new SwingWorker<T, Void>() {
            @Override
            protected T doInBackground() {
                return work.get();
            }

            @Override
            protected void done() {
                setCursor(null);
                try {
                    done.accept(get());
                } catch (Exception e) {
                    message("Simulation failed: " + (e.getCause() == null ? e : e.getCause()).getMessage());
                }
                refresh();
            }
        }.execute();
    }

    private void message(String text) {
        JOptionPane.showMessageDialog(this, text, "What-if", JOptionPane.INFORMATION_MESSAGE);
    }

    private static DefaultTableModel readOnly(String... columns) {
        return new DefaultTableModel(columns, 0) {
            @Override
            public boolean isCellEditable(int row, int column) {
                return false;
            }
        };
    }
}

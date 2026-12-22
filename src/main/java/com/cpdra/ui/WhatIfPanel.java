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
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JEditorPane;
import javax.swing.JFileChooser;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JTable;
import javax.swing.JTextField;
import javax.swing.JToggleButton;
import javax.swing.SwingWorker;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.DefaultTableModel;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.FlowLayout;
import java.awt.Font;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;
import java.util.function.Supplier;

/**
 * The "Fix it" tab, laid out as three steps for people who have never seen a what-if simulator:
 * <ol>
 *   <li>find the best fixes (the app simulates every fix it knows and ranks them),</li>
 *   <li>see the effect (big before/after score, per project, and which problems disappear),</li>
 *   <li>save the changes as patch files (the user's own files are never touched).</li>
 * </ol>
 * Hand-made edits (upgrade a library, remove a dependency, cut a loop, change a parent version) sit in a
 * collapsed "advanced" section. Every change is a Command, so Undo/Redo work like in a text editor.
 * Heavy work (re-analysis, planning) runs in a SwingWorker; results are applied on the EDT.
 */
class WhatIfPanel extends JPanel {

    private static final String UPGRADE = "Upgrade a library";
    private static final String REMOVE = "Remove a library from a project";
    private static final String CUT = "Cut a project-to-project link";
    private static final String PARENT = "Change a project's parent version";

    // score card
    private final JLabel beforeScore = big();
    private final JLabel afterScore = big();
    private final JLabel summary = new JLabel(" ");
    private final JButton undo = new JButton("Undo");
    private final JButton redo = new JButton("Redo");
    private final JButton reset = new JButton("Start over");

    // step 1
    private final JButton plan = new JButton("Find the best fixes");
    private final JButton tryAction = new JButton("Try the selected fix");
    private final JButton applyAll = new JButton("Try all fixes");
    private final DefaultTableModel planModel = readOnly("#", "Fix", "Work needed", "Score after this fix", "Problems it fixes");
    private final JTable planTable = new JTable(planModel);
    private final JLabel planHint = new JLabel("Press \"Find the best fixes\": the app tries every fix it knows and measures how much each one helps.");

    // step 2
    private final DefaultTableModel deltaModel = readOnly("Project", "Score before", "Score after", "Change");
    private final JEditorPane changes = new JEditorPane("text/html", "");

    // step 3
    private final JButton patches = new JButton("Save the changes as patch files...");

    // advanced
    private final JComboBox<String> action = new JComboBox<>(new String[]{UPGRADE, REMOVE, CUT, PARENT});
    private final JComboBox<String> project = new JComboBox<>();
    private final JComboBox<String> target = new JComboBox<>();
    private final JTextField version = new JTextField(10);
    private final JButton apply = new JButton("Try it");

    private WhatIfSimulator sim;
    private List<FixPlanner.FixAction> currentPlan = List.of();
    private final List<String> keys = new ArrayList<>();

    WhatIfPanel() {
        super(new BorderLayout());
        add(scoreCard(), BorderLayout.NORTH);

        JSplitPane results = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, new JScrollPane(styledDeltaTable()),
                new JScrollPane(changes));
        results.setResizeWeight(0.45);
        results.setBorder(null);
        changes.setEditable(false);

        JSplitPane steps = new JSplitPane(JSplitPane.VERTICAL_SPLIT,
                step("1", "Find the best fixes", stepOne()),
                step("2", "See the effect", results));
        steps.setResizeWeight(0.5);
        steps.setBorder(null);
        add(steps, BorderLayout.CENTER);

        JPanel south = new JPanel();
        south.setLayout(new BoxLayout(south, BoxLayout.Y_AXIS));
        south.add(step("3", "Save the changes", stepThree()));
        south.add(advanced());
        add(south, BorderLayout.SOUTH);

        action.addActionListener(e -> fillTargets());
        project.addActionListener(e -> fillTargets());
        apply.addActionListener(e -> applyManual());
        undo.addActionListener(e -> { sim.undo(); clearPlan(); refresh(); });
        redo.addActionListener(e -> { sim.redo(); clearPlan(); refresh(); });
        reset.addActionListener(e -> { sim.reset(); clearPlan(); refresh(); });
        plan.addActionListener(e -> computePlan());
        tryAction.addActionListener(e -> {
            int row = planTable.getSelectedRow();
            if (row >= 0 && row < currentPlan.size()) run(currentPlan.get(planTable.convertRowIndexToModel(row)).command());
            else message("Select a fix in the list first.");
        });
        applyAll.addActionListener(e -> applyWholePlan());
        patches.addActionListener(e -> savePatches());
        setReport(null);
    }

    // ------------------------------------------------------------------ layout

    private JComponent scoreCard() {
        JPanel scores = new JPanel(new FlowLayout(FlowLayout.LEFT, 14, 4));
        scores.setOpaque(false);
        scores.add(caption("Risk score now"));
        scores.add(beforeScore);
        JLabel arrow = new JLabel("→");
        arrow.setFont(arrow.getFont().deriveFont(Font.BOLD, 28f));
        scores.add(arrow);
        scores.add(caption("after the changes you try"));
        scores.add(afterScore);
        summary.setFont(summary.getFont().deriveFont(Font.PLAIN, 14f));
        scores.add(Box.createHorizontalStrut(20));
        scores.add(summary);

        JPanel history = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 12));
        history.setOpaque(false);
        undo.setToolTipText("Take back the last change");
        redo.setToolTipText("Do the last undone change again");
        reset.setToolTipText("Forget all tried changes and go back to the real scores");
        history.add(undo);
        history.add(redo);
        history.add(reset);

        JPanel card = new JPanel(new BorderLayout());
        card.setBackground(Color.WHITE);
        card.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(0, 0, 1, 0, new Color(0xC8D6E8)),
                BorderFactory.createEmptyBorder(6, 8, 6, 8)));
        card.add(scores, BorderLayout.CENTER);
        card.add(history, BorderLayout.EAST);
        return card;
    }

    private JComponent stepOne() {
        plan.setFont(plan.getFont().deriveFont(Font.BOLD));
        plan.setToolTipText("Simulates every automatic fix and ranks them: most risk removed for the least work first");
        tryAction.setToolTipText("Pretend this one fix was made and recalculate every score");
        applyAll.setToolTipText("Pretend all fixes were made, best first, and recalculate every score");
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 2));
        buttons.add(plan);
        buttons.add(tryAction);
        buttons.add(applyAll);
        planHint.setForeground(new Color(0x475569));
        buttons.add(planHint);

        planTable.setRowHeight(24);
        planTable.getColumnModel().getColumn(0).setMaxWidth(36);
        planTable.getColumnModel().getColumn(1).setPreferredWidth(460);
        planTable.getColumnModel().getColumn(2).setPreferredWidth(110);
        planTable.setSelectionMode(javax.swing.ListSelectionModel.SINGLE_SELECTION);
        planTable.addMouseListener(new java.awt.event.MouseAdapter() {
            @Override
            public void mouseClicked(java.awt.event.MouseEvent e) {
                if (e.getClickCount() == 2) tryAction.doClick();
            }
        });
        JPanel p = new JPanel(new BorderLayout());
        p.add(buttons, BorderLayout.NORTH);
        p.add(new JScrollPane(planTable), BorderLayout.CENTER);
        return p;
    }

    private JComponent stepThree() {
        patches.setToolTipText("Writes the tried changes as .patch files. Your pom.xml files are never changed.");
        JPanel p = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 2));
        p.add(patches);
        JLabel hint = new JLabel("Nothing on disk changes until a developer reviews a patch and applies it "
                + "(for example with: git apply all-fixes.patch).");
        hint.setForeground(new Color(0x475569));
        p.add(hint);
        return p;
    }

    /** Hand-made edits, hidden until asked for so the main flow stays simple. */
    private JComponent advanced() {
        JPanel controls = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 2));
        controls.add(action);
        controls.add(new JLabel("in"));
        controls.add(project);
        controls.add(target);
        target.setEditable(true);
        controls.add(new JLabel("to version"));
        controls.add(version);
        controls.add(apply);
        controls.setVisible(false);

        JToggleButton toggle = new JToggleButton("Show advanced: try your own change");
        toggle.setHorizontalAlignment(JToggleButton.LEFT);
        toggle.setBorderPainted(false);
        toggle.setContentAreaFilled(false);
        toggle.setFocusPainted(false);
        toggle.setToolTipText("Upgrade a library, remove a dependency, cut a loop or change a parent version by hand");
        toggle.addActionListener(e -> {
            controls.setVisible(toggle.isSelected());
            toggle.setText((toggle.isSelected() ? "Hide" : "Show") + " advanced: try your own change");
            revalidate();
        });
        JPanel p = new JPanel(new BorderLayout());
        p.add(toggle, BorderLayout.NORTH);
        p.add(controls, BorderLayout.CENTER);
        p.setBorder(BorderFactory.createEmptyBorder(0, 4, 4, 4));
        return p;
    }

    private static JComponent step(String number, String title, JComponent content) {
        JLabel badge = new JLabel(number, JLabel.CENTER);
        badge.setOpaque(true);
        badge.setBackground(UiColors.HEADER);
        badge.setForeground(Color.WHITE);
        badge.setFont(badge.getFont().deriveFont(Font.BOLD, 13f));
        badge.setPreferredSize(new java.awt.Dimension(24, 24));
        JLabel name = new JLabel(title);
        name.setFont(name.getFont().deriveFont(Font.BOLD, 14f));
        JPanel head = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 4));
        head.add(badge);
        head.add(name);
        JPanel p = new JPanel(new BorderLayout());
        p.add(head, BorderLayout.NORTH);
        p.add(content, BorderLayout.CENTER);
        p.setBorder(BorderFactory.createEmptyBorder(2, 4, 2, 4));
        return p;
    }

    private JTable styledDeltaTable() {
        JTable t = new JTable(deltaModel);
        t.setRowHeight(24);
        t.setDefaultRenderer(Object.class, new DefaultTableCellRenderer() {
            @Override
            public Component getTableCellRendererComponent(JTable table, Object value, boolean selected, boolean focus,
                                                           int row, int column) {
                Component c = super.getTableCellRendererComponent(table, value, selected, focus, row, column);
                setHorizontalAlignment(column == 0 ? LEFT : CENTER);
                if (!selected) {
                    c.setForeground(Color.BLACK);
                    c.setBackground(Color.WHITE);
                    if ((column == 1 || column == 2) && value instanceof Integer s) {
                        c.setBackground(UiColors.light(scoreColor(s)));
                    } else if (column == 3 && value instanceof String s && !s.isEmpty()) {
                        c.setForeground(s.startsWith("-") ? UiColors.LOW.darker() : UiColors.HIGH);
                        c.setFont(c.getFont().deriveFont(Font.BOLD));
                    }
                }
                return c;
            }
        });
        return t;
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

    private record Tried(WhatIfSimulator.Step step, List<FixPlanner.FixAction> plan) {
    }

    private void run(WhatIfCommand c) {
        boolean replan = !currentPlan.isEmpty();
        // one background job: make the change, then re-rank what is left (so no fix is listed twice)
        background(() -> {
            WhatIfSimulator.Step step = sim.execute(c);
            return new Tried(step, step != null && replan ? new FixPlanner(sim).plan(20) : null);
        }, t -> {
            if (t.step() == null) message("\"" + c.describe() + "\" changes nothing here.");
            if (t.plan() != null) showPlan(t.plan());
        });
    }

    private void computePlan() {
        background(() -> new FixPlanner(sim).plan(20), this::showPlan);
    }

    /** The ranking belongs to one state; after undo/redo it is out of date, so it is cleared. */
    private void clearPlan() {
        currentPlan = List.of();
        planModel.setRowCount(0);
        planHint.setText("Press \"Find the best fixes\" to rank the fixes for the current state.");
    }

    private void showPlan(List<FixPlanner.FixAction> list) {
        currentPlan = list;
        planModel.setRowCount(0);
        int n = 1;
        for (FixPlanner.FixAction f : list) {
            planModel.addRow(new Object[]{n++, f.command().describe(), effortWords(f.effort()),
                    f.delta().getOverallAfter() + "  (" + signed(f.delta().getOverallAfter() - f.delta().getOverallBefore()) + ")",
                    f.delta().getResolved().size()});
        }
        planHint.setText(list.isEmpty()
                ? "No automatic fixes left. The remaining problems need a decision by a person (see \"All problems\")."
                : "Best fixes first. Select one and press \"Try the selected fix\" (or double-click it).");
    }

    private void applyWholePlan() {
        background(() -> {
            // the simulator is only touched by one thread at a time: buttons are disabled while this runs
            AutoFix.Result r = AutoFix.run(sim.current(), 15);
            for (FixPlanner.FixAction a : r.applied()) sim.execute(a.command());
            return new FixPlanner(sim).plan(20);
        }, this::showPlan);
    }

    private void savePatches() {
        if (sim == null || !sim.canUndo()) {
            message("Try some fixes first (step 1). The patch files contain the fixes you tried.");
            return;
        }
        JFileChooser chooser = new JFileChooser();
        chooser.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
        chooser.setDialogTitle("Folder for the .patch files (your pom.xml files are never changed)");
        if (chooser.showSaveDialog(this) != JFileChooser.APPROVE_OPTION) return;
        Path dir = chooser.getSelectedFile().toPath();
        background(() -> {
            try {
                return PatchGenerator.write(sim.getBaseline().getWorkspace(), sim.allEdits(), dir);
            } catch (java.io.IOException e) {
                throw new IllegalStateException(e.getMessage(), e);
            }
        }, files -> message(files.isEmpty() ? "Nothing to patch (the changes only touch files outside the folder)."
                : "Wrote " + files.size() + " file(s) to " + dir + ".\nA developer can apply them with: git apply all-fixes.patch"));
    }

    // ------------------------------------------------------------------ display

    private void refresh() {
        boolean ready = sim != null;
        for (JButton b : new JButton[]{apply, plan, applyAll}) b.setEnabled(ready);
        reset.setEnabled(ready && (sim.canUndo() || sim.canRedo()));
        undo.setEnabled(ready && sim.canUndo());
        redo.setEnabled(ready && sim.canRedo());
        tryAction.setEnabled(ready && !currentPlan.isEmpty());
        patches.setEnabled(ready && sim.canUndo());
        deltaModel.setRowCount(0);
        if (!ready) {
            setScore(beforeScore, -1);
            setScore(afterScore, -1);
            summary.setText("Open a folder or a sample first.");
            changes.setText("");
            return;
        }
        SimulationDelta d = sim.delta();
        setScore(beforeScore, d.getOverallBefore());
        setScore(afterScore, d.getOverallAfter());
        summary.setText(sim.history().isEmpty() ? "Nothing tried yet."
                : d.getResolved().size() + " problem(s) fixed" + (d.getIntroduced().isEmpty() ? ", no new problems"
                : ", " + d.getIntroduced().size() + " NEW problem(s)"));
        for (SimulationDelta.ProjectChange c : d.getProjects()) {
            deltaModel.addRow(new Object[]{c.name(), c.before(), c.after(), c.change() == 0 ? "" : signed(c.change())});
        }
        changes.setText(changesHtml(d));
        changes.setCaretPosition(0);
    }

    private String changesHtml(SimulationDelta d) {
        StringBuilder h = new StringBuilder("<html><body style='font-family:sans-serif;font-size:11px;margin:6px'>");
        if (sim.history().isEmpty()) {
            h.append("<p style='color:#475569'>The changes you try appear here, with the problems they fix.<br>"
                    + "Nothing is changed on disk: this is a simulation.</p>");
        } else {
            h.append("<b>Changes tried</b><ol style='margin-top:2px'>");
            for (WhatIfSimulator.Step s : sim.history()) h.append("<li>").append(esc(s.command().describe())).append("</li>");
            h.append("</ol>");
        }
        if (!d.getResolved().isEmpty()) {
            h.append("<b>Problems fixed</b><ul style='margin-top:2px'>");
            for (RiskFinding f : d.getResolved()) h.append("<li>").append(chip(f)).append(' ').append(esc(f.getProblem())).append("</li>");
            h.append("</ul>");
        }
        if (!d.getIntroduced().isEmpty()) {
            h.append("<b style='color:#b91c1c'>New problems caused by the changes</b><ul style='margin-top:2px'>");
            for (RiskFinding f : d.getIntroduced()) h.append("<li>").append(chip(f)).append(' ').append(esc(f.getProblem())).append("</li>");
            h.append("</ul>");
        }
        return h.append("</body></html>").toString();
    }

    private static String chip(RiskFinding f) {
        Color c = UiColors.of(f.getSeverity());
        return String.format("<span style='background:#%02x%02x%02x;color:white'>&nbsp;%s&nbsp;</span>",
                c.getRed(), c.getGreen(), c.getBlue(), f.getSeverity());
    }

    private static String esc(String s) {
        return s == null ? "" : s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    private static void setScore(JLabel label, int score) {
        if (score < 0) {
            label.setText("  –  ");
            label.setBackground(new Color(0xE2E8F0));
            return;
        }
        String level = score >= 50 ? "HIGH" : score >= 25 ? "MEDIUM" : "LOW";
        label.setText(" " + score + " " + level + " ");
        label.setBackground(scoreColor(score));
    }

    private static Color scoreColor(int score) {
        return score >= 50 ? UiColors.HIGH : score >= 25 ? UiColors.MEDIUM : UiColors.LOW;
    }

    private static String effortWords(double effort) {
        return effort <= 1 ? "Small" : effort < 3 ? "Medium" : "Large (code changes)";
    }

    private static String signed(int n) {
        return String.format("%+d", n);
    }

    private static JLabel big() {
        JLabel l = new JLabel();
        l.setOpaque(true);
        l.setForeground(Color.WHITE);
        l.setFont(l.getFont().deriveFont(Font.BOLD, 24f));
        l.setBorder(BorderFactory.createEmptyBorder(2, 6, 2, 6));
        return l;
    }

    private static JLabel caption(String text) {
        JLabel l = new JLabel(text);
        l.setForeground(new Color(0x475569));
        return l;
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
        JOptionPane.showMessageDialog(this, text, "Fix it", JOptionPane.INFORMATION_MESSAGE);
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

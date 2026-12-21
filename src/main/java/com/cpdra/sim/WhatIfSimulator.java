package com.cpdra.sim;

import com.cpdra.analysis.RiskAnalyzer;
import com.cpdra.analysis.RiskReport;
import com.cpdra.analysis.Workspace;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

/**
 * The what-if simulator: apply virtual edits, see the new scores, undo, redo. Nothing is written to disk.
 *
 * Design pattern: COMMAND (the invoker side). Each executed command is pushed on the undo stack together with
 * the report it produced. Undo pops it onto the redo stack; executing a new command clears the redo stack,
 * exactly like a text editor. Because {@link Workspace} is immutable, "undo" is simply going back to the
 * previous report: nothing has to be reverted by hand.
 *
 * Not thread-safe: use it from one thread (the GUI runs each recomputation in a SwingWorker and calls back
 * on the EDT).
 */
public final class WhatIfSimulator {

    /** A command and the report after it ran. */
    public record Step(WhatIfCommand command, List<PomEdit> edits, RiskReport report) {
    }

    private final RiskAnalyzer analyzer;
    private final RiskReport baseline;
    private final Deque<Step> undo = new ArrayDeque<>();
    private final Deque<Step> redo = new ArrayDeque<>();

    public WhatIfSimulator(RiskReport baseline) {
        this.baseline = baseline;
        // Monte Carlo is not needed for a quick before/after comparison
        this.analyzer = RiskAnalyzer.withDefaultRules(baseline.getConfig().toBuilder().monteCarloTrials(0).build());
    }

    /** Runs a command on the current state. Returns the step, or null if the command changes nothing here. */
    public Step execute(WhatIfCommand command) {
        Step step = evaluate(current(), command);
        if (step == null) return null;
        undo.push(step);
        redo.clear();
        return step;
    }

    /** What would this command do to {@code from}? (no history change; used by the fix planner) */
    public Step evaluate(RiskReport from, WhatIfCommand command) {
        Workspace ws = from.getWorkspace();
        List<PomEdit> edits = command.edits(ws);
        if (edits.isEmpty()) return null;
        RiskReport after = analyzer.analyze(Edits.apply(ws, edits));
        return new Step(command, edits, after);
    }

    public boolean canUndo() {
        return !undo.isEmpty();
    }

    public boolean canRedo() {
        return !redo.isEmpty();
    }

    public void undo() {
        if (canUndo()) redo.push(undo.pop());
    }

    /**
     * Re-applies the last undone command. The stored step is still valid: the state it started from is
     * exactly the current state again.
     */
    public void redo() {
        if (canRedo()) undo.push(redo.pop());
    }

    public void reset() {
        undo.clear();
        redo.clear();
    }

    public RiskReport getBaseline() {
        return baseline;
    }

    public RiskReport current() {
        return undo.isEmpty() ? baseline : undo.peek().report();
    }

    /** Applied commands, oldest first. */
    public List<Step> history() {
        List<Step> list = new ArrayList<>(undo);
        java.util.Collections.reverse(list);
        return list;
    }

    /** All pom edits of the applied commands, in order (input for the patch generator). */
    public List<PomEdit> allEdits() {
        List<PomEdit> out = new ArrayList<>();
        for (Step s : history()) out.addAll(s.edits());
        return Edits.distinct(out);
    }

    /** Baseline compared with the current state. */
    public SimulationDelta delta() {
        return SimulationDelta.between(baseline, current());
    }
}

package com.cpdra.sim;

import com.cpdra.analysis.Workspace;

import java.util.List;

/**
 * A virtual change to the workspace: "what if we bumped log4j?", "what if loans stopped depending on credit-score?".
 *
 * Design pattern: COMMAND. Each change is an object, so the simulator can keep a history, undo and redo it,
 * show it in a list, and the fix planner and patch generator can reuse the very same objects.
 * A command never touches files: it only says which {@link PomEdit}s it needs, and the simulator applies those
 * to the in-memory models. Undo works because workspaces are immutable (the simulator keeps the previous one).
 */
public interface WhatIfCommand {

    /** The pom edits this change needs in this workspace (empty = nothing to do here). */
    List<PomEdit> edits(Workspace workspace);

    /** Short text for lists and menus, e.g. "Upgrade log4j-core to 2.17.1". */
    String describe();

    /**
     * Rough effort in "units" used by the fix plan (1 = change one version number in one file).
     * The default counts the poms touched.
     */
    default double effort(Workspace workspace) {
        return Math.max(1, edits(workspace).stream().map(PomEdit::pomKey).distinct().count());
    }
}

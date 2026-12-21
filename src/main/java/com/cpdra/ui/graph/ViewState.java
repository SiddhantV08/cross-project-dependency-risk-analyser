package com.cpdra.ui.graph;

import com.cpdra.risk.Severity;

import java.util.List;
import java.util.Set;

/**
 * What the user is looking at: zoom/pan, the selected node and its highlights, filters, search hits
 * and the step of the blast-radius animation. Immutable; the panel swaps in a new one on every change
 * (paint code then never sees a half-updated state).
 */
public record ViewState(double scale, double tx, double ty, String selected, Set<String> blast, Set<String> dependencies,
                        Severity minSeverity, Set<String> searchHits, List<Set<String>> rippleHops, int rippleStep,
                        String hover) {

    public static ViewState initial() {
        return new ViewState(1, 0, 0, null, Set.of(), Set.of(), null, Set.of(), List.of(), -1, null);
    }

    public ViewState withTransform(double s, double x, double y) {
        return new ViewState(s, x, y, selected, blast, dependencies, minSeverity, searchHits, rippleHops, rippleStep, hover);
    }

    public ViewState withSelection(String key, Set<String> blastSet, Set<String> deps) {
        return new ViewState(scale, tx, ty, key, Set.copyOf(blastSet), Set.copyOf(deps), minSeverity, searchHits,
                List.of(), -1, hover);
    }

    public ViewState withFilter(Severity min) {
        return new ViewState(scale, tx, ty, selected, blast, dependencies, min, searchHits, rippleHops, rippleStep, hover);
    }

    public ViewState withSearch(Set<String> hits) {
        return new ViewState(scale, tx, ty, selected, blast, dependencies, minSeverity, Set.copyOf(hits), rippleHops,
                rippleStep, hover);
    }

    public ViewState withRipple(List<Set<String>> hops, int step) {
        return new ViewState(scale, tx, ty, selected, blast, dependencies, minSeverity, searchHits, List.copyOf(hops), step, hover);
    }

    public ViewState withHover(String key) {
        return new ViewState(scale, tx, ty, selected, blast, dependencies, minSeverity, searchHits, rippleHops, rippleStep, key);
    }

    /** Is this node visible under the severity filter? */
    public boolean visible(GraphModel.Node n) {
        if (minSeverity == null) return true;
        if (n.key.equals(selected)) return true;
        return n.worst != null && n.worst.isAtLeast(minSeverity);
    }
}

package com.cpdra.graph;

import java.util.List;

/**
 * One strongly connected component with 2+ projects: the projects that are tangled in loops,
 * the concrete elementary cycles, and the edges we suggest cutting.
 */
public final class CyclicGroup {

    private final List<String> members;
    private final List<List<String>> cycles;
    private final boolean capped;
    private final List<Edge> suggestedCuts;

    public CyclicGroup(List<String> members, List<List<String>> cycles, boolean capped, List<Edge> suggestedCuts) {
        this.members = List.copyOf(members);
        this.cycles = cycles.stream().map(List::copyOf).toList();
        this.capped = capped;
        this.suggestedCuts = List.copyOf(suggestedCuts);
    }

    public List<String> getMembers() {
        return members;
    }

    public List<List<String>> getCycles() {
        return cycles;
    }

    /** True if there were more cycles than the cap and the list is incomplete. */
    public boolean isCapped() {
        return capped;
    }

    public List<Edge> getSuggestedCuts() {
        return suggestedCuts;
    }
}

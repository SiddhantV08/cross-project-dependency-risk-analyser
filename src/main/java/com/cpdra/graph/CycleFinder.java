package com.cpdra.graph;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;

/**
 * Johnson's algorithm (1975): lists every ELEMENTARY cycle (no node repeated) inside one SCC.
 *
 * Why: the version-1 DFS recorded only one cycle per back edge, so with A->B, A->C, B->C, C->A it found
 * A->B->C->A but missed A->C->A (bug #3). Johnson's algorithm finds both.
 *
 * A dense SCC can have exponentially many cycles, so the search stops at {@code cap} cycles and
 * reports that it was capped. Iterative (explicit stacks): no StackOverflowError on big graphs.
 */
public final class CycleFinder {

    /** Result for one SCC. */
    public static final class Result {
        private final List<List<String>> cycles;
        private final boolean capped;

        Result(List<List<String>> cycles, boolean capped) {
            this.cycles = cycles;
            this.capped = capped;
        }

        public List<List<String>> getCycles() {
            return cycles;
        }

        public boolean isCapped() {
            return capped;
        }
    }

    private CycleFinder() {
    }

    /**
     * @param members the nodes of ONE strongly connected component (sorted)
     * @param graph   successors of each node (only edges inside {@code members} are used)
     * @param cap     stop after this many cycles
     */
    public static Result elementaryCycles(List<String> members, GraphView graph, int cap) {
        List<List<String>> cycles = new ArrayList<>();
        Map<String, Integer> order = new HashMap<>();
        for (int i = 0; i < members.size(); i++) order.put(members.get(i), i);

        // Work list of SCCs still to search, smallest start node first (keeps the output order stable).
        // Johnson: take the smallest node s of an SCC, list the cycles through s inside that SCC, remove s,
        // and split ONLY that SCC again. Searching the whole remaining graph for every s would be O(n^2)
        // on a long ring of projects; this way a ring costs O(n).
        PriorityQueue<List<String>> work = new PriorityQueue<>(Comparator.comparingInt(c -> order.get(c.get(0))));
        work.add(sortedByOrder(members, order));
        while (!work.isEmpty()) {
            List<String> component = work.poll();
            if (component.size() < 2) continue;
            String start = component.get(0);
            Set<String> allowed = new HashSet<>(component);
            if (searchFrom(start, allowed, graph, cycles, cap)) return new Result(cycles, true);
            allowed.remove(start);
            List<String> rest = component.subList(1, component.size());
            for (List<String> sub : StronglyConnectedComponents.find(restrict(rest, allowed, graph))) {
                if (sub.size() > 1) work.add(sortedByOrder(sub, order));
            }
        }
        return new Result(cycles, false);
    }

    /** The circuit search of Johnson's algorithm from {@code start}. Returns true when the cap was hit. */
    private static boolean searchFrom(String start, Set<String> allowed, GraphView graph,
                                      List<List<String>> cycles, int cap) {
        Set<String> blocked = new HashSet<>();
        Map<String, Set<String>> blockedBy = new HashMap<>();
        List<String> path = new ArrayList<>();

        // frame = [node, neighbours, next neighbour position, foundCycle]
        Deque<Object[]> frames = new ArrayDeque<>();
        frames.push(new Object[]{start, inside(graph.successors(start), allowed), 0, false});
        blocked.add(start);
        path.add(start);

        while (!frames.isEmpty()) {
            Object[] frame = frames.peek();
            String v = (String) frame[0];
            @SuppressWarnings("unchecked")
            List<String> next = (List<String>) frame[1];
            int i = (Integer) frame[2];
            if (i < next.size()) {
                frame[2] = i + 1;
                String w = next.get(i);
                if (w.equals(start)) {
                    cycles.add(new ArrayList<>(path));
                    frame[3] = true;
                    if (cycles.size() >= cap) return true;
                } else if (!blocked.contains(w)) {
                    frames.push(new Object[]{w, inside(graph.successors(w), allowed), 0, false});
                    blocked.add(w);
                    path.add(w);
                }
            } else {
                boolean found = (Boolean) frame[3];
                if (found) {
                    unblock(v, blocked, blockedBy);
                } else {
                    for (String w : next) blockedBy.computeIfAbsent(w, k -> new LinkedHashSet<>()).add(v);
                }
                frames.pop();
                path.remove(path.size() - 1);
                if (found && !frames.isEmpty()) frames.peek()[3] = true;
            }
        }
        return false;
    }

    private static List<String> sortedByOrder(List<String> nodes, Map<String, Integer> order) {
        List<String> sorted = new ArrayList<>(nodes);
        sorted.sort(Comparator.comparingInt(order::get));
        return sorted;
    }

    /** The sub-graph on {@code nodes} (only edges between allowed nodes). */
    private static GraphView restrict(List<String> nodes, Set<String> allowed, GraphView graph) {
        return new GraphView() {
            @Override
            public List<String> nodes() {
                return nodes;
            }

            @Override
            public List<String> successors(String node) {
                return inside(graph.successors(node), allowed);
            }
        };
    }

    /** Neighbours that are still allowed (inside the current SCC). */
    private static List<String> inside(List<String> successors, Set<String> allowed) {
        List<String> out = new ArrayList<>();
        for (String w : successors) if (allowed.contains(w)) out.add(w);
        return out;
    }

    private static void unblock(String u, Set<String> blocked, Map<String, Set<String>> blockedBy) {
        Deque<String> todo = new ArrayDeque<>();
        todo.push(u);
        while (!todo.isEmpty()) {
            String x = todo.pop();
            if (!blocked.remove(x)) continue;
            Set<String> waiting = blockedBy.remove(x);
            if (waiting != null) {
                for (String w : waiting) {
                    if (blocked.contains(w)) todo.push(w);
                }
            }
        }
    }
}

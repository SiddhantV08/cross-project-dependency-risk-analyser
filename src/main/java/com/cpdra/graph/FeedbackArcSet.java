package com.cpdra.graph;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.ToIntFunction;

/**
 * "Which dependencies should we cut to break every loop?"
 * Finding the smallest such set (minimum feedback arc set) is NP-hard, so we use a greedy heuristic:
 * <ol>
 *   <li>count, for every edge, how many elementary cycles go through it;</li>
 *   <li>cut the edge that is on the most cycles; on a tie prefer the edge whose TARGET has the lowest
 *       fan-in (a module few others use is more likely the "wrong-way" dependency), then alphabetical;</li>
 *   <li>repeat until no cycle is left;</li>
 *   <li>finally try to put each cut edge back: if the graph stays loop-free, it was not needed.</li>
 * </ol>
 * The result is a concrete fix ("remove the dependency loans -> credit-score") instead of generic advice.
 */
public final class FeedbackArcSet {

    private FeedbackArcSet() {
    }

    public static List<Edge> suggest(List<String> members, GraphView graph, ToIntFunction<String> fanIn, int cycleCap) {
        Set<Edge> removed = new LinkedHashSet<>();
        int maxRounds = countEdges(members, graph) + 1;
        for (int round = 0; round < maxRounds; round++) {
            GraphView view = without(members, graph, removed);
            Map<Edge, Integer> onCycles = new HashMap<>();
            boolean anyCycle = false;
            for (List<String> scc : StronglyConnectedComponents.find(view)) {
                if (scc.size() < 2) continue;
                anyCycle = true;
                for (List<String> cycle : CycleFinder.elementaryCycles(scc, view, cycleCap).getCycles()) {
                    for (int i = 0; i < cycle.size(); i++) {
                        onCycles.merge(new Edge(cycle.get(i), cycle.get((i + 1) % cycle.size())), 1, Integer::sum);
                    }
                }
            }
            if (!anyCycle) break;
            Edge best = onCycles.keySet().stream()
                    .min(Comparator.<Edge>comparingInt(e -> -onCycles.get(e))
                            .thenComparingInt(e -> fanIn.applyAsInt(e.to()))
                            .thenComparing(Edge::toString))
                    .orElseThrow();
            removed.add(best);
        }
        // Minimality pass: put back any cut that isn't actually needed
        List<Edge> result = new ArrayList<>(removed);
        for (Edge e : new ArrayList<>(result)) {
            Set<Edge> trial = new HashSet<>(result);
            trial.remove(e);
            if (isAcyclic(without(members, graph, trial))) result.remove(e);
        }
        return result;
    }

    private static boolean isAcyclic(GraphView view) {
        for (List<String> scc : StronglyConnectedComponents.find(view)) {
            if (scc.size() > 1) return false;
        }
        return true;
    }

    private static int countEdges(List<String> members, GraphView graph) {
        int n = 0;
        Set<String> in = new HashSet<>(members);
        for (String m : members) {
            for (String s : graph.successors(m)) if (in.contains(s)) n++;
        }
        return n;
    }

    /** The sub-graph on {@code members}, minus some edges. */
    static GraphView without(List<String> members, GraphView graph, Set<Edge> removed) {
        Set<String> in = new HashSet<>(members);
        return new GraphView() {
            @Override
            public List<String> nodes() {
                return members;
            }

            @Override
            public List<String> successors(String node) {
                List<String> out = new ArrayList<>();
                for (String s : graph.successors(node)) {
                    if (in.contains(s) && !removed.contains(new Edge(node, s))) out.add(s);
                }
                return out;
            }
        };
    }
}

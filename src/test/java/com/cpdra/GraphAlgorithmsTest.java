package com.cpdra;

import com.cpdra.graph.CycleFinder;
import com.cpdra.graph.DependencyGraph;
import com.cpdra.graph.Edge;
import com.cpdra.graph.FeedbackArcSet;
import com.cpdra.graph.GraphView;
import com.cpdra.graph.ProjectMetrics;
import com.cpdra.graph.StronglyConnectedComponents;
import com.cpdra.model.Project;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.cpdra.RiskRulesTest.graph;
import static com.cpdra.RiskRulesTest.project;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Tarjan, Johnson, feedback arc set and metrics on hand-made graphs. */
class GraphAlgorithmsTest {

    /** A graph from an adjacency map. */
    private static GraphView view(Map<String, List<String>> adj) {
        return new GraphView() {
            @Override
            public List<String> nodes() {
                return new ArrayList<>(adj.keySet());
            }

            @Override
            public List<String> successors(String node) {
                return adj.getOrDefault(node, List.of());
            }
        };
    }

    private static Map<String, List<String>> complete(int n) {
        Map<String, List<String>> adj = new LinkedHashMap<>();
        for (int i = 0; i < n; i++) {
            List<String> out = new ArrayList<>();
            for (int j = 0; j < n; j++) if (i != j) out.add("n" + j);
            adj.put("n" + i, out);
        }
        return adj;
    }

    @Test
    void completeGraphHasAllElementaryCycles() {
        // complete digraph on 4 nodes: C(4,2)*1! + C(4,3)*2! + C(4,4)*3! = 6 + 8 + 6 = 20 cycles
        GraphView g = view(complete(4));
        List<List<String>> sccs = StronglyConnectedComponents.find(g);
        assertEquals(1, sccs.size());
        CycleFinder.Result r = CycleFinder.elementaryCycles(sccs.get(0), g, 1000);
        assertEquals(20, r.getCycles().size());
        Set<List<String>> unique = new HashSet<>(r.getCycles());
        assertEquals(20, unique.size(), "no duplicates");
    }

    @Test
    void cycleListingIsCapped() {
        GraphView g = view(complete(7)); // 1,854 cycles
        CycleFinder.Result r = CycleFinder.elementaryCycles(StronglyConnectedComponents.find(g).get(0), g, 200);
        assertEquals(200, r.getCycles().size());
        assertTrue(r.isCapped());
    }

    @Test
    void sccsComeOutProvidersFirst() {
        Map<String, List<String>> adj = new LinkedHashMap<>();
        adj.put("app", List.of("core"));
        adj.put("core", List.of("util"));
        adj.put("util", List.of());
        List<List<String>> order = StronglyConnectedComponents.find(view(adj));
        assertEquals(List.of(List.of("util"), List.of("core"), List.of("app")), order);
    }

    @Test
    void veryDeepChainDoesNotOverflowTheStack() {
        List<Project> chain = new ArrayList<>();
        int n = 20_000;
        for (int i = 0; i < n; i++) chain.add(i + 1 < n ? project("p" + i, "p" + (i + 1)) : project("p" + i));
        DependencyGraph g = new DependencyGraph(chain);
        assertDoesNotThrow(g::findCycles);
        assertEquals(n, g.getComponents().size());
        // close the chain into one giant loop: Tarjan and Johnson must stay iterative
        chain.set(n - 1, project("p" + (n - 1), "p0"));
        DependencyGraph loop = new DependencyGraph(chain);
        assertEquals(1, assertDoesNotThrow(loop::findCycles).size());
        assertEquals(n, loop.getCyclicGroups().get(0).getMembers().size());
        // metrics (depth by longest path) on a smaller chain
        List<Project> small = new ArrayList<>();
        for (int i = 0; i < 2000; i++) small.add(i + 1 < 2000 ? project("p" + i, "p" + (i + 1)) : project("p" + i));
        DependencyGraph sg = new DependencyGraph(small);
        assertEquals(1999, sg.getMetrics("t:p0").depth());
        assertEquals(1999, sg.getMetrics("t:p1999").blastRadius());
    }

    @Test
    void feedbackArcSetBreaksEveryLoop() {
        GraphView g = view(complete(5));
        List<String> members = StronglyConnectedComponents.find(g).get(0);
        List<Edge> cuts = FeedbackArcSet.suggest(members, g, k -> 0, 500);
        // remove the cuts and check that no loop is left
        Map<String, List<String>> rest = new LinkedHashMap<>();
        for (Map.Entry<String, List<String>> e : complete(5).entrySet()) {
            List<String> keep = new ArrayList<>();
            for (String t : e.getValue()) if (!cuts.contains(new Edge(e.getKey(), t))) keep.add(t);
            rest.put(e.getKey(), keep);
        }
        for (List<String> scc : StronglyConnectedComponents.find(view(rest))) assertEquals(1, scc.size());
        assertEquals(10, cuts.size(), "a tournament on 5 nodes needs exactly 10 cuts to become acyclic");
    }

    @Test
    void feedbackArcSetPrefersTheWrongWayEdge() {
        // core is used by a, b, c; core -> a closes a loop. Cutting core->a (target fan-in 1) beats a->core (fan-in 3).
        DependencyGraph g = graph(project("core", "a"), project("a", "core"), project("b", "core"), project("c", "core"));
        List<Edge> cuts = g.getCyclicGroups().get(0).getSuggestedCuts();
        assertEquals(List.of(new Edge("t:core", "t:a")), cuts);
    }

    @Test
    void martinMetrics() {
        DependencyGraph g = graph(project("core", "x:lib:1"), project("a", "core"), project("b", "core"), project("app", "a", "b"));
        ProjectMetrics core = g.getMetrics("t:core");
        assertEquals(2, core.fanIn());
        assertEquals(0, core.fanOut());
        assertEquals(1, core.externalDeps());
        assertEquals(0.0, core.instability(), 1e-9);
        assertEquals(3, core.blastRadius());
        ProjectMetrics app = g.getMetrics("t:app");
        assertEquals(1.0, app.instability(), 1e-9);
        assertEquals(2, app.depth());
        ProjectMetrics a = g.getMetrics("t:a");
        assertEquals(0.5, a.instability(), 1e-9);
    }

    @Test
    void blastRadiusByHop() {
        DependencyGraph g = graph(project("core"), project("a", "core"), project("b", "a"), project("c", "b"));
        List<Set<String>> hops = g.getDependentsByHop("t:core");
        assertEquals(3, hops.size());
        assertEquals(Set.of("t:a"), hops.get(0));
        assertEquals(Set.of("t:c"), hops.get(2));
    }
}

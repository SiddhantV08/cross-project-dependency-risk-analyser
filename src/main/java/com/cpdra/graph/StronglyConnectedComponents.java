package com.cpdra.graph;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Tarjan's algorithm: splits a directed graph into strongly connected components (SCCs).
 * Two nodes are in the same SCC exactly when each can reach the other, so every dependency cycle
 * lives completely inside one SCC with 2+ members. Runs in O(V + E).
 *
 * Written with an explicit stack instead of recursion, so a graph with thousands of projects
 * cannot cause a StackOverflowError.
 *
 * Tarjan emits a component only after every component it can reach, so the list is in
 * "providers before users" order (reverse topological). The DSM view relies on this order.
 */
public final class StronglyConnectedComponents {

    private StronglyConnectedComponents() {
    }

    /** All SCCs (including single nodes), providers first. Each component's members are sorted. */
    public static List<List<String>> find(GraphView graph) {
        Map<String, Integer> index = new HashMap<>();
        Map<String, Integer> low = new HashMap<>();
        Set<String> onStack = new HashSet<>();
        Deque<String> stack = new ArrayDeque<>();
        List<List<String>> result = new ArrayList<>();
        int[] counter = {0};

        for (String start : graph.nodes()) {
            if (index.containsKey(start)) continue;
            // Each frame: [node, position in its neighbour list]
            Deque<Object[]> work = new ArrayDeque<>();
            work.push(new Object[]{start, 0});
            index.put(start, counter[0]);
            low.put(start, counter[0]);
            counter[0]++;
            stack.push(start);
            onStack.add(start);

            while (!work.isEmpty()) {
                Object[] frame = work.peek();
                String v = (String) frame[0];
                List<String> next = graph.successors(v);
                int i = (Integer) frame[1];
                if (i < next.size()) {
                    frame[1] = i + 1;
                    String w = next.get(i);
                    if (!index.containsKey(w)) {
                        index.put(w, counter[0]);
                        low.put(w, counter[0]);
                        counter[0]++;
                        stack.push(w);
                        onStack.add(w);
                        work.push(new Object[]{w, 0});
                    } else if (onStack.contains(w)) {
                        low.put(v, Math.min(low.get(v), index.get(w)));
                    }
                } else {
                    work.pop();
                    if (!work.isEmpty()) {
                        String parent = (String) work.peek()[0];
                        low.put(parent, Math.min(low.get(parent), low.get(v)));
                    }
                    if (low.get(v).equals(index.get(v))) {
                        List<String> component = new ArrayList<>();
                        String w;
                        do {
                            w = stack.pop();
                            onStack.remove(w);
                            component.add(w);
                        } while (!w.equals(v));
                        Collections.sort(component);
                        result.add(component);
                    }
                }
            }
        }
        return result;
    }
}

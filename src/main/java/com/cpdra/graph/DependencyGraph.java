package com.cpdra.graph;

import com.cpdra.model.Dependency;
import com.cpdra.model.Project;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The "map" of who depends on whom.
 *
 * - Nodes are projects (internal) and libraries (external).
 * - An edge A -> B means "project A uses B".
 * - By default test/provided dependencies are NOT edges for cycles and blast radius
 *   (they don't ship, so they can't break production). They are still listed by {@link #getAllUsers}.
 *
 * Algorithms: Tarjan SCC + Johnson cycles (loops), BFS (blast radius), greedy feedback arc set (what to cut),
 * longest path on the SCC condensation (depth).
 *
 * Immutable after construction; the expensive results are computed once and cached, so the GUI can
 * ask for them on every repaint without recomputing (a version-1 performance bug).
 */
public class DependencyGraph implements GraphView {

    public static final int DEFAULT_CYCLE_CAP = 200;

    private final Map<String, Project> projects = new LinkedHashMap<>();
    private final boolean includeNonProduction;
    private final int cycleCap;
    /** project key -> keys of the internal projects it uses (scope-filtered) */
    private final Map<String, List<String>> internalEdges = new LinkedHashMap<>();
    /** any component key -> keys of projects that use it directly (scope-filtered) */
    private final Map<String, Set<String>> dependents = new LinkedHashMap<>();
    /** any component key -> keys of projects that use it directly in ANY scope */
    private final Map<String, Set<String>> allUsers = new LinkedHashMap<>();

    private final List<List<String>> components;        // all SCCs, providers first
    private List<CyclicGroup> cyclicGroups;            // lazily computed, guarded by "this"
    private final List<String> cycleWarnings = new ArrayList<>();
    private Map<String, ProjectMetrics> metrics;       // lazily computed, guarded by "this"

    public DependencyGraph(Collection<Project> projectList) {
        this(projectList, false, DEFAULT_CYCLE_CAP);
    }

    public DependencyGraph(Collection<Project> projectList, boolean includeNonProduction, int cycleCap) {
        this.includeNonProduction = includeNonProduction;
        this.cycleCap = Math.max(1, cycleCap);
        for (Project p : projectList) {
            projects.put(p.getKey(), p);
        }
        for (Project p : projects.values()) {
            Set<String> internal = new LinkedHashSet<>();
            for (Dependency d : p.getDependencies()) {
                allUsers.computeIfAbsent(d.getKey(), k -> new LinkedHashSet<>()).add(p.getKey());
                if (!includeNonProduction && d.isNonProduction()) continue;
                dependents.computeIfAbsent(d.getKey(), k -> new LinkedHashSet<>()).add(p.getKey());
                if (projects.containsKey(d.getKey())) internal.add(d.getKey());
            }
            internalEdges.put(p.getKey(), List.copyOf(internal));
        }
        this.components = StronglyConnectedComponents.find(this);
    }

    // ------------------------------------------------------------------ GraphView

    @Override
    public List<String> nodes() {
        return new ArrayList<>(projects.keySet());
    }

    @Override
    public List<String> successors(String node) {
        return internalEdges.getOrDefault(node, Collections.emptyList());
    }

    // ------------------------------------------------------------------ basic queries

    public Collection<Project> getProjects() {
        return Collections.unmodifiableCollection(projects.values());
    }

    public Project getProject(String key) {
        return projects.get(key);
    }

    /** Is this key one of the scanned projects (not a third-party library)? */
    public boolean isInternal(String key) {
        return projects.containsKey(key);
    }

    public boolean isIncludeNonProduction() {
        return includeNonProduction;
    }

    public Set<String> getInternalDependencies(String projectKey) {
        return new LinkedHashSet<>(successors(projectKey));
    }

    /** Projects that use this component directly (production scopes only, unless configured otherwise). */
    public Set<String> getDirectDependents(String key) {
        return Collections.unmodifiableSet(dependents.getOrDefault(key, Collections.emptySet()));
    }

    /** Projects that use this component directly in any scope, including test. */
    public Set<String> getAllUsers(String key) {
        return Collections.unmodifiableSet(allUsers.getOrDefault(key, Collections.emptySet()));
    }

    /**
     * Every project that would be affected if this one broke (direct + indirect). Uses BFS, O(V+E) per call.
     * Not cached: caching every node's set costs O(n^2) memory on long chains (found by a 20,000-project test).
     */
    public Set<String> getAllDependents(String key) {
        Set<String> seen = new LinkedHashSet<>();
        Deque<String> queue = new ArrayDeque<>(getDirectDependents(key));
        while (!queue.isEmpty()) {
            String current = queue.poll();
            if (current.equals(key) || !seen.add(current)) continue;
            queue.addAll(getDirectDependents(current));
        }
        return Collections.unmodifiableSet(seen);
    }

    /** Projects affected hop by hop: level 0 = direct users, level 1 = their users, ... (for the animation). */
    public List<Set<String>> getDependentsByHop(String key) {
        List<Set<String>> levels = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        seen.add(key);
        Set<String> frontier = new LinkedHashSet<>(getDirectDependents(key));
        frontier.removeAll(seen);
        while (!frontier.isEmpty()) {
            levels.add(frontier);
            seen.addAll(frontier);
            Set<String> next = new LinkedHashSet<>();
            for (String f : frontier) next.addAll(getDirectDependents(f));
            next.removeAll(seen);
            frontier = next;
        }
        return levels;
    }

    /** All component keys (libraries and projects) that are used by at least one project, in any scope. */
    public Set<String> getAllUsedKeys() {
        return Collections.unmodifiableSet(allUsers.keySet());
    }

    /** Third-party library keys used by at least one project. */
    public Set<String> getLibraryKeys() {
        Set<String> libs = new LinkedHashSet<>();
        for (String k : allUsers.keySet()) if (!isInternal(k)) libs.add(k);
        return libs;
    }

    // ------------------------------------------------------------------ cycles

    /** All strongly connected components in "providers first" order (singletons included). */
    public List<List<String>> getComponents() {
        return components;
    }

    /** The loops: each SCC with 2+ projects, its elementary cycles and the suggested cuts. */
    public synchronized List<CyclicGroup> getCyclicGroups() {
        if (cyclicGroups == null) {
            List<CyclicGroup> groups = new ArrayList<>();
            for (List<String> scc : components) {
                if (scc.size() < 2) continue;
                CycleFinder.Result r = CycleFinder.elementaryCycles(scc, this, cycleCap);
                if (r.isCapped()) {
                    cycleWarnings.add("Cycle listing for " + scc.size() + " tangled projects stopped at "
                            + cycleCap + " cycles (there are more); the SCC itself is complete.");
                }
                List<Edge> cuts = FeedbackArcSet.suggest(scc, this, k -> getDirectDependents(k).size(), cycleCap);
                groups.add(new CyclicGroup(scc, r.getCycles(), r.isCapped(), cuts));
            }
            cyclicGroups = Collections.unmodifiableList(groups);
        }
        return cyclicGroups;
    }

    /**
     * Every elementary circular dependency between projects, e.g. [A, B, C] means A -> B -> C -> A.
     * Each cycle starts at its alphabetically smallest member.
     */
    public List<List<String>> findCycles() {
        List<List<String>> all = new ArrayList<>();
        for (CyclicGroup g : getCyclicGroups()) all.addAll(g.getCycles());
        return all;
    }

    /** Set of internal edges "A->B" that are part of some cycle (used by the GUI to colour them red). */
    public synchronized Set<String> getCycleEdges() {
        Set<String> edges = new LinkedHashSet<>();
        for (CyclicGroup g : getCyclicGroups()) {
            Set<String> members = new LinkedHashSet<>(g.getMembers());
            for (String a : g.getMembers()) {
                for (String b : successors(a)) {
                    if (members.contains(b)) edges.add(a + "->" + b);
                }
            }
        }
        return edges;
    }

    /** The SCC a project belongs to, or a single-member list. */
    public List<String> componentOf(String key) {
        for (List<String> c : components) if (c.contains(key)) return c;
        return List.of(key);
    }

    public synchronized List<String> getCycleWarnings() {
        getCyclicGroups();
        return List.copyOf(cycleWarnings);
    }

    // ------------------------------------------------------------------ metrics

    /** Fan-in, fan-out, instability, depth and blast radius of every project. */
    public synchronized Map<String, ProjectMetrics> getMetrics() {
        if (metrics == null) {
            Map<String, Integer> componentIndex = new HashMap<>();
            for (int i = 0; i < components.size(); i++) {
                for (String k : components.get(i)) componentIndex.put(k, i);
            }
            // depth per component: providers come first, so children are always computed before parents
            int[] depth = new int[components.size()];
            for (int i = 0; i < components.size(); i++) {
                int best = 0;
                for (String member : components.get(i)) {
                    for (String next : successors(member)) {
                        int j = componentIndex.get(next);
                        if (j != i) best = Math.max(best, depth[j] + 1);
                    }
                }
                depth[i] = best;
            }
            Map<String, ProjectMetrics> m = new LinkedHashMap<>();
            for (Project p : projects.values()) {
                String k = p.getKey();
                int ca = 0;
                for (String user : getDirectDependents(k)) if (isInternal(user)) ca++;
                int ce = successors(k).size();
                int external = 0;
                for (Dependency d : p.getDependencies()) {
                    if (!isInternal(d.getKey()) && (includeNonProduction || !d.isNonProduction())) external++;
                }
                double instability = ca + ce == 0 ? 0.0 : (double) ce / (ca + ce);
                m.put(k, new ProjectMetrics(ca, ce, external, instability, depth[componentIndex.get(k)],
                        getAllDependents(k).size()));
            }
            metrics = Collections.unmodifiableMap(m);
        }
        return metrics;
    }

    public ProjectMetrics getMetrics(String key) {
        return getMetrics().get(key);
    }
}

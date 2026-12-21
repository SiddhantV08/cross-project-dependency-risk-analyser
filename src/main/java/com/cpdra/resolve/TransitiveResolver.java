package com.cpdra.resolve;

import com.cpdra.model.Dependency;
import com.cpdra.model.Project;
import com.cpdra.model.Scope;
import com.cpdra.model.Version;
import com.cpdra.parser.EffectiveModelBuilder;
import com.cpdra.parser.PomModel;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;

/**
 * Works out every external library a project really ends up with, the way Maven does.
 *
 * <ul>
 *   <li><b>Nearest wins:</b> breadth-first, so the version closest to the project is kept; on equal depth
 *       the first declaration wins.</li>
 *   <li><b>Scope propagation:</b> Maven's table ({@link Scope#propagate}); test/provided dependencies of a
 *       library are not inherited. When a library is reached again through a production path, it counts as
 *       production.</li>
 *   <li><b>&lt;optional&gt;</b> dependencies of libraries are not inherited, and
 *       <b>&lt;exclusions&gt;</b> apply to the whole sub-tree.</li>
 *   <li><b>dependencyManagement</b> of the project (including imported BOMs) overrides transitive versions.</li>
 * </ul>
 *
 * Internal projects (the ones being scanned) are not expanded. Their libraries are listed in their own
 * resolution, and their risk reaches users through risk propagation, so nothing is counted twice.
 *
 * Thread-safe: library models are cached in a concurrent map.
 */
public final class TransitiveResolver {

    private final PomRepository repository;
    private final EffectiveModelBuilder builder;
    private final Predicate<String> isInternal;
    private final int maxDepth;
    private final Map<String, Optional<Project>> libraryCache = new ConcurrentHashMap<>();

    public TransitiveResolver(PomRepository repository, Map<String, PomModel> scannedModels,
                              Predicate<String> isInternal, int maxDepth) {
        this.repository = repository;
        this.builder = new EffectiveModelBuilder(new RepositoryLookup(scannedModels, repository));
        this.isInternal = isInternal;
        this.maxDepth = Math.max(1, maxDepth);
    }

    public PomRepository getRepository() {
        return repository;
    }

    /** One node waiting in the breadth-first queue. */
    private static final class Node {
        final String key;
        final Version version;
        final Scope scope;
        final int depth;
        final List<String> path;
        final Set<String> exclusions;

        Node(String key, Version version, Scope scope, int depth, List<String> path, Set<String> exclusions) {
            this.key = key;
            this.version = version;
            this.scope = scope;
            this.depth = depth;
            this.path = path;
            this.exclusions = exclusions;
        }
    }

    public DependencyResolution resolve(Project project) {
        String root = project.getKey() + ":" + (project.getVersion() == null ? "?" : project.getVersion().getText());
        Map<String, Version> managed = project.getManagedVersions();

        Map<String, ResolvedDependency> chosen = new LinkedHashMap<>();
        Set<String> unresolved = new LinkedHashSet<>();
        Deque<Node> queue = new ArrayDeque<>();
        for (Dependency d : project.getDependencies()) {
            if (isInternal.test(d.getKey())) continue;
            queue.add(new Node(d.getKey(), d.getVersion(), d.getScopeType(), 1, List.of(root), d.getExclusions()));
        }

        while (!queue.isEmpty()) {
            Node n = queue.poll();
            ResolvedDependency already = chosen.get(n.key);
            if (already != null) {
                // nearest wins for the version; but a production path makes a test-only library production
                if (already.isNonProduction() && !n.scope.isNonProduction()) {
                    List<String> path = new ArrayList<>(n.path);
                    path.add(n.key + ":" + (already.version() == null ? "?" : already.version().getText()));
                    chosen.put(n.key, new ResolvedDependency(n.key, already.version(), n.scope, n.depth, path));
                }
                continue;
            }
            List<String> path = new ArrayList<>(n.path);
            ResolvedDependency r = new ResolvedDependency(n.key, n.version, n.scope, n.depth, path);
            path.add(r.coordinate());
            r = new ResolvedDependency(n.key, n.version, n.scope, n.depth, path);
            chosen.put(n.key, r);

            if (n.version == null || n.depth >= maxDepth) continue;
            Project library = library(n.key, n.version);
            if (library == null) {
                unresolved.add(r.coordinate());
                continue;
            }
            for (Dependency child : library.getDependencies()) {
                if (child.isOptional()) continue;
                Scope scope = n.scope.propagate(child.getScopeType());
                if (scope == null) continue;
                String key = child.getKey();
                if (isInternal.test(key) || key.equals(n.key)) continue;
                if (excluded(n.exclusions, key)) continue;
                Version v = managed.containsKey(key) ? managed.get(key) : child.getVersion();
                Set<String> excl = n.exclusions;
                if (!child.getExclusions().isEmpty()) {
                    excl = new HashSet<>(n.exclusions);
                    excl.addAll(child.getExclusions());
                }
                queue.add(new Node(key, v, scope, n.depth + 1, path, excl));
            }
        }
        return new DependencyResolution(project.getKey(), new ArrayList<>(chosen.values()), unresolved,
                DependencyResolution.Source.RESOLVER);
    }

    private static boolean excluded(Set<String> exclusions, String key) {
        for (String e : exclusions) if (Dependency.matchesExclusion(e, key)) return true;
        return false;
    }

    /** The library's effective model (its own parents, properties and BOMs applied), or null. */
    private Project library(String key, Version version) {
        String coordinate = key + ":" + version.getText();
        return libraryCache.computeIfAbsent(coordinate, c -> {
            int colon = key.indexOf(':');
            PomModel model = repository.find(key.substring(0, colon), key.substring(colon + 1), version.getText());
            if (model == null) return Optional.empty();
            try {
                return Optional.of(builder.build(model));
            } catch (Exception | StackOverflowError e) {
                return Optional.empty(); // a broken library pom: treat as unresolved, never crash
            }
        }).orElse(null);
    }
}

package com.cpdra.resolve;

import com.cpdra.model.Dependency;
import com.cpdra.model.Project;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;

/**
 * The full list of external libraries one project ends up with: its direct dependencies plus
 * (when transitive resolution is on) everything they bring in.
 * Internal projects are NOT expanded: their risk reaches the user through risk propagation instead,
 * so the same vulnerability is not counted twice.
 */
public final class DependencyResolution {

    /** How the list was produced. */
    public enum Source { DIRECT_ONLY, RESOLVER, DEPENDENCY_TREE }

    private final String projectKey;
    private final List<ResolvedDependency> dependencies;
    private final Set<String> unresolved;     // "g:a:v" whose pom we could not find (their children are unknown)
    private final Source source;

    public DependencyResolution(String projectKey, List<ResolvedDependency> dependencies, Set<String> unresolved,
                                Source source) {
        this.projectKey = projectKey;
        this.dependencies = List.copyOf(dependencies);
        this.unresolved = Collections.unmodifiableSet(new LinkedHashSet<>(unresolved));
        this.source = source;
    }

    /** Only what the pom declares (version-1 behaviour, and the fallback when nothing else is known). */
    public static DependencyResolution directOnly(Project project, Predicate<String> isInternal) {
        List<ResolvedDependency> list = new ArrayList<>();
        String root = project.getKey() + ":" + (project.getVersion() == null ? "?" : project.getVersion().getText());
        for (Dependency d : project.getDependencies()) {
            if (isInternal.test(d.getKey())) continue;
            ResolvedDependency r = new ResolvedDependency(d.getKey(), d.getVersion(), d.getScopeType(), 1, List.of(root));
            list.add(new ResolvedDependency(d.getKey(), d.getVersion(), d.getScopeType(), 1,
                    List.of(root, r.coordinate())));
        }
        return new DependencyResolution(project.getKey(), list, Set.of(), Source.DIRECT_ONLY);
    }

    public String getProjectKey() {
        return projectKey;
    }

    public List<ResolvedDependency> getDependencies() {
        return dependencies;
    }

    public List<ResolvedDependency> getTransitive() {
        return dependencies.stream().filter(d -> !d.isDirect()).toList();
    }

    public Set<String> getUnresolved() {
        return unresolved;
    }

    public Source getSource() {
        return source;
    }

    public ResolvedDependency find(String key) {
        for (ResolvedDependency d : dependencies) if (d.key().equals(key)) return d;
        return null;
    }
}

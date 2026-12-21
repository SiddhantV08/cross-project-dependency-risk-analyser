package com.cpdra.resolve;

import com.cpdra.parser.PomModel;

import java.util.ArrayList;
import java.util.List;

/** Asks several repositories in order and returns the first hit. Design pattern: Composite. */
public final class ChainRepository implements PomRepository {

    private final List<PomRepository> repositories;

    public ChainRepository(List<PomRepository> repositories) {
        this.repositories = List.copyOf(repositories);
    }

    @Override
    public PomModel find(String groupId, String artifactId, String version) {
        for (PomRepository r : repositories) {
            PomModel m = r.find(groupId, artifactId, version);
            if (m != null) return m;
        }
        return null;
    }

    /** The union of what every repository knows (a local mirror may know fewer versions than Central). */
    @Override
    public List<String> availableVersions(String groupId, String artifactId) {
        java.util.LinkedHashSet<String> all = new java.util.LinkedHashSet<>();
        for (PomRepository r : repositories) all.addAll(r.availableVersions(groupId, artifactId));
        return new ArrayList<>(all);
    }

    public List<PomRepository> getRepositories() {
        return repositories;
    }

    @Override
    public String describe() {
        List<String> names = new ArrayList<>();
        for (PomRepository r : repositories) names.add(r.describe());
        return names.isEmpty() ? "no repository" : String.join(", ", names);
    }
}

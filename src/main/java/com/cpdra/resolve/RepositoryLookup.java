package com.cpdra.resolve;

import com.cpdra.parser.EffectiveModelBuilder;
import com.cpdra.parser.PomModel;

import java.util.Map;

/**
 * Finds parents and BOMs of LIBRARY poms: first among the scanned projects (a library may use one of
 * your own parent poms), then in the repositories. Library poms come from a repository, so relativePath
 * is ignored here (Maven does the same for poms that come from a repository).
 */
public final class RepositoryLookup implements EffectiveModelBuilder.PomLookup {

    private final Map<String, PomModel> scanned;
    private final PomRepository repository;

    public RepositoryLookup(Map<String, PomModel> scanned, PomRepository repository) {
        this.scanned = scanned == null ? Map.of() : scanned;
        this.repository = repository;
    }

    @Override
    public PomModel findParent(PomModel child) {
        PomModel.ParentRef ref = child.getParent();
        return ref == null ? null : find(ref.groupId, ref.artifactId, ref.version);
    }

    @Override
    public PomModel find(String groupId, String artifactId, String version) {
        PomModel own = scanned.get(groupId + ":" + artifactId);
        if (own != null) return own;
        return repository.find(groupId, artifactId, version);
    }
}

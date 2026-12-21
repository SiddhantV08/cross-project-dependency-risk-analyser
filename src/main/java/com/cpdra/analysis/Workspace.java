package com.cpdra.analysis;

import com.cpdra.config.SuppressionFile;
import com.cpdra.model.Project;
import com.cpdra.parser.PomModel;
import com.cpdra.parser.ProjectLoader;
import com.cpdra.resolve.DependencyResolution;
import com.cpdra.resolve.PomRepository;
import com.cpdra.vuln.VulnerabilitySource;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * Everything that was LOADED for one analysis: projects, warnings, raw poms, resolved dependencies,
 * vulnerability source and suppressions. Analysing a Workspace is pure computation (no I/O), which is
 * what lets the what-if simulator re-run the analysis on edited copies in milliseconds.
 *
 * Immutable; {@link #withProjects} returns a changed copy.
 */
public final class Workspace {

    private final String sourceName;
    private final Path root;
    private final List<Project> projects;
    private final List<String> warnings;
    private final Map<String, PomModel> rawModels;
    private final Map<String, DependencyResolution> resolutions;
    private final VulnerabilitySource vulnerabilities;
    private final SuppressionFile suppressions;
    /** Re-resolves one project after an edit (null = direct dependencies only). */
    private final Function<Project, DependencyResolution> resolver;
    /** Where parents and BOMs outside the scanned folder come from (needed to rebuild edited poms). */
    private final PomRepository repository;

    public Workspace(String sourceName, Path root, List<Project> projects, List<String> warnings,
                     Map<String, PomModel> rawModels, Map<String, DependencyResolution> resolutions,
                     VulnerabilitySource vulnerabilities, SuppressionFile suppressions,
                     Function<Project, DependencyResolution> resolver) {
        this(sourceName, root, projects, warnings, rawModels, resolutions, vulnerabilities, suppressions, resolver, null);
    }

    public Workspace(String sourceName, Path root, List<Project> projects, List<String> warnings,
                     Map<String, PomModel> rawModels, Map<String, DependencyResolution> resolutions,
                     VulnerabilitySource vulnerabilities, SuppressionFile suppressions,
                     Function<Project, DependencyResolution> resolver, PomRepository repository) {
        this.sourceName = sourceName;
        this.root = root;
        this.projects = List.copyOf(projects);
        this.warnings = List.copyOf(warnings);
        this.rawModels = Collections.unmodifiableMap(new LinkedHashMap<>(rawModels == null ? Map.of() : rawModels));
        this.resolutions = Collections.unmodifiableMap(new LinkedHashMap<>(resolutions == null ? Map.of() : resolutions));
        this.vulnerabilities = vulnerabilities;
        this.suppressions = suppressions == null ? SuppressionFile.empty() : suppressions;
        this.resolver = resolver;
        this.repository = repository == null ? PomRepository.NONE : repository;
    }

    /** A workspace made from projects only (tests, version-1 API). */
    public static Workspace of(String sourceName, List<Project> projects, List<String> warnings) {
        return new Workspace(sourceName, null, projects, warnings, null, null, null, null, null);
    }

    /**
     * A copy with some projects replaced. Projects whose dependencies changed are re-resolved;
     * the others keep their (expensive) resolution.
     */
    public Workspace withProjects(List<Project> newProjects) {
        Map<String, Project> old = new LinkedHashMap<>();
        for (Project p : projects) old.put(p.getKey(), p);
        Map<String, DependencyResolution> res = new LinkedHashMap<>();
        for (Project p : newProjects) {
            Project before = old.get(p.getKey());
            DependencyResolution r = resolutions.get(p.getKey());
            // dependencyManagement also steers transitive versions, so it must match too
            if (before != null && r != null && before.getDependencies().equals(p.getDependencies())
                    && before.getManagedVersions().equals(p.getManagedVersions())) {
                res.put(p.getKey(), r);
            } else if (resolver != null) {
                res.put(p.getKey(), resolver.apply(p));
            }
        }
        return new Workspace(sourceName, root, newProjects, warnings, rawModels, res, vulnerabilities, suppressions,
                resolver, repository);
    }

    /**
     * A copy where some pom models were edited (what-if simulator). Every Maven project is rebuilt, because an
     * edit in a parent changes its children; projects whose dependencies did not change keep their resolution.
     * Projects from other ecosystems (package.json, Gradle) are kept as they are.
     */
    public Workspace withRawModels(Map<String, PomModel> edited) {
        Map<String, PomModel> models = new LinkedHashMap<>(rawModels);
        models.putAll(edited);
        Map<String, Project> rebuilt = ProjectLoader.buildProjects(models, repository, new ArrayList<>());
        List<Project> newProjects = new ArrayList<>();
        for (Project p : projects) {
            Project r = rebuilt.get(p.getKey());
            newProjects.add(r != null && rawModels.containsKey(p.getKey()) ? r : p);
        }
        Workspace copy = new Workspace(sourceName, root, projects, warnings, models, resolutions, vulnerabilities,
                suppressions, resolver, repository);
        return copy.withProjects(newProjects);
    }

    public PomRepository getRepository() { return repository; }

    public String getSourceName() { return sourceName; }
    public Path getRoot() { return root; }
    public List<Project> getProjects() { return projects; }
    public List<String> getWarnings() { return warnings; }
    public Map<String, PomModel> getRawModels() { return rawModels; }
    public Map<String, DependencyResolution> getResolutions() { return resolutions; }
    public VulnerabilitySource getVulnerabilities() { return vulnerabilities; }
    public SuppressionFile getSuppressions() { return suppressions; }

    public Project getProject(String key) {
        for (Project p : projects) if (p.getKey().equals(key)) return p;
        return null;
    }

    public List<String> projectKeys() {
        List<String> keys = new ArrayList<>();
        for (Project p : projects) keys.add(p.getKey());
        return keys;
    }
}

package com.cpdra.parser;

import com.cpdra.model.Project;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** What {@link ProjectLoader} found: the projects, the warnings, and the raw pom models (for the auto-fixer). */
public final class LoadResult {

    private final List<Project> projects;
    private final List<String> warnings;
    private final Map<String, PomModel> rawModels;

    public LoadResult(List<Project> projects, List<String> warnings, Map<String, PomModel> rawModels) {
        this.projects = List.copyOf(projects);
        this.warnings = List.copyOf(warnings);
        this.rawModels = Collections.unmodifiableMap(new LinkedHashMap<>(rawModels));
    }

    public List<Project> getProjects() {
        return projects;
    }

    public List<String> getWarnings() {
        return warnings;
    }

    /** Raw pom of each Maven project, by "groupId:artifactId". */
    public Map<String, PomModel> getRawModels() {
        return rawModels;
    }
}

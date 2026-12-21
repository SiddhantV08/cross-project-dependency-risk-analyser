package com.cpdra.risk;

import com.cpdra.config.AnalysisConfig;
import com.cpdra.graph.DependencyGraph;
import com.cpdra.model.Project;
import com.cpdra.resolve.DependencyResolution;
import com.cpdra.vuln.VulnerabilityDatabase;
import com.cpdra.vuln.VulnerabilitySource;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Everything a rule may look at: the graph, the (immutable) config, each project's resolved
 * dependencies and the vulnerability source. Passed into every rule, so rules never reach for
 * global state (this replaced version 1's AppSettings.getInstance() calls inside rules).
 */
public final class AnalysisContext {

    private final DependencyGraph graph;
    private final AnalysisConfig config;
    private final Map<String, DependencyResolution> resolutions;
    private final VulnerabilitySource vulnerabilities;
    private final com.cpdra.resolve.PomRepository repository;

    public AnalysisContext(DependencyGraph graph, AnalysisConfig config,
                           Map<String, DependencyResolution> resolutions, VulnerabilitySource vulnerabilities) {
        this(graph, config, resolutions, vulnerabilities, null);
    }

    /** With the repository that library poms and version lists come from (licenses, staleness). */
    public AnalysisContext(DependencyGraph graph, AnalysisConfig config, Map<String, DependencyResolution> resolutions,
                           VulnerabilitySource vulnerabilities, com.cpdra.resolve.PomRepository repository) {
        this.repository = repository == null ? com.cpdra.resolve.PomRepository.NONE : repository;
        this.graph = graph;
        this.config = config == null ? AnalysisConfig.defaults() : config;
        this.vulnerabilities = vulnerabilities == null ? VulnerabilityDatabase.getInstance() : vulnerabilities;
        Map<String, DependencyResolution> r = new LinkedHashMap<>();
        if (resolutions != null) r.putAll(resolutions);
        if (graph != null) {
            for (Project p : graph.getProjects()) {
                r.computeIfAbsent(p.getKey(), k -> DependencyResolution.directOnly(p, graph::isInternal));
            }
        }
        this.resolutions = Collections.unmodifiableMap(r);
    }

    /** Defaults: direct dependencies only, built-in vulnerability DB. */
    public static AnalysisContext of(DependencyGraph graph) {
        return new AnalysisContext(graph, AnalysisConfig.defaults(), null, null);
    }

    public static AnalysisContext of(DependencyGraph graph, AnalysisConfig config) {
        return new AnalysisContext(graph, config, null, null);
    }

    public DependencyGraph getGraph() {
        return graph;
    }

    public AnalysisConfig getConfig() {
        return config;
    }

    public DependencyResolution getResolution(String projectKey) {
        return resolutions.get(projectKey);
    }

    public Map<String, DependencyResolution> getResolutions() {
        return resolutions;
    }

    public com.cpdra.resolve.PomRepository getRepository() {
        return repository;
    }

    public VulnerabilitySource getVulnerabilities() {
        return vulnerabilities;
    }
}

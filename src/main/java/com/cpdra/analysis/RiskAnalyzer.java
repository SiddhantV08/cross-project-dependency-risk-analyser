package com.cpdra.analysis;

import com.cpdra.config.AnalysisConfig;
import com.cpdra.config.SuppressionFile;
import com.cpdra.graph.DependencyGraph;
import com.cpdra.model.Project;
import com.cpdra.risk.AnalysisContext;
import com.cpdra.risk.RiskFinding;
import com.cpdra.risk.RiskRule;
import com.cpdra.risk.rules.CircularDependencyRule;
import com.cpdra.risk.rules.MissingVersionRule;
import com.cpdra.risk.rules.SinglePointOfFailureRule;
import com.cpdra.risk.rules.SnapshotDependencyRule;
import com.cpdra.risk.rules.VersionConflictRule;
import com.cpdra.risk.rules.VulnerableLibraryRule;
import com.cpdra.vuln.VulnerabilityDatabase;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * The main "engine". It builds the graph, runs every rule, scores every project
 * and tells its listeners when it is done.
 *
 * It only knows the RiskRule interface, never the concrete rules,
 * so new rules can be added without changing this class (Strategy pattern).
 * It notifies AnalysisListeners (Observer pattern). The listener list is a CopyOnWriteArrayList,
 * so listeners may be added from the GUI thread while an analysis runs on a background thread.
 */
public class RiskAnalyzer {

    private final AnalysisConfig config;
    private final List<RiskRule> rules = new CopyOnWriteArrayList<>();
    private final List<AnalysisListener> listeners = new CopyOnWriteArrayList<>();
    private volatile com.cpdra.util.HttpTransport http; // null = real network when config.isOnline()

    public RiskAnalyzer(AnalysisConfig config) {
        this.config = config == null ? AnalysisConfig.defaults() : config;
    }

    /** Replaces the network (tests plug in a fake that serves recorded responses). */
    public RiskAnalyzer withTransport(com.cpdra.util.HttpTransport transport) {
        this.http = transport;
        return this;
    }

    /** An analyser with all the built-in rules switched on and the default config. */
    public static RiskAnalyzer withDefaultRules() {
        return withDefaultRules(AnalysisConfig.defaults());
    }

    public static RiskAnalyzer withDefaultRules(AnalysisConfig config) {
        RiskAnalyzer analyzer = new RiskAnalyzer(config);
        analyzer.addRule(new CircularDependencyRule());
        analyzer.addRule(new VulnerableLibraryRule());
        analyzer.addRule(new VersionConflictRule());
        analyzer.addRule(new SinglePointOfFailureRule());
        analyzer.addRule(new MissingVersionRule());
        analyzer.addRule(new SnapshotDependencyRule());
        return analyzer;
    }

    public AnalysisConfig getConfig() {
        return config;
    }

    public void addRule(RiskRule rule) {
        if (rule != null) rules.add(rule);
    }

    public List<RiskRule> getRules() {
        return Collections.unmodifiableList(rules);
    }

    public void addListener(AnalysisListener listener) {
        if (listener != null) listeners.add(listener);
    }

    public void removeListener(AnalysisListener listener) {
        listeners.remove(listener);
    }

    /** Load every build file in a folder and analyse it. Returns null (and notifies listeners) on I/O errors. */
    public RiskReport analyzeFolder(Path folder) {
        Workspace workspace;
        try {
            workspace = loadWorkspace(folder);
        } catch (IOException | RuntimeException e) {
            for (AnalysisListener l : listeners) l.onAnalysisFailed(e.getMessage());
            return null;
        }
        return analyze(workspace);
    }

    public Workspace loadWorkspace(Path folder) throws IOException {
        return new WorkspaceLoader(config, msg -> {
            for (AnalysisListener l : listeners) l.onProgress(msg);
        }, http).load(folder);
    }

    /** Version-1 API: analyse projects that are already loaded (direct dependencies only). */
    public RiskReport analyze(String sourceName, List<Project> projects, List<String> warnings) {
        return analyze(Workspace.of(sourceName, projects, warnings));
    }

    /** Pure computation: no files, no network. */
    public RiskReport analyze(Workspace workspace) {
        for (AnalysisListener l : listeners) l.onAnalysisStarted(workspace.getSourceName(), workspace.getProjects().size());

        DependencyGraph graph = new DependencyGraph(workspace.getProjects(), config.isIncludeNonProductionEdges(),
                config.getCycleCap());
        AnalysisContext context = new AnalysisContext(graph, config, workspace.getResolutions(),
                workspace.getVulnerabilities() == null ? VulnerabilityDatabase.getInstance() : workspace.getVulnerabilities(),
                workspace.getRepository());
        List<String> warnings = new ArrayList<>(workspace.getWarnings());

        // 1. Run every rule (polymorphism: each rule's own check() runs). One broken rule must not kill the run.
        List<RiskFinding> allFindings = new ArrayList<>();
        List<RiskRule> toRun = new ArrayList<>(rules);
        if (config.getPolicy().hasRules()) toRun.add(new com.cpdra.policy.PolicyRule(config.getPolicy()));
        for (RiskRule rule : toRun) {
            try {
                allFindings.addAll(rule.check(context));
            } catch (RuntimeException e) {
                warnings.add("Rule \"" + rule.getName() + "\" failed and was skipped: " + e);
            }
        }
        warnings.addAll(graph.getCycleWarnings());

        // 2. Suppressions (.cpdra-ignore)
        SuppressionFile.Result filtered = workspace.getSuppressions().apply(allFindings);
        warnings.addAll(filtered.warnings());

        // 3. Scores
        ScoringModel model = new ScoringModel(config);
        List<ProjectScore> scores = model.score(graph, filtered.active());
        int overall = model.overall(scores);

        // 4. Monte Carlo blast radius
        MonteCarloResult mc = null;
        if (config.getMonteCarloTrials() > 0 && !scores.isEmpty()) {
            mc = new MonteCarloSimulator(config.getMonteCarloTrials(), config.getSeed())
                    .run(graph, MonteCarloSimulator.probabilitiesFromScores(scores, config.getMaxFailureProbability()));
        }

        RiskReport report = new RiskReport(workspace, graph, config, filtered.active(), filtered.suppressed(), scores,
                warnings, overall, mc, context.getVulnerabilities().describe())
                .withPolicyGates(com.cpdra.policy.PolicyGates.evaluate(config.getPolicy(), overall, scores, filtered.active()));
        for (AnalysisListener l : listeners) l.onAnalysisFinished(report);
        return report;
    }
}

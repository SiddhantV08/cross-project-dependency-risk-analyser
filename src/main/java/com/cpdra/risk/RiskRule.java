package com.cpdra.risk;

import com.cpdra.graph.DependencyGraph;

import java.util.List;

/**
 * One kind of risk check. Every rule looks at the whole analysis context and returns what it found.
 * The analyser does not know or care which rules exist: it just calls check() on each.
 *
 * Design pattern: Strategy. OOM concept: polymorphism.
 */
public interface RiskRule {

    /** Stable machine id, e.g. "vulnerable-library" (used in SARIF, suppressions, baselines). */
    String getId();

    String getName();

    String getDescription();

    List<RiskFinding> check(AnalysisContext context);

    /** Convenience for simple callers and tests: default config, direct dependencies, built-in DB. */
    default List<RiskFinding> check(DependencyGraph graph) {
        return check(AnalysisContext.of(graph));
    }
}

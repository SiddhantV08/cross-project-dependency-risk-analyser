package com.cpdra.analysis;

/**
 * Anyone who wants to be told when an analysis starts and finishes (for example the GUI).
 * Callbacks arrive on the ANALYSIS thread; a Swing listener should be wrapped in
 * {@code ui.SwingAnalysisListener}, which moves every callback onto the Swing thread in one place.
 *
 * Design pattern: Observer.
 */
public interface AnalysisListener {

    void onAnalysisStarted(String sourceName, int projectCount);

    void onAnalysisFinished(RiskReport report);

    void onAnalysisFailed(String message);

    /** Optional progress text ("resolving transitive dependencies..."). */
    default void onProgress(String message) {
    }
}

package com.cpdra.ui;

import com.cpdra.analysis.AnalysisListener;
import com.cpdra.analysis.RiskReport;

import javax.swing.SwingUtilities;

/**
 * Wraps a GUI listener so EVERY callback runs on the Swing event thread (EDT).
 * Swing components may only be touched from the EDT; the analysis runs on a background thread.
 * Version 1 sprinkled invokeLater in each callback; now it is done in ONE place.
 *
 * Design pattern: Decorator around an Observer.
 */
public final class SwingAnalysisListener implements AnalysisListener {

    private final AnalysisListener target;

    public SwingAnalysisListener(AnalysisListener target) {
        this.target = target;
    }

    private static void onEdt(Runnable r) {
        if (SwingUtilities.isEventDispatchThread()) r.run();
        else SwingUtilities.invokeLater(r);
    }

    @Override
    public void onAnalysisStarted(String sourceName, int projectCount) {
        onEdt(() -> target.onAnalysisStarted(sourceName, projectCount));
    }

    @Override
    public void onAnalysisFinished(RiskReport report) {
        onEdt(() -> target.onAnalysisFinished(report));
    }

    @Override
    public void onAnalysisFailed(String message) {
        onEdt(() -> target.onAnalysisFailed(message));
    }

    @Override
    public void onProgress(String message) {
        onEdt(() -> target.onProgress(message));
    }
}

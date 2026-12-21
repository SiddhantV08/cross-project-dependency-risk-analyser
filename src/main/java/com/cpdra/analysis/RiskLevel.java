package com.cpdra.analysis;

import com.cpdra.config.AnalysisConfig;

/** Overall label for a project, worked out from its 0-100 score. */
public enum RiskLevel {
    LOW, MEDIUM, HIGH;

    /** Using the default thresholds (Medium from 25, High from 50). */
    public static RiskLevel fromScore(int score) {
        return fromScore(score, AnalysisConfig.defaults());
    }

    public static RiskLevel fromScore(int score, AnalysisConfig config) {
        if (score >= config.getHighRiskFrom()) return HIGH;
        if (score >= config.getMediumRiskFrom()) return MEDIUM;
        return LOW;
    }
}

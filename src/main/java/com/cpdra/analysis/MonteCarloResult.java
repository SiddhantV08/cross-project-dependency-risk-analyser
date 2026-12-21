package com.cpdra.analysis;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Outcome of the Monte Carlo blast-radius simulation.
 *
 * @param trials             number of simulated "days"
 * @param expectedAffected   average number of projects broken per trial
 * @param stdDev             standard deviation of that number
 * @param probabilityAnyFailure share of trials in which at least one project broke
 * @param histogram          histogram[k] = number of trials in which exactly k projects were broken
 * @param expectedImpact     per project: average number of projects it breaks per trial (itself + dependents), sorted high to low
 * @param failureProbability per project: the failure probability that was used
 */
public record MonteCarloResult(int trials, double expectedAffected, double stdDev, double probabilityAnyFailure,
                               int[] histogram, Map<String, Double> expectedImpact, Map<String, Double> failureProbability) {

    public MonteCarloResult {
        histogram = histogram.clone();
        expectedImpact = Collections.unmodifiableMap(new LinkedHashMap<>(expectedImpact));
        failureProbability = Collections.unmodifiableMap(new LinkedHashMap<>(failureProbability));
    }

    /** The project whose failure costs the most on average, or null. */
    public String mostCritical() {
        return expectedImpact.isEmpty() ? null : expectedImpact.keySet().iterator().next();
    }
}

package com.cpdra.analysis;

import com.cpdra.graph.DependencyGraph;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.SplittableRandom;

/**
 * Probabilistic blast radius. Each project fails independently with probability
 * p = maxFailureProbability x score / 100 (or a value you give). In every trial we roll the dice for
 * every project, break the ones that fail plus everything that depends on them, and count.
 * After N trials (default 10,000) we know the EXPECTED number of broken projects and which project's
 * failure costs the most on average. A seeded RNG makes results repeatable (and testable).
 */
public final class MonteCarloSimulator {

    private final int trials;
    private final long seed;

    public MonteCarloSimulator(int trials, long seed) {
        if (trials <= 0) throw new IllegalArgumentException("trials must be positive");
        this.trials = trials;
        this.seed = seed;
    }

    /** Failure probability from the risk score. */
    public static Map<String, Double> probabilitiesFromScores(List<ProjectScore> scores, double maxProbability) {
        Map<String, Double> p = new LinkedHashMap<>();
        for (ProjectScore s : scores) p.put(s.getProject().getKey(), maxProbability * s.getScore() / 100.0);
        return p;
    }

    public MonteCarloResult run(DependencyGraph graph, Map<String, Double> failureProbability) {
        List<String> keys = new ArrayList<>(failureProbability.keySet());
        int n = keys.size();
        double[] p = new double[n];
        List<Set<String>> closure = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            p[i] = Math.max(0, Math.min(1, failureProbability.get(keys.get(i))));
            Set<String> c = new HashSet<>(graph.getAllDependents(keys.get(i)));
            c.add(keys.get(i));
            closure.add(c);
        }

        SplittableRandom random = new SplittableRandom(seed);
        int[] histogram = new int[n + 1];
        double[] impactSum = new double[n];
        double sum = 0;
        double sumSq = 0;
        int anyFailure = 0;
        Set<String> broken = new HashSet<>();
        for (int t = 0; t < trials; t++) {
            broken.clear();
            for (int i = 0; i < n; i++) {
                if (random.nextDouble() < p[i]) {
                    broken.addAll(closure.get(i));
                    impactSum[i] += closure.get(i).size();
                }
            }
            int k = broken.size();
            histogram[k]++;
            sum += k;
            sumSq += (double) k * k;
            if (k > 0) anyFailure++;
        }
        double mean = sum / trials;
        double variance = Math.max(0, sumSq / trials - mean * mean);

        List<Integer> order = new ArrayList<>();
        for (int i = 0; i < n; i++) order.add(i);
        order.sort((a, b) -> Double.compare(impactSum[b], impactSum[a]) != 0
                ? Double.compare(impactSum[b], impactSum[a]) : keys.get(a).compareTo(keys.get(b)));
        Map<String, Double> impact = new LinkedHashMap<>();
        for (int i : order) impact.put(keys.get(i), impactSum[i] / trials);
        return new MonteCarloResult(trials, mean, Math.sqrt(variance), (double) anyFailure / trials,
                histogram, impact, failureProbability);
    }
}

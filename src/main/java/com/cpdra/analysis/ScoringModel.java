package com.cpdra.analysis;

import com.cpdra.config.AnalysisConfig;
import com.cpdra.graph.DependencyGraph;
import com.cpdra.model.Project;
import com.cpdra.risk.RiskFinding;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Turns findings into 0-100 scores. Full formula with examples in docs/SCORING.md.
 *
 * <pre>
 * weight(f)    = severityWeight x scopeFactor x (1.5 if known exploited) / sqrt(#projects charged)
 *                (LOW 1, MEDIUM 3, HIGH 7, CRITICAL 15; a loop shared by n projects is split between them)
 * own(p)       = 100 * (1 - exp(-sum(weights) / K))                 K = 20, saturating: 3 vs 5 criticals differ
 * inherited(p) = decay * max over internal deps d outside p's loop of combine(own(d), inherited(d))   decay 0.5/hop
 * base(p)      = combine(own, inherited) = 100 - (100-own)(100-inherited)/100   ("probabilistic OR")
 * score(p)     = min(100, base * (1 + 0.3 * blastRadius/(n-1)))     criticality: many users -> more important
 * overall      = 0.5 * max(score) + 0.5 * mean(score weighted by 1 + blastRadius)
 * </pre>
 * Version 1 used a plain additive sum capped at 100 (3 criticals == 5 criticals), charged every loop member
 * the full penalty, ignored dependencies entirely and averaged the overall score (one disaster among
 * 20 clean projects disappeared).
 */
public final class ScoringModel {

    private final AnalysisConfig config;

    public ScoringModel(AnalysisConfig config) {
        this.config = config;
    }

    /** Score weight of one finding for ONE of the projects it is charged to. */
    public double weightOf(RiskFinding f) {
        double w = f.getSeverity().getWeight() * f.getWeightFactor();
        if (f.isKnownExploited()) w *= config.getExploitedMultiplier();
        int shared = Math.max(1, f.chargedProjects().size());
        return w / Math.sqrt(shared);
    }

    /** 100 * (1 - e^(-x/K)). */
    public double saturate(double rawWeight) {
        return 100.0 * (1.0 - Math.exp(-rawWeight / config.getSaturationK()));
    }

    /** "At least one of the two goes wrong": 100 - (100-a)(100-b)/100. */
    public static double combine(double a, double b) {
        return 100.0 - (100.0 - a) * (100.0 - b) / 100.0;
    }

    public List<ProjectScore> score(DependencyGraph graph, List<RiskFinding> findings) {
        Collection<Project> projects = graph.getProjects();
        int n = projects.size();

        // 1. own risk
        Map<String, Double> raw = new LinkedHashMap<>();
        Map<String, List<RiskFinding>> mine = new LinkedHashMap<>();
        for (Project p : projects) {
            raw.put(p.getKey(), 0.0);
            mine.put(p.getKey(), new ArrayList<>());
        }
        for (RiskFinding f : findings) {
            double w = weightOf(f);
            for (String k : f.chargedProjects()) {
                if (!raw.containsKey(k)) continue;
                raw.merge(k, w, Double::sum);
                mine.get(k).add(f);
            }
        }
        Map<String, Double> own = new LinkedHashMap<>();
        for (Map.Entry<String, Double> e : raw.entrySet()) own.put(e.getKey(), saturate(e.getValue()));

        // 2. inherited risk, over the SCC condensation (a DAG), providers first.
        //    Projects in the same loop do not inherit from each other: the loop finding already charges them,
        //    and inheriting around a loop would make risk feed back on itself.
        Map<String, Double> inherited = new LinkedHashMap<>();
        Map<String, String> from = new LinkedHashMap<>();
        double decay = config.getPropagationDecay();
        for (List<String> component : graph.getComponents()) {
            double best = 0;
            String bestFrom = null;
            for (String member : component) {
                for (String d : graph.successors(member)) {
                    if (component.contains(d)) continue;
                    double v = decay * combine(own.get(d), inherited.get(d));
                    if (v > best + 1e-9) {
                        best = v;
                        bestFrom = d;
                    }
                }
            }
            for (String member : component) {
                inherited.put(member, best);
                from.put(member, bestFrom);
            }
        }

        // 3. criticality and final score
        List<ProjectScore> scores = new ArrayList<>();
        for (Project p : projects) {
            String k = p.getKey();
            int blast = graph.getAllDependents(k).size();
            double base = combine(own.get(k), inherited.get(k));
            double crit = n > 1 ? (double) blast / (n - 1) : 0;
            double total = Math.min(100.0, base * (1 + config.getCriticalityWeight() * crit));
            int score = (int) Math.round(total);
            double bonus = Math.max(0, total - base);
            String inheritedFromName = from.get(k) == null ? null : graph.getProject(from.get(k)).getName();
            scores.add(new ProjectScore(p, mine.get(k), own.get(k), inherited.get(k),
                    inherited.get(k) < 0.5 ? null : inheritedFromName, bonus, score,
                    RiskLevel.fromScore(score, config), blast, graph.getMetrics(k)));
        }
        return scores;
    }

    /** Blend of the worst project and the blast-radius-weighted mean. */
    public int overall(List<ProjectScore> scores) {
        if (scores.isEmpty()) return 0;
        double max = 0;
        double sum = 0;
        double weights = 0;
        for (ProjectScore s : scores) {
            max = Math.max(max, s.getScore());
            double w = 1 + s.getAffectedProjects();
            sum += w * s.getScore();
            weights += w;
        }
        double blend = config.getOverallMaxBlend();
        return (int) Math.round(blend * max + (1 - blend) * (sum / weights));
    }
}

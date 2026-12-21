package com.cpdra.risk;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Shared code for all rules: stores the id, name and description, and gives a short way to create
 * findings. Subclasses only write findRisks().
 *
 * Design pattern: Template Method. check() is final and fixes the steps:
 *   1. skip empty graphs, 2. let the subclass find risks, 3. drop duplicates (same fingerprint),
 *   4. hand back a read-only list.
 * OOM concepts: abstract class, inheritance, protected members.
 */
public abstract class AbstractRiskRule implements RiskRule {

    private final String id;
    private final String name;
    private final String description;

    protected AbstractRiskRule(String id, String name, String description) {
        this.id = id;
        this.name = name;
        this.description = description;
    }

    @Override
    public String getId() {
        return id;
    }

    @Override
    public String getName() {
        return name;
    }

    @Override
    public String getDescription() {
        return description;
    }

    @Override
    public final List<RiskFinding> check(AnalysisContext context) {
        List<RiskFinding> results = new ArrayList<>();
        if (context != null && context.getGraph() != null && !context.getGraph().getProjects().isEmpty()) {
            findRisks(context, results);
        }
        Map<String, RiskFinding> unique = new LinkedHashMap<>();
        for (RiskFinding f : results) unique.putIfAbsent(f.getFingerprint(), f);
        return Collections.unmodifiableList(new ArrayList<>(unique.values()));
    }

    /** Each rule adds its findings to the list. */
    protected abstract void findRisks(AnalysisContext context, List<RiskFinding> results);

    /** Starts a finding pre-filled with this rule's id and name. */
    protected RiskFinding.Builder finding(Severity severity) {
        return RiskFinding.builder(id, name, severity);
    }

    /** Short display name for a project key. */
    protected String nameOf(AnalysisContext context, String key) {
        return context.getGraph().getProject(key) != null ? context.getGraph().getProject(key).getName() : key;
    }
}

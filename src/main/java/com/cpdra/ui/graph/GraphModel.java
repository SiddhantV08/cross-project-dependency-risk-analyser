package com.cpdra.ui.graph;

import com.cpdra.analysis.ProjectScore;
import com.cpdra.analysis.RiskLevel;
import com.cpdra.analysis.RiskReport;
import com.cpdra.graph.DependencyGraph;
import com.cpdra.graph.ProjectMetrics;
import com.cpdra.model.Dependency;
import com.cpdra.model.Project;
import com.cpdra.risk.RiskFinding;
import com.cpdra.risk.Severity;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * What the graph view shows: one node per project (and optionally per directly used library) and one
 * link per dependency. Built once per report; immutable. Has no Swing code, so it is also used for PNG export.
 */
public final class GraphModel {

    /** A project or a library in the picture. */
    public static final class Node {
        public final String key;
        public final String label;
        public final boolean library;
        public final RiskLevel level;        // projects: score level; libraries: from their worst vulnerability
        public final int score;              // projects only
        public final Severity worst;         // worst finding on this node, null if none
        public final int blastRadius;
        public final String tooltip;         // HTML

        Node(String key, String label, boolean library, RiskLevel level, int score, Severity worst, int blastRadius,
             String tooltip) {
            this.key = key;
            this.label = label;
            this.library = library;
            this.level = level;
            this.score = score;
            this.worst = worst;
            this.blastRadius = blastRadius;
            this.tooltip = tooltip;
        }
    }

    /** A dependency arrow "from uses to". */
    public record Link(String from, String to, boolean cycle, boolean library, boolean nonProduction) {
    }

    private final Map<String, Node> nodes;
    private final List<Link> links;
    private final Map<String, Set<String>> out = new LinkedHashMap<>();
    private final Map<String, Set<String>> in = new LinkedHashMap<>();

    public GraphModel(Map<String, Node> nodes, List<Link> links) {
        this.nodes = Collections.unmodifiableMap(new LinkedHashMap<>(nodes));
        this.links = List.copyOf(links);
        for (Link l : links) {
            out.computeIfAbsent(l.from(), k -> new LinkedHashSet<>()).add(l.to());
            in.computeIfAbsent(l.to(), k -> new LinkedHashSet<>()).add(l.from());
        }
    }

    public Map<String, Node> getNodes() { return nodes; }
    public List<Link> getLinks() { return links; }
    public Node node(String key) { return nodes.get(key); }

    /** Everything that would be affected if {@code key} broke (all nodes that reach it). */
    public Set<String> dependentsOf(String key) {
        return closure(key, in);
    }

    /** Everything {@code key} relies on, directly or indirectly. */
    public Set<String> dependenciesOf(String key) {
        return closure(key, out);
    }

    /** Hop-by-hop dependents (for the ripple animation). Level 0 is the node itself. */
    public List<Set<String>> dependentsByHop(String key) {
        List<Set<String>> levels = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>(List.of(key));
        Set<String> frontier = new LinkedHashSet<>(List.of(key));
        while (!frontier.isEmpty()) {
            levels.add(frontier);
            Set<String> next = new LinkedHashSet<>();
            for (String f : frontier) {
                for (String user : in.getOrDefault(f, Set.of())) if (seen.add(user)) next.add(user);
            }
            frontier = next;
        }
        return levels;
    }

    private static Set<String> closure(String start, Map<String, Set<String>> adj) {
        Set<String> seen = new LinkedHashSet<>();
        List<String> todo = new ArrayList<>(adj.getOrDefault(start, Set.of()));
        while (!todo.isEmpty()) {
            String k = todo.remove(todo.size() - 1);
            if (k.equals(start) || !seen.add(k)) continue;
            todo.addAll(adj.getOrDefault(k, Set.of()));
        }
        return seen;
    }

    /** Builds the picture of a report. Libraries: the external libraries the projects declare directly. */
    public static GraphModel from(RiskReport report, boolean includeLibraries) {
        DependencyGraph graph = report.getGraph();
        Map<String, Severity> worst = new LinkedHashMap<>();
        Map<String, List<RiskFinding>> byLibrary = new LinkedHashMap<>();
        for (RiskFinding f : report.getFindings()) {
            for (String p : f.chargedProjects()) worst.merge(p, f.getSeverity(), GraphModel::max);
            if (f.getLibraryKey() != null && f.getCveId() != null) {
                byLibrary.computeIfAbsent(f.getLibraryKey(), k -> new ArrayList<>()).add(f);
            }
        }
        Map<String, Node> nodes = new LinkedHashMap<>();
        for (ProjectScore s : report.getScores()) {
            Project p = s.getProject();
            nodes.put(p.getKey(), new Node(p.getKey(), p.getName(), false, s.getLevel(), s.getScore(),
                    worst.get(p.getKey()), s.getAffectedProjects(), projectTooltip(s, worst.get(p.getKey()))));
        }
        Set<String> cycleEdges = graph.getCycleEdges();
        List<Link> links = new ArrayList<>();
        for (Project p : graph.getProjects()) {
            for (String target : graph.getInternalDependencies(p.getKey())) {
                links.add(new Link(p.getKey(), target, cycleEdges.contains(p.getKey() + "->" + target), false, false));
            }
        }
        if (includeLibraries) {
            Map<String, Set<String>> versions = new LinkedHashMap<>();
            Map<String, Set<String>> users = new LinkedHashMap<>();
            for (Project p : graph.getProjects()) {
                for (Dependency d : p.getDependencies()) {
                    if (graph.isInternal(d.getKey())) continue;
                    versions.computeIfAbsent(d.getKey(), k -> new LinkedHashSet<>()).add(d.hasVersion() ? d.getVersion().getText() : "?");
                    users.computeIfAbsent(d.getKey(), k -> new LinkedHashSet<>()).add(p.getName());
                    links.add(new Link(p.getKey(), d.getKey(), false, true, d.isNonProduction()));
                }
            }
            for (String lib : versions.keySet()) {
                // only the versions declared directly (the ones these arrows stand for); a vulnerable
                // transitive copy elsewhere must not paint a fixed direct version red
                List<RiskFinding> vulns = new ArrayList<>();
                for (RiskFinding f : byLibrary.getOrDefault(lib, List.of())) {
                    if (versions.get(lib).contains(f.getVersion())) vulns.add(f);
                }
                Severity w = null;
                for (RiskFinding f : vulns) w = max(w, f.getSeverity());
                RiskLevel level = w == null ? RiskLevel.LOW : w.isAtLeast(Severity.HIGH) ? RiskLevel.HIGH : RiskLevel.MEDIUM;
                nodes.put(lib, new Node(lib, lib.substring(lib.indexOf(':') + 1), true, level, 0, w,
                        users.get(lib).size(), libraryTooltip(lib, versions.get(lib), users.get(lib), vulns)));
            }
        }
        return new GraphModel(nodes, links);
    }

    private static Severity max(Severity a, Severity b) {
        if (a == null) return b;
        if (b == null) return a;
        return a.compareTo(b) >= 0 ? a : b;
    }

    private static String projectTooltip(ProjectScore s, Severity worst) {
        ProjectMetrics m = s.getMetrics();
        StringBuilder t = new StringBuilder("<html><b>").append(esc(s.getProject().getName())).append("</b><br>")
                .append(esc(s.getProject().getKey())).append("<br><br>")
                .append("Score <b>").append(s.getScore()).append("</b>/100 (").append(s.getLevel()).append(")<br>")
                .append(String.format(Locale.ROOT, "&nbsp;own risk %.0f<br>", s.getOwnRisk()))
                .append(String.format(Locale.ROOT, "&nbsp;inherited %.0f", s.getInheritedRisk()));
        if (s.getInheritedFrom() != null) t.append(" (from ").append(esc(s.getInheritedFrom())).append(')');
        t.append(String.format(Locale.ROOT, "<br>&nbsp;criticality +%.0f<br>", s.getCriticalityBonus()));
        t.append("Findings: ").append(s.getFindings().size());
        if (worst != null) t.append(" (worst ").append(worst).append(')');
        if (m != null) {
            t.append(String.format(Locale.ROOT, "<br>Fan-in %d, fan-out %d, instability %.2f, depth %d",
                    m.fanIn(), m.fanOut(), m.instability(), m.depth()));
        }
        t.append("<br>If it breaks: ").append(s.getAffectedProjects()).append(" project(s) affected</html>");
        return t.toString();
    }

    private static String libraryTooltip(String lib, Set<String> versions, Set<String> users, List<RiskFinding> vulns) {
        StringBuilder t = new StringBuilder("<html><b>").append(esc(lib)).append("</b><br>Versions: ")
                .append(esc(String.join(", ", versions))).append("<br>Used by ").append(users.size()).append(": ")
                .append(esc(String.join(", ", users)));
        Set<String> cves = new LinkedHashSet<>();
        for (RiskFinding f : vulns) cves.add(f.getCveId() + " (" + f.getSeverity() + ")");
        if (!cves.isEmpty()) t.append("<br><font color='#b91c1c'>").append(esc(String.join(", ", cves))).append("</font>");
        return t.append("</html>").toString();
    }

    static String esc(String s) {
        return s == null ? "" : s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }
}

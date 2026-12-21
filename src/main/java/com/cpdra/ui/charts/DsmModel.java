package com.cpdra.ui.charts;

import com.cpdra.analysis.ProjectScore;
import com.cpdra.analysis.RiskLevel;
import com.cpdra.analysis.RiskReport;
import com.cpdra.graph.CyclicGroup;
import com.cpdra.graph.DependencyGraph;
import com.cpdra.graph.Edge;
import com.cpdra.model.Dependency;
import com.cpdra.model.Project;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Dependency Structure Matrix: a square table where cell (row, column) is marked when the ROW project uses
 * the COLUMN project.
 *
 * Rows are in "providers first" order of the strongly connected components (Tarjan). Without loops, every mark
 * is then BELOW the diagonal (a project only uses projects listed before it). A loop forms a block on the
 * diagonal with marks above it, which is why architects like DSMs: tangles jump out even with hundreds of
 * projects, where a node-link drawing turns into spaghetti.
 */
public final class DsmModel {

    /** What a cell holds. */
    public enum Mark { NONE, USES, USES_NON_PRODUCTION, LOOP }

    /** A loop's position on the diagonal: rows [start, end). */
    public record Block(int start, int end) {
    }

    private final List<String> keys = new ArrayList<>();
    private final List<String> names = new ArrayList<>();
    private final List<RiskLevel> levels = new ArrayList<>();
    private final List<Integer> scores = new ArrayList<>();
    private final List<Block> blocks = new ArrayList<>();
    private final Mark[][] marks;
    private final Map<String, String> scopes = new HashMap<>();
    private final Set<Edge> suggestedCuts = new HashSet<>();
    private final Map<String, Integer> blockOf = new HashMap<>();

    public DsmModel(RiskReport report) {
        DependencyGraph graph = report.getGraph();
        for (List<String> scc : graph.getComponents()) {
            List<String> members = new ArrayList<>(scc);
            members.sort((a, b) -> name(report, a).compareToIgnoreCase(name(report, b)));
            int start = keys.size();
            for (String k : members) {
                keys.add(k);
                names.add(name(report, k));
                ProjectScore s = report.getScoreFor(k);
                levels.add(s == null ? RiskLevel.LOW : s.getLevel());
                scores.add(s == null ? 0 : s.getScore());
            }
            if (members.size() > 1) {
                for (String k : members) blockOf.put(k, blocks.size());
                blocks.add(new Block(start, keys.size()));
            }
        }
        for (CyclicGroup g : graph.getCyclicGroups()) suggestedCuts.addAll(g.getSuggestedCuts());

        int n = keys.size();
        Map<String, Integer> index = new HashMap<>();
        for (int i = 0; i < n; i++) index.put(keys.get(i), i);
        marks = new Mark[n][n];
        for (Mark[] row : marks) java.util.Arrays.fill(row, Mark.NONE);
        for (int i = 0; i < n; i++) {
            Project p = graph.getProject(keys.get(i));
            if (p == null) continue;
            for (Dependency d : p.getDependencies()) {
                Integer j = index.get(d.getKey());
                if (j == null || j == i) continue;
                scopes.put(i + ">" + j, d.getScope());
                Integer bi = blockOf.get(keys.get(i));
                boolean loop = bi != null && bi.equals(blockOf.get(d.getKey()))
                        && graph.getInternalDependencies(keys.get(i)).contains(d.getKey());
                if (loop) marks[i][j] = Mark.LOOP;
                else if (d.isNonProduction()) marks[i][j] = Mark.USES_NON_PRODUCTION;
                else marks[i][j] = Mark.USES;
            }
        }
    }

    private static String name(RiskReport report, String key) {
        Project p = report.getGraph().getProject(key);
        return p == null ? key : p.getName();
    }

    public int size() { return keys.size(); }
    public String key(int i) { return keys.get(i); }
    public String name(int i) { return names.get(i); }
    public RiskLevel level(int i) { return levels.get(i); }
    public int score(int i) { return scores.get(i); }
    public Mark mark(int row, int col) { return marks[row][col]; }
    public List<Block> blocks() { return blocks; }

    public boolean isSuggestedCut(int row, int col) {
        return suggestedCuts.contains(new Edge(keys.get(row), keys.get(col)));
    }

    /** Number of marks above the diagonal: 0 means the architecture is a clean layering. */
    public int marksAboveDiagonal() {
        int count = 0;
        for (int i = 0; i < size(); i++) for (int j = i + 1; j < size(); j++) if (marks[i][j] != Mark.NONE) count++;
        return count;
    }

    /** Text for a clicked cell. */
    public String describe(int row, int col) {
        if (row == col) {
            return names.get(row) + " (" + keys.get(row) + "): score " + scores.get(row) + ", " + levels.get(row);
        }
        Mark m = marks[row][col];
        if (m == Mark.NONE) return names.get(row) + " does not use " + names.get(col) + ".";
        StringBuilder sb = new StringBuilder(names.get(row) + " uses " + names.get(col));
        String scope = scopes.get(row + ">" + col);
        if (scope != null) sb.append(" (").append(scope).append(" scope)");
        sb.append(". ");
        if (m == Mark.LOOP) {
            sb.append("This dependency is part of a loop.");
            if (isSuggestedCut(row, col)) sb.append(" It is a SUGGESTED CUT: removing it breaks the loop.");
        }
        sb.append(" ").append(names.get(col)).append(" scores ").append(scores.get(col)).append(" (").append(levels.get(col)).append(").");
        return sb.toString();
    }
}

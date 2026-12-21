package com.cpdra.analysis;

import com.cpdra.model.Dependency;
import com.cpdra.model.Project;
import com.cpdra.parser.PomModel;
import com.cpdra.resolve.DependencyResolution;
import com.cpdra.resolve.ResolvedDependency;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.TimeUnit;

/**
 * Extra, informational checks (--insights). They are reported but do NOT change any score: they are
 * heuristics, and a course project should keep the scoring model easy to explain.
 *
 * <ul>
 *   <li><b>Copyleft licenses</b>: production dependencies (direct or transitive) whose pom declares a GPL/AGPL
 *       license. Works offline with any repository that has the poms.</li>
 *   <li><b>Hidden change coupling</b>: if the folder is a git repository, projects whose files are changed in
 *       the same commits again and again, although neither declares a dependency on the other. That usually
 *       means a hidden contract (shared database, copied code, a REST API) the poms do not show.</li>
 * </ul>
 */
public final class Insights {

    /** Commits that touch more projects than this are bulk changes (version bumps, reformatting): ignored. */
    static final int MAX_PROJECTS_PER_COMMIT = 8;
    static final int MIN_CO_CHANGES = 3;
    static final double MIN_COUPLING = 0.5;

    private Insights() {
    }

    public static Map<String, Object> compute(RiskReport report, int maxCommits) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("copyleftLicenses", copyleftLicenses(report));
        out.put("changeCoupling", changeCoupling(report, maxCommits));
        return out;
    }

    // ------------------------------------------------------------------ licenses

    public static List<Map<String, Object>> copyleftLicenses(RiskReport report) {
        Workspace ws = report.getWorkspace();
        List<Map<String, Object>> out = new ArrayList<>();
        Map<String, List<String>> cache = new HashMap<>();
        for (Project p : ws.getProjects()) {
            DependencyResolution r = ws.getResolutions().get(p.getKey());
            if (r == null) continue;
            for (ResolvedDependency d : r.getDependencies()) {
                if (d.isNonProduction() || d.version() == null || report.getGraph().isInternal(d.key())) continue;
                String coord = d.key() + ":" + d.version().getText();
                List<String> licenses = cache.computeIfAbsent(coord, c -> licensesOf(ws, d));
                for (String license : licenses) {
                    if (!isCopyleft(license)) continue;
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("project", p.getKey());
                    m.put("library", coord);
                    m.put("license", license);
                    m.put("path", d.path());
                    out.add(m);
                }
            }
        }
        return out;
    }

    private static List<String> licensesOf(Workspace ws, ResolvedDependency d) {
        int c = d.key().indexOf(':');
        try {
            PomModel m = ws.getRepository().find(d.key().substring(0, c), d.key().substring(c + 1), d.version().getText());
            return m == null ? List.of() : m.getLicenses();
        } catch (RuntimeException e) {
            return List.of();
        }
    }

    /** GPL and AGPL count; LGPL and "classpath/FOSS exception" variants do not (they allow linking). */
    static boolean isCopyleft(String license) {
        String l = license.toLowerCase(Locale.ROOT);
        if (l.contains("lesser") || l.contains("lgpl") || l.contains("library general") || l.contains("exception")) return false;
        return l.contains("gpl") || l.contains("general public license") || l.contains("affero");
    }

    // ------------------------------------------------------------------ git change coupling

    public static List<Map<String, Object>> changeCoupling(RiskReport report, int maxCommits) {
        Workspace ws = report.getWorkspace();
        Path root = ws.getRoot();
        List<Map<String, Object>> out = new ArrayList<>();
        if (root == null) return out;
        List<String> log = git(root, "log", "-n", String.valueOf(maxCommits), "--name-only", "--relative",
                "--pretty=format:@@commit", "--", ".");
        if (log == null) return out;

        // project folder (relative to root, with '/') -> project key; longest prefix wins
        Map<String, String> dirs = new TreeMap<>((a, b) -> b.length() != a.length() ? b.length() - a.length() : a.compareTo(b));
        Path absRoot = root.toAbsolutePath().normalize();
        for (Project p : ws.getProjects()) {
            if (p.getSourceFile() == null) continue;
            Path dir = p.getSourceFile().toAbsolutePath().normalize().getParent();
            String rel = absRoot.relativize(dir).toString().replace('\\', '/');
            dirs.put(rel.isEmpty() ? "" : rel + "/", p.getKey());
        }

        Map<String, Integer> changes = new HashMap<>();
        Map<String, Integer> together = new HashMap<>();
        Set<String> commit = new LinkedHashSet<>();
        log.add("@@commit");
        for (String line : log) {
            if (line.equals("@@commit")) {
                if (commit.size() >= 2 && commit.size() <= MAX_PROJECTS_PER_COMMIT) {
                    List<String> list = new ArrayList<>(commit);
                    java.util.Collections.sort(list);
                    for (int i = 0; i < list.size(); i++) {
                        for (int j = i + 1; j < list.size(); j++) together.merge(list.get(i) + "|" + list.get(j), 1, Integer::sum);
                    }
                }
                if (commit.size() <= MAX_PROJECTS_PER_COMMIT) for (String k : commit) changes.merge(k, 1, Integer::sum);
                commit.clear();
            } else if (!line.isBlank()) {
                String key = projectOf(line.trim(), dirs);
                if (key != null) commit.add(key);
            }
        }
        for (Map.Entry<String, Integer> e : together.entrySet()) {
            String[] pair = e.getKey().split("\\|");
            int co = e.getValue();
            double coupling = co / (double) Math.min(changes.get(pair[0]), changes.get(pair[1]));
            if (co < MIN_CO_CHANGES || coupling < MIN_COUPLING || declared(report, pair[0], pair[1])) continue;
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("projects", List.of(pair[0], pair[1]));
            m.put("changedTogether", co);
            m.put("coupling", Math.round(coupling * 100) / 100.0);
            out.add(m);
        }
        out.sort((a, b) -> Double.compare((Double) b.get("coupling"), (Double) a.get("coupling")));
        return out;
    }

    private static String projectOf(String file, Map<String, String> dirs) {
        for (Map.Entry<String, String> d : dirs.entrySet()) {
            if (file.startsWith(d.getKey())) return d.getValue();
        }
        return null;
    }

    private static boolean declared(RiskReport report, String a, String b) {
        return uses(report, a, b) || uses(report, b, a);
    }

    private static boolean uses(RiskReport report, String from, String to) {
        Project p = report.getGraph().getProject(from);
        if (p == null) return false;
        for (Dependency d : p.getDependencies()) if (d.getKey().equals(to)) return true;
        return report.getGraph().getAllUsers(to).contains(from);
    }

    /** Runs git; null if git is missing, fails, or the folder is not a repository. */
    static List<String> git(Path dir, String... args) {
        List<String> cmd = new ArrayList<>(List.of("git", "-C", dir.toAbsolutePath().toString()));
        cmd.addAll(List.of(args));
        try {
            Process p = new ProcessBuilder(cmd).redirectErrorStream(false).start();
            p.getOutputStream().close();
            List<String> lines = new ArrayList<>();
            try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
                for (String line; (line = r.readLine()) != null; ) lines.add(line);
            }
            if (!p.waitFor(60, TimeUnit.SECONDS)) {
                p.destroyForcibly();
                return null;
            }
            return p.exitValue() == 0 ? lines : null;
        } catch (IOException e) {
            return null;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        }
    }
}

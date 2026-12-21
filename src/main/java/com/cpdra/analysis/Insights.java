package com.cpdra.analysis;

import com.cpdra.model.Dependency;
import com.cpdra.model.Project;
import com.cpdra.parser.PomModel;
import com.cpdra.resolve.DependencyResolution;
import com.cpdra.resolve.PomRepository;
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
import java.util.function.Predicate;

/**
 * Extra, informational checks (--insights). They are reported but do NOT change any score: they are
 * heuristics, and a course project should keep the scoring model easy to explain.
 *
 * <ul>
 *   <li><b>Copyleft licenses</b>: production dependencies (direct or transitive) whose pom declares a GPL/AGPL
 *       license. Works offline with any repository that has the poms.</li>
 *   <li><b>Staleness</b>: direct dependencies behind the newest stable release, read from maven-metadata.xml
 *       (local repositories, or Maven Central with --online). Reported as how many major versions and how many
 *       releases behind.</li>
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
        out.put("staleness", staleness(report));
        return out;
    }

    // ------------------------------------------------------------------ licenses

    public static List<Map<String, Object>> copyleftLicenses(RiskReport report) {
        Workspace ws = report.getWorkspace();
        return licenses(ws.getProjects(), ws.getResolutions(), ws.getRepository(), report.getGraph()::isInternal,
                Insights::isCopyleft);
    }

    /**
     * Production dependencies (direct or transitive) whose pom declares a license matching {@code match}.
     * Also used by the policy file's "bannedLicenses" rule.
     */
    public static List<Map<String, Object>> licenses(java.util.Collection<Project> projects,
                                                     Map<String, DependencyResolution> resolutions,
                                                     PomRepository repository, Predicate<String> isInternal,
                                                     Predicate<String> match) {
        List<Map<String, Object>> out = new ArrayList<>();
        Map<String, List<String>> cache = new HashMap<>();
        for (Project p : projects) {
            DependencyResolution r = resolutions.get(p.getKey());
            if (r == null) continue;
            for (ResolvedDependency d : r.getDependencies()) {
                if (d.isNonProduction() || d.version() == null || isInternal.test(d.key())) continue;
                String coord = d.key() + ":" + d.version().getText();
                List<String> licenses = cache.computeIfAbsent(coord, c -> licensesOf(repository, d));
                for (String license : licenses) {
                    if (!match.test(license)) continue;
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

    private static List<String> licensesOf(PomRepository repository, ResolvedDependency d) {
        int c = d.key().indexOf(':');
        try {
            PomModel m = repository.find(d.key().substring(0, c), d.key().substring(c + 1), d.version().getText());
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

    // ------------------------------------------------------------------ staleness

    /**
     * Direct external dependencies that are behind the newest stable release. A library is listed once per
     * project. Without metadata (offline, nothing in the local repositories) the list is simply empty.
     */
    public static List<Map<String, Object>> staleness(RiskReport report) {
        Workspace ws = report.getWorkspace();
        return staleness(ws.getProjects(), ws.getRepository(), report.getGraph()::isInternal);
    }

    /** Same, from parts (used by the policy file's "maxMajorsBehind" rule while rules run). */
    public static List<Map<String, Object>> staleness(java.util.Collection<Project> projects, PomRepository repository,
                                                      Predicate<String> isInternal) {
        List<Map<String, Object>> out = new ArrayList<>();
        Map<String, List<com.cpdra.model.Version>> known = new HashMap<>();
        for (Project p : projects) {
            if (!"maven".equals(p.getEcosystem())) continue;   // maven-metadata.xml only describes Maven libraries
            for (Dependency d : p.getDependencies()) {
                if (d.getVersion() == null || isInternal.test(d.getKey())) continue;
                List<com.cpdra.model.Version> versions = known.computeIfAbsent(d.getKey(), k -> stableVersions(repository, k));
                com.cpdra.model.Version latest = newestLike(d.getVersion(), versions);
                if (latest == null || !latest.isNewerThan(d.getVersion())) continue;
                int newer = 0;
                for (com.cpdra.model.Version v : versions) {
                    if (v.isNewerThan(d.getVersion()) && comparable(d.getVersion(), v)) newer++;
                }
                int majors = major(latest) - major(d.getVersion());
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("project", p.getKey());
                m.put("library", d.getKey());
                m.put("current", d.getVersion().getText());
                m.put("latest", latest.getText());
                m.put("majorsBehind", Math.max(0, majors));
                m.put("newerReleases", newer);
                m.put("kind", majors > 0 ? "major" : minor(latest) > minor(d.getVersion()) ? "minor" : "patch");
                out.add(m);
            }
        }
        out.sort((a, b) -> {
            int c = Integer.compare((Integer) b.get("majorsBehind"), (Integer) a.get("majorsBehind"));
            return c != 0 ? c : Integer.compare((Integer) b.get("newerReleases"), (Integer) a.get("newerReleases"));
        });
        return out;
    }

    private static List<com.cpdra.model.Version> stableVersions(PomRepository repository, String key) {
        int c = key.indexOf(':');
        List<com.cpdra.model.Version> out = new ArrayList<>();
        List<String> texts;
        try {
            texts = repository.availableVersions(key.substring(0, c), key.substring(c + 1));
        } catch (RuntimeException e) {
            return out;
        }
        for (String t : texts) {
            com.cpdra.model.Version v = com.cpdra.model.Version.parseOrNull(t);
            if (v != null && !v.isSnapshot() && !v.isPreRelease()) out.add(v);
        }
        return out;
    }

    /**
     * The newest version of the same "kind" as the current one:
     * same flavour suffix (guava -jre stays -jre) and no date-style versions such as commons-collections
     * "20040616", which Maven ordering would otherwise put above 3.2.2.
     */
    static com.cpdra.model.Version newestLike(com.cpdra.model.Version current, List<com.cpdra.model.Version> versions) {
        com.cpdra.model.Version best = null;
        for (com.cpdra.model.Version v : versions) {
            if (comparable(current, v) && (best == null || v.isNewerThan(best))) best = v;
        }
        return best;
    }

    /** Same flavour, and not a date-style version unless the current one is one too. */
    private static boolean comparable(com.cpdra.model.Version current, com.cpdra.model.Version v) {
        return sameFlavour(current, v) && (major(current) >= 1000 || major(v) < 1000);
    }

    private static boolean sameFlavour(com.cpdra.model.Version a, com.cpdra.model.Version b) {
        return flavour(a.getText()).equals(flavour(b.getText()));
    }

    private static String flavour(String text) {
        String t = text.toLowerCase(Locale.ROOT);
        for (String f : new String[]{"-jre", "-android", ".final", ".release", ".ga"}) {
            if (t.endsWith(f)) return f.startsWith("-") ? f : "";   // .Final/.RELEASE/.GA are just "release"
        }
        return "";
    }

    private static int major(com.cpdra.model.Version v) {
        return number(v.getText(), 0);
    }

    private static int minor(com.cpdra.model.Version v) {
        return number(v.getText(), 1);
    }

    /** The n-th leading number of a version text ("2.17.1" -> 2, 17, 1); 0 if missing; capped for huge numbers. */
    private static int number(String text, int index) {
        String[] parts = text.split("[.\\-]");
        if (index >= parts.length) return 0;
        String digits = parts[index].replaceAll("^(\\d{1,9}).*$", "$1");
        try {
            return digits.matches("\\d+") ? Integer.parseInt(digits) : 0;
        } catch (NumberFormatException e) {
            return 0;
        }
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

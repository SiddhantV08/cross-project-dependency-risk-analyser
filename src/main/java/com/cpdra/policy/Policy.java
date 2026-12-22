package com.cpdra.policy;

import com.cpdra.model.Version;
import com.cpdra.risk.Severity;
import com.cpdra.util.Json;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * A team's own rules, written in a policy file ({@value #DEFAULT_NAME} in the scanned folder, or --policy):
 *
 * <pre>
 * {
 *   "rules": {
 *     "bannedLibraries": [
 *       {"library": "commons-collections:commons-collections", "below": "3.2.2", "severity": "HIGH",
 *        "reason": "deserialization bugs"},
 *       {"library": "log4j:log4j", "reason": "log4j 1.x is end of life"}
 *     ],
 *     "bannedLicenses": {"match": ["GPL", "AGPL"], "severity": "HIGH"},
 *     "maxMajorsBehind": {"value": 2, "severity": "MEDIUM"}
 *   },
 *   "gates": {
 *     "maxOverallScore": 60,
 *     "maxProjectScore": [{"projects": "*-service", "max": 40}],
 *     "maxFindings": {"CRITICAL": 0, "HIGH": 5}
 *   }
 * }
 * </pre>
 *
 * <b>Rules</b> produce ordinary findings (they are scored like any other). <b>Gates</b> are checked after
 * scoring: they pass or fail and decide the CLI exit code, the way a CI quality gate does.
 *
 * OOM concepts: immutable value object, static factory method ({@link #parse}), records for the parts.
 * Bad entries never stop the analysis: they are skipped with a warning.
 */
public final class Policy {

    public static final String DEFAULT_NAME = ".cpdra-policy.json";

    /** A banned library: any version, or only versions below {@code below}. Glob patterns allowed (*, ?). */
    public record BannedLibrary(String pattern, Version below, Severity severity, String reason) {
        public boolean matches(String key, Version version) {
            if (!Policy.matches(pattern, key)) return false;
            return below == null || (version != null && version.isOlderThan(below));
        }
    }

    /** Licenses that may not be shipped; each entry matches as case-insensitive text ("GPL" matches "GNU GPL v3"). */
    public record LicenseRule(List<String> match, boolean allowLesser, Severity severity) {
        public boolean matches(String license) {
            String l = license.toLowerCase(Locale.ROOT);
            if (allowLesser && (l.contains("lgpl") || l.contains("lesser") || l.contains("library general")
                    || l.contains("exception"))) {
                return false;
            }
            for (String m : match) {
                String t = m.toLowerCase(Locale.ROOT);
                if (l.contains(t) || (t.equals("gpl") && l.contains("general public license"))
                        || (t.equals("agpl") && l.contains("affero"))) {
                    return true;
                }
            }
            return false;
        }
    }

    public record StalenessRule(int maxMajorsBehind, Severity severity) {
    }

    public record ProjectGate(String pattern, int max) {
    }

    public static final Policy NONE = new Policy(null, List.of(), null, null, null, List.of(), Map.of());

    private final Path source;
    private final List<BannedLibrary> bannedLibraries;
    private final LicenseRule bannedLicenses;
    private final StalenessRule staleness;
    private final Integer maxOverallScore;
    private final List<ProjectGate> projectGates;
    private final Map<Severity, Integer> maxFindings;

    private Policy(Path source, List<BannedLibrary> bannedLibraries, LicenseRule bannedLicenses, StalenessRule staleness,
                   Integer maxOverallScore, List<ProjectGate> projectGates, Map<Severity, Integer> maxFindings) {
        this.source = source;
        this.bannedLibraries = List.copyOf(bannedLibraries);
        this.bannedLicenses = bannedLicenses;
        this.staleness = staleness;
        this.maxOverallScore = maxOverallScore;
        this.projectGates = List.copyOf(projectGates);
        this.maxFindings = Collections.unmodifiableMap(maxFindings.isEmpty() ? Map.of() : new EnumMap<>(maxFindings));
    }

    /** Reads a policy file; a missing file is {@link #NONE}. Problems are added to {@code warnings}. */
    public static Policy load(Path file, List<String> warnings) {
        if (file == null || !Files.isRegularFile(file)) return NONE;
        try {
            return parse(Files.readString(file, StandardCharsets.UTF_8), file, warnings);
        } catch (IOException e) {
            warnings.add("Policy file " + file + " could not be read (" + e.getMessage() + "); no policy applied");
            return NONE;
        }
    }

    public static Policy parse(String json, Path source, List<String> warnings) {
        String name = source == null ? "policy" : source.getFileName().toString();
        Map<String, Object> root;
        try {
            root = Json.parseObject(json);
        } catch (RuntimeException e) {
            warnings.add("Policy file " + name + " is not valid JSON (" + e.getMessage() + "); no policy applied");
            return NONE;
        }
        Map<String, Object> rules = asMap(root.get("rules"));
        Map<String, Object> gates = asMap(root.get("gates"));
        for (String k : root.keySet()) {
            if (!k.equals("rules") && !k.equals("gates") && !k.startsWith("_")) {
                warnings.add("Policy " + name + ": unknown section \"" + k + "\" ignored (expected rules, gates)");
            }
        }

        List<BannedLibrary> banned = new ArrayList<>();
        for (Object o : asList(rules.get("bannedLibraries"))) {
            Map<String, Object> m = asMap(o);
            String lib = Json.str(m, "library");
            if (lib == null || !lib.contains(":")) {
                warnings.add("Policy " + name + ": bannedLibraries entry without \"library\": \"group:artifact\" ignored");
                continue;
            }
            String belowText = Json.str(m, "below");
            // a version starts with a digit ("3.2.2"); anything else is a typo, not a bound
            Version below = belowText == null || !belowText.trim().matches("\\d[\\w.+-]*") ? null
                    : Version.parseOrNull(belowText.trim());
            if (belowText != null && below == null) {
                warnings.add("Policy " + name + ": \"below\": \"" + belowText + "\" is not a version; entry ignored");
                continue;
            }
            banned.add(new BannedLibrary(lib.trim(), below, severity(m, Severity.HIGH, name, warnings),
                    Json.str(m, "reason")));
        }

        LicenseRule licenses = null;
        Map<String, Object> lic = asMap(rules.get("bannedLicenses"));
        if (!lic.isEmpty()) {
            List<String> match = new ArrayList<>();
            for (Object o : asList(lic.get("match"))) if (o != null && !o.toString().isBlank()) match.add(o.toString());
            if (match.isEmpty()) {
                warnings.add("Policy " + name + ": bannedLicenses needs a \"match\" list; ignored");
            } else {
                Object lesser = lic.get("allowLesser");
                licenses = new LicenseRule(match, !(lesser instanceof Boolean b) || b, severity(lic, Severity.HIGH, name, warnings));
            }
        }

        StalenessRule staleness = null;
        Map<String, Object> st = asMap(rules.get("maxMajorsBehind"));
        if (!st.isEmpty()) {
            int v = (int) Json.num(st, "value", -1);
            if (v < 0) warnings.add("Policy " + name + ": maxMajorsBehind needs \"value\" >= 0; ignored");
            else staleness = new StalenessRule(v, severity(st, Severity.MEDIUM, name, warnings));
        }

        Integer maxOverall = null;
        if (gates.get("maxOverallScore") instanceof Number n) maxOverall = n.intValue();
        List<ProjectGate> projectGates = new ArrayList<>();
        for (Object o : asList(gates.get("maxProjectScore"))) {
            Map<String, Object> m = asMap(o);
            String pattern = Json.str(m, "projects");
            if (pattern == null || !(m.get("max") instanceof Number n)) {
                warnings.add("Policy " + name + ": maxProjectScore entries need \"projects\" and \"max\"; one ignored");
                continue;
            }
            projectGates.add(new ProjectGate(pattern, n.intValue()));
        }
        Map<Severity, Integer> maxFindings = new EnumMap<>(Severity.class);
        for (Map.Entry<String, Object> e : asMap(gates.get("maxFindings")).entrySet()) {
            Severity s = Severity.parse(e.getKey());
            if (s == null || !(e.getValue() instanceof Number n)) {
                warnings.add("Policy " + name + ": maxFindings \"" + e.getKey() + "\" ignored (use LOW..CRITICAL: number)");
                continue;
            }
            maxFindings.put(s, n.intValue());
        }
        return new Policy(source, banned, licenses, staleness, maxOverall, projectGates, maxFindings);
    }

    private static Severity severity(Map<String, Object> m, Severity fallback, String name, List<String> warnings) {
        String text = Json.str(m, "severity");
        if (text == null) return fallback;
        Severity s = Severity.parse(text);
        if (s == null) {
            warnings.add("Policy " + name + ": severity \"" + text + "\" unknown, using " + fallback);
            return fallback;
        }
        return s;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> asMap(Object o) {
        return o instanceof Map<?, ?> m ? (Map<String, Object>) m : Map.of();
    }

    private static List<Object> asList(Object o) {
        return o instanceof List<?> l ? new ArrayList<>(l) : List.of();
    }

    /** Glob match: * = any text, ? = one character; everything else literal. */
    public static boolean matches(String glob, String text) {
        if (glob == null || text == null) return false;
        StringBuilder re = new StringBuilder();
        for (char c : glob.toCharArray()) {
            if (c == '*') re.append(".*");
            else if (c == '?') re.append('.');
            else re.append(Pattern.quote(String.valueOf(c)));
        }
        return Pattern.matches(re.toString(), text);
    }

    public boolean hasRules() {
        return !bannedLibraries.isEmpty() || bannedLicenses != null || staleness != null;
    }

    public boolean hasGates() {
        return maxOverallScore != null || !projectGates.isEmpty() || !maxFindings.isEmpty();
    }

    public boolean isEmpty() {
        return !hasRules() && !hasGates();
    }

    public Path getSource() { return source; }
    public List<BannedLibrary> getBannedLibraries() { return bannedLibraries; }
    public LicenseRule getBannedLicenses() { return bannedLicenses; }
    public StalenessRule getStaleness() { return staleness; }
    public Integer getMaxOverallScore() { return maxOverallScore; }
    public List<ProjectGate> getProjectGates() { return projectGates; }
    public Map<Severity, Integer> getMaxFindings() { return maxFindings; }
}

package com.cpdra.config;

import com.cpdra.risk.RiskFinding;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;

/**
 * The ".cpdra-ignore" file: findings the team has looked at and accepted, each with a REQUIRED reason
 * and an optional expiry date. One rule per line, fields separated by '|':
 * <pre>
 * # accepted: internal tool, never exposed
 * fp:3fa1c09d2b7e44aa                                | only used in an offline batch job | 2027-06-30
 * rule:snapshot-dependency project:com.bank:loans    | waiting for the credit-score 1.0 release
 * </pre>
 * A line without a reason, or with an expiry date in the past, is ignored with a warning,
 * so nothing gets silenced forever by accident.
 */
public final class SuppressionFile {

    public static final String DEFAULT_NAME = ".cpdra-ignore";

    /** One parsed line. */
    public record Entry(String fingerprint, String ruleId, String projectKey, String reason, LocalDate expires, int line) {

        boolean matches(RiskFinding f) {
            if (fingerprint != null) return fingerprint.equalsIgnoreCase(f.getFingerprint());
            if (!ruleId.equals(f.getRuleId())) return false;
            return projectKey == null || f.concerns(projectKey)
                    || (f.getProjectKey() == null && projectKey.equals(f.getLibraryKey()));
        }
    }

    /** A finding that was silenced, and why. */
    public record Suppressed(RiskFinding finding, String reason, LocalDate expires) {
    }

    /** Findings split into active and suppressed, plus problems with the file itself. */
    public record Result(List<RiskFinding> active, List<Suppressed> suppressed, List<String> warnings) {
    }

    private final List<Entry> entries;
    private final List<String> warnings;

    private SuppressionFile(List<Entry> entries, List<String> warnings) {
        this.entries = List.copyOf(entries);
        this.warnings = List.copyOf(warnings);
    }

    public static SuppressionFile empty() {
        return new SuppressionFile(List.of(), List.of());
    }

    /** Reads the file; a missing file is simply empty. */
    public static SuppressionFile load(Path file, LocalDate today) throws IOException {
        if (file == null || !Files.isRegularFile(file)) return empty();
        return parse(Files.readString(file, StandardCharsets.UTF_8), file.toString(), today);
    }

    public static SuppressionFile parse(String text, String name, LocalDate today) {
        List<Entry> entries = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        String[] lines = text.split("\r?\n");
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i].trim();
            if (line.isEmpty() || line.startsWith("#")) continue;
            String[] parts = line.split("\\|");
            String where = name + " line " + (i + 1);
            if (parts.length < 2 || parts[1].trim().isEmpty()) {
                warnings.add(where + ": ignored, a reason is required (selector | reason | optional expiry)");
                continue;
            }
            String selector = parts[0].trim();
            String reason = parts[1].trim();
            LocalDate expires = null;
            if (parts.length > 2 && !parts[2].trim().isEmpty()) {
                try {
                    expires = LocalDate.parse(parts[2].trim());
                } catch (DateTimeParseException e) {
                    warnings.add(where + ": ignored, expiry must look like 2027-06-30");
                    continue;
                }
                if (expires.isBefore(today)) {
                    warnings.add(where + ": suppression EXPIRED on " + expires + ", the finding is active again");
                    continue;
                }
            }
            String fp = null;
            String rule = null;
            String project = null;
            for (String token : selector.split("\\s+")) {
                if (token.startsWith("fp:")) fp = token.substring(3);
                else if (token.startsWith("rule:")) rule = token.substring(5);
                else if (token.startsWith("project:")) project = token.substring(8);
            }
            if (fp == null && rule == null) {
                warnings.add(where + ": ignored, start with fp:<fingerprint> or rule:<rule-id> [project:<groupId:artifactId>]");
                continue;
            }
            entries.add(new Entry(fp, rule, project, reason, expires, i + 1));
        }
        return new SuppressionFile(entries, warnings);
    }

    public Result apply(List<RiskFinding> findings) {
        List<RiskFinding> active = new ArrayList<>();
        List<Suppressed> suppressed = new ArrayList<>();
        for (RiskFinding f : findings) {
            Entry match = null;
            for (Entry e : entries) {
                if (e.matches(f)) {
                    match = e;
                    break;
                }
            }
            if (match == null) active.add(f);
            else suppressed.add(new Suppressed(f, match.reason(), match.expires()));
        }
        return new Result(active, suppressed, warnings);
    }

    public List<Entry> getEntries() {
        return entries;
    }

    public List<String> getWarnings() {
        return warnings;
    }
}

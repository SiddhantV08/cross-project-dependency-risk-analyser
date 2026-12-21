package com.cpdra.export;

import com.cpdra.analysis.RiskReport;
import com.cpdra.model.Project;
import com.cpdra.risk.RiskFinding;
import com.cpdra.risk.Severity;
import com.cpdra.util.Json;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * SARIF 2.1.0 (Static Analysis Results Interchange Format), the format GitHub code scanning,
 * Azure DevOps and many IDEs read. Each finding points at the pom.xml line that causes it, and carries
 * our stable fingerprint so the CI tool can track it between runs.
 */
public class SarifExporter implements ReportExporter {

    @Override
    public String getExtension() {
        return "sarif";
    }

    @Override
    public String getDescription() {
        return "SARIF 2.1.0 for CI / code scanning (*.sarif)";
    }

    @Override
    public void export(RiskReport report, Path file) throws IOException {
        Files.writeString(file, Json.write(toMap(report)) + "\n", StandardCharsets.UTF_8);
    }

    public Map<String, Object> toMap(RiskReport report) {
        Map<String, Map<String, Object>> rules = new LinkedHashMap<>();
        List<Object> results = new ArrayList<>();
        Map<Path, List<String>> fileCache = new LinkedHashMap<>();
        for (RiskFinding f : report.getFindings()) {
            rules.computeIfAbsent(f.getRuleId(), id -> rule(f));
            Map<String, Object> r = new LinkedHashMap<>();
            r.put("ruleId", f.getRuleId());
            r.put("level", level(f.getSeverity()));
            r.put("message", Map.of("text", f.getProblem() + (f.getFix().isEmpty() ? "" : " Fix: " + f.getFix())));
            Project p = f.getProjectKey() == null ? null : report.getGraph().getProject(f.getProjectKey());
            if (p != null && p.getSourceFile() != null) {
                Map<String, Object> region = Map.of("startLine", lineOf(p.getSourceFile(), f.getLibraryKey(), fileCache));
                Map<String, Object> artifact = Map.of("uri", relative(report, p.getSourceFile()));
                r.put("locations", List.of(Map.of("physicalLocation", Map.of("artifactLocation", artifact, "region", region))));
            }
            r.put("partialFingerprints", Map.of("cpdraFingerprint/v1", f.getFingerprint()));
            Map<String, Object> props = new LinkedHashMap<>();
            props.put("severity", f.getSeverity().name());
            if (f.getProjectKey() != null) props.put("project", f.getProjectKey());
            if (f.getLibraryKey() != null) props.put("library", f.getLibraryKey());
            if (f.getCveId() != null) props.put("cve", f.getCveId());
            props.put("security-severity", securitySeverity(f.getSeverity()));
            r.put("properties", props);
            results.add(r);
        }
        Map<String, Object> driver = new LinkedHashMap<>();
        driver.put("name", "cpdra");
        driver.put("fullName", "Cross-Project Dependency Risk Analyser");
        driver.put("version", ReportJson.TOOL_VERSION);
        driver.put("rules", new ArrayList<>(rules.values()));
        Map<String, Object> run = new LinkedHashMap<>();
        run.put("tool", Map.of("driver", driver));
        run.put("results", results);
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("$schema", "https://json.schemastore.org/sarif-2.1.0.json");
        root.put("version", "2.1.0");
        root.put("runs", List.of(run));
        return root;
    }

    private static Map<String, Object> rule(RiskFinding f) {
        Map<String, Object> rule = new LinkedHashMap<>();
        rule.put("id", f.getRuleId());
        rule.put("name", f.getRuleName().replace(" ", ""));
        rule.put("shortDescription", Map.of("text", f.getRuleName()));
        rule.put("defaultConfiguration", Map.of("level", level(f.getSeverity())));
        return rule;
    }

    static String level(Severity s) {
        switch (s) {
            case CRITICAL:
            case HIGH: return "error";
            case MEDIUM: return "warning";
            default: return "note";
        }
    }

    /** GitHub uses this number to sort security alerts. */
    private static String securitySeverity(Severity s) {
        switch (s) {
            case CRITICAL: return "9.5";
            case HIGH: return "7.5";
            case MEDIUM: return "5.0";
            default: return "2.0";
        }
    }

    private static String relative(RiskReport report, Path file) {
        Path root = report.getWorkspace().getRoot();
        try {
            if (root != null) return root.toAbsolutePath().normalize().relativize(file.toAbsolutePath().normalize())
                    .toString().replace('\\', '/');
        } catch (IllegalArgumentException ignored) {
            // different drive: fall through to the plain path
        }
        return file.toString().replace('\\', '/');
    }

    /** Line of "&lt;artifactId&gt;lib&lt;/artifactId&gt;" in the pom, or 1. */
    private static int lineOf(Path pom, String libraryKey, Map<Path, List<String>> cache) {
        if (libraryKey == null) return 1;
        String artifact = libraryKey.substring(libraryKey.indexOf(':') + 1);
        List<String> lines = cache.computeIfAbsent(pom, p -> {
            try {
                return Files.readAllLines(p, StandardCharsets.UTF_8);
            } catch (IOException | RuntimeException e) {
                return List.of();
            }
        });
        for (int i = 0; i < lines.size(); i++) {
            if (lines.get(i).contains("<artifactId>" + artifact + "</artifactId>")) return i + 1;
        }
        return 1;
    }
}

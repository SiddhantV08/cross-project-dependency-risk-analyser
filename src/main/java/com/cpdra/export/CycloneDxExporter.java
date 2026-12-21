package com.cpdra.export;

import com.cpdra.analysis.RiskReport;
import com.cpdra.model.Project;
import com.cpdra.resolve.DependencyResolution;
import com.cpdra.resolve.ResolvedDependency;
import com.cpdra.risk.RiskFinding;
import com.cpdra.util.Json;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * CycloneDX 1.5 SBOM (Software Bill of Materials) in JSON: every project and every library
 * (direct and transitive) with its package URL, the dependency tree, and the known vulnerabilities.
 */
public class CycloneDxExporter implements ReportExporter {

    @Override
    public String getExtension() {
        return "cdx.json";
    }

    @Override
    public String getDescription() {
        return "CycloneDX 1.5 SBOM (*.cdx.json)";
    }

    @Override
    public void export(RiskReport report, Path file) throws IOException {
        Files.writeString(file, Json.write(toMap(report)) + "\n", StandardCharsets.UTF_8);
    }

    public Map<String, Object> toMap(RiskReport report) {
        Map<String, Map<String, Object>> components = new LinkedHashMap<>();
        Map<String, Set<String>> dependsOn = new LinkedHashMap<>();
        for (Project p : report.getGraph().getProjects()) {
            String ref = purl(p.getKey(), p.getVersion() == null ? null : p.getVersion().getText());
            components.put(ref, component("application", p.getKey(), p.getVersion() == null ? null : p.getVersion().getText(), ref, null));
            Set<String> deps = dependsOn.computeIfAbsent(ref, k -> new LinkedHashSet<>());
            for (com.cpdra.model.Dependency d : p.getDependencies()) {
                if (report.getGraph().isInternal(d.getKey())) {
                    Project target = report.getGraph().getProject(d.getKey());
                    deps.add(purl(target.getKey(), target.getVersion() == null ? null : target.getVersion().getText()));
                }
            }
            DependencyResolution r = report.getWorkspace().getResolutions().get(p.getKey());
            if (r == null) r = DependencyResolution.directOnly(p, report.getGraph()::isInternal);
            for (ResolvedDependency d : r.getDependencies()) {
                String v = d.version() == null ? null : d.version().getText();
                String libRef = purl(d.key(), v);
                components.putIfAbsent(libRef, component("library", d.key(), v, libRef,
                        d.isNonProduction() ? "optional" : "required"));
                // the parent in the path is the component that pulls this one in
                String parentCoord = d.path().size() >= 2 ? d.path().get(d.path().size() - 2) : null;
                String parentRef = d.isDirect() || parentCoord == null ? ref : purlFromCoordinate(parentCoord);
                dependsOn.computeIfAbsent(parentRef, k -> new LinkedHashSet<>()).add(libRef);
            }
        }

        List<Object> vulnerabilities = new ArrayList<>();
        Map<String, Map<String, Object>> byCve = new LinkedHashMap<>();
        for (RiskFinding f : report.getFindings()) {
            if (f.getCveId() == null) continue;
            Map<String, Object> v = byCve.computeIfAbsent(f.getCveId(), id -> {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("id", id);
                m.put("source", Map.of("name", id.startsWith("CVE-") ? "NVD" : "OSV",
                        "url", id.startsWith("CVE-") ? "https://nvd.nist.gov/vuln/detail/" + id : "https://osv.dev/vulnerability/" + id));
                m.put("ratings", List.of(Map.of("severity", f.getSeverity().name().toLowerCase())));
                m.put("description", f.getProblem());
                m.put("affects", new ArrayList<Object>());
                return m;
            });
            @SuppressWarnings("unchecked")
            List<Object> affects = (List<Object>) v.get("affects");
            Map<String, Object> ref = Map.of("ref", purl(f.getLibraryKey(), f.getVersion()));
            if (!affects.contains(ref)) affects.add(ref);
        }
        vulnerabilities.addAll(byCve.values());

        List<Object> deps = new ArrayList<>();
        for (Map.Entry<String, Set<String>> e : dependsOn.entrySet()) {
            deps.add(Map.of("ref", e.getKey(), "dependsOn", new ArrayList<>(e.getValue())));
        }
        Map<String, Object> metadata = new LinkedHashMap<>();
        metadata.put("timestamp", report.getCreatedAt().withNano(0) + "Z");
        metadata.put("tools", Map.of("components", List.of(Map.of("type", "application", "name", "cpdra",
                "version", ReportJson.TOOL_VERSION))));
        metadata.put("component", Map.of("type", "application", "name", report.getSourceName(), "bom-ref", "workspace"));

        Map<String, Object> root = new LinkedHashMap<>();
        root.put("bomFormat", "CycloneDX");
        root.put("specVersion", "1.5");
        root.put("serialNumber", "urn:uuid:" + UUID.nameUUIDFromBytes(
                (report.getSourceName() + components.keySet()).getBytes(StandardCharsets.UTF_8)));
        root.put("version", 1);
        root.put("metadata", metadata);
        root.put("components", new ArrayList<>(components.values()));
        root.put("dependencies", deps);
        root.put("vulnerabilities", vulnerabilities);
        return root;
    }

    private static Map<String, Object> component(String type, String key, String version, String ref, String scope) {
        Map<String, Object> c = new LinkedHashMap<>();
        c.put("type", type);
        c.put("bom-ref", ref);
        c.put("group", key.substring(0, key.indexOf(':')));
        c.put("name", key.substring(key.indexOf(':') + 1));
        if (version != null) c.put("version", version);
        c.put("purl", ref);
        if (scope != null) c.put("scope", scope);
        return c;
    }

    /** Package URL, e.g. pkg:maven/org.apache.logging.log4j/log4j-core@2.14.1 (npm keys become pkg:npm/...). */
    static String purl(String key, String version) {
        String g = key.substring(0, key.indexOf(':'));
        String a = key.substring(key.indexOf(':') + 1);
        String base = g.equals("npm") ? "pkg:npm/" + a.replace("@", "%40") : "pkg:maven/" + g + "/" + a;
        return version == null ? base : base + "@" + version;
    }

    private static String purlFromCoordinate(String coord) {
        int last = coord.lastIndexOf(':');
        String key = coord.substring(0, last);
        String v = coord.substring(last + 1);
        return purl(key, v.equals("?") ? null : v);
    }
}

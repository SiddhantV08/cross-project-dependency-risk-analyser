package com.cpdra.vuln;

import com.cpdra.model.Version;
import com.cpdra.risk.Severity;
import com.cpdra.util.HttpTransport;
import com.cpdra.util.Json;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Client for OSV.dev (https://osv.dev), Google's open vulnerability database, Maven ecosystem.
 *
 * <ol>
 *   <li>POST /v1/querybatch with every (library, version) pair: returns the vulnerability ids per pair;</li>
 *   <li>GET /v1/vulns/{id} once per id: the full record (ranges, CVSS, aliases), cached on disk for a day.</li>
 * </ol>
 * The affected ranges are always checked again locally with our own Maven version ordering.
 */
public final class OsvClient {

    public static final String API = "https://api.osv.dev/v1/";
    private static final int BATCH = 500;
    private static final Duration TTL = Duration.ofHours(24);

    private final HttpTransport http;
    private final Path cacheDir;   // may be null (no disk cache)

    public OsvClient(HttpTransport http, Path cacheDir) {
        this.http = http;
        this.cacheDir = cacheDir == null ? null : cacheDir.resolve("osv");
    }

    /**
     * Looks up every coordinate "groupId:artifactId:version".
     * @return coordinate → vulnerabilities that affect exactly that version (empty list = checked and clean)
     * @throws IOException if OSV.dev can't be reached (the caller falls back to the built-in database)
     */
    public Map<String, List<VulnerabilityEntry>> lookup(Collection<String> coordinates) throws IOException {
        List<String> coords = new ArrayList<>(new LinkedHashSet<>(coordinates));
        Map<String, List<String>> idsByCoord = new LinkedHashMap<>();
        for (int from = 0; from < coords.size(); from += BATCH) {
            List<String> chunk = coords.subList(from, Math.min(coords.size(), from + BATCH));
            List<Object> queries = new ArrayList<>();
            for (String c : chunk) {
                int last = c.lastIndexOf(':');
                queries.add(Json.map("package", Json.map("name", c.substring(0, last), "ecosystem", "Maven"),
                        "version", c.substring(last + 1)));
            }
            byte[] body = http.postJson(API + "querybatch", Json.writeCompact(Json.map("queries", queries)));
            List<Object> results = Json.arr(Json.parse(new String(body, StandardCharsets.UTF_8)), "results");
            for (int i = 0; i < chunk.size(); i++) {
                List<String> ids = new ArrayList<>();
                if (i < results.size()) {
                    for (Object v : Json.arr(results.get(i), "vulns")) {
                        String id = Json.str(v, "id");
                        if (id != null) ids.add(id);
                    }
                }
                idsByCoord.put(chunk.get(i), ids);
            }
        }

        Map<String, Map<String, Object>> records = new LinkedHashMap<>();
        for (List<String> ids : idsByCoord.values()) {
            for (String id : ids) {
                if (!records.containsKey(id)) records.put(id, vuln(id));
            }
        }

        Map<String, List<VulnerabilityEntry>> out = new LinkedHashMap<>();
        for (Map.Entry<String, List<String>> e : idsByCoord.entrySet()) {
            String coord = e.getKey();
            int last = coord.lastIndexOf(':');
            String key = coord.substring(0, last);
            Version version = Version.parseOrNull(coord.substring(last + 1));
            List<VulnerabilityEntry> found = new ArrayList<>();
            for (String id : e.getValue()) {
                Map<String, Object> rec = records.get(id);
                if (rec == null) continue;
                VulnerabilityEntry entry = toEntry(rec, key);
                if (entry != null && version != null && entry.affects(version)) found.add(entry);
            }
            out.put(coord, found);
        }
        return out;
    }

    /** One full OSV record, from the disk cache when fresh. */
    private Map<String, Object> vuln(String id) throws IOException {
        if (!id.matches("[A-Za-z0-9._\\-]+")) return null;
        Path cached = cacheDir == null ? null : cacheDir.resolve("vulns").resolve(id + ".json");
        if (cached != null && Files.isRegularFile(cached)
                && Files.getLastModifiedTime(cached).toInstant().isAfter(Instant.now().minus(TTL))) {
            return Json.parseObject(Files.readString(cached, StandardCharsets.UTF_8));
        }
        byte[] body = http.get(API + "vulns/" + id);
        if (body == null) return null;
        String text = new String(body, StandardCharsets.UTF_8);
        if (cached != null) {
            Files.createDirectories(cached.getParent());
            Files.writeString(cached, text, StandardCharsets.UTF_8);
        }
        return Json.parseObject(text);
    }

    /**
     * Maps an OSV record to our entry model, for one Maven package.
     * Ranges come from the ECOSYSTEM events: introduced / fixed / last_affected.
     */
    public static VulnerabilityEntry toEntry(Map<String, Object> rec, String libraryKey) {
        List<AffectedRange> ranges = new ArrayList<>();
        for (Object aff : Json.arr(rec, "affected")) {
            Map<String, Object> pkg = Json.obj(aff, "package");
            if (!"Maven".equals(Json.str(pkg, "ecosystem")) || !libraryKey.equals(Json.str(pkg, "name"))) continue;
            for (Object range : Json.arr(aff, "ranges")) {
                if (!"ECOSYSTEM".equals(Json.str(range, "type"))) continue;
                Version introduced = null;
                for (Object ev : Json.arr(range, "events")) {
                    String in = Json.str(ev, "introduced");
                    String fixed = Json.str(ev, "fixed");
                    String last = Json.str(ev, "last_affected");
                    if (in != null) {
                        introduced = in.equals("0") ? null : Version.parseOrNull(in);
                    } else if (fixed != null) {
                        ranges.add(new AffectedRange(introduced, Version.parseOrNull(fixed), null));
                        introduced = null;
                    } else if (last != null) {
                        ranges.add(new AffectedRange(introduced, null, Version.parseOrNull(last)));
                        introduced = null;
                    }
                }
                // "introduced" with no end: every later version is affected
                List<Object> events = Json.arr(range, "events");
                if (!events.isEmpty() && Json.str(events.get(events.size() - 1), "introduced") != null) {
                    ranges.add(new AffectedRange(introduced, null, null));
                }
            }
        }
        if (ranges.isEmpty()) return null;

        String vector = null;
        for (Object sev : Json.arr(rec, "severity")) {
            String type = Json.str(sev, "type");
            if ("CVSS_V3".equals(type)) vector = Json.str(sev, "score");
        }
        double cvss = Cvss3.baseScore(vector);
        Severity severity = Severity.parse(Json.str(Json.obj(rec, "database_specific"), "severity"));
        if (severity == null) severity = cvss >= 0 ? Severity.fromCvss(cvss) : Severity.MEDIUM;
        List<String> aliases = new ArrayList<>();
        for (Object a : Json.arr(rec, "aliases")) aliases.add(String.valueOf(a));
        List<String> refs = new ArrayList<>();
        for (Object r : Json.arr(rec, "references")) {
            String url = Json.str(r, "url");
            if (url != null && refs.size() < 5) refs.add(url);
        }
        String summary = Json.str(rec, "summary");
        if (summary == null) summary = Json.str(rec, "details");
        if (summary != null && summary.length() > 200) summary = summary.substring(0, 197) + "...";
        return new VulnerabilityEntry(libraryKey, Json.str(rec, "id"), aliases, severity, cvss, vector, ranges,
                summary == null ? "" : summary, refs, false, -1, "osv");
    }

    /** All the CVE ids in some entries (for KEV / EPSS look-ups). */
    static Set<String> cves(Collection<List<VulnerabilityEntry>> lists) {
        Set<String> out = new LinkedHashSet<>();
        for (List<VulnerabilityEntry> l : lists) for (VulnerabilityEntry e : l) out.add(e.getCveId());
        return out;
    }
}

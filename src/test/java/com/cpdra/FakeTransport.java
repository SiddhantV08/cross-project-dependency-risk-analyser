package com.cpdra;

import com.cpdra.util.HttpTransport;
import com.cpdra.util.Json;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Plays the network from recorded files in src/test/resources/com/cpdra/osv (OSV records, CISA KEV)
 * and a local folder for Maven Central. Tests never touch the real network.
 */
final class FakeTransport implements HttpTransport {

    final List<String> requests = new CopyOnWriteArrayList<>();
    private final Map<String, Object> index;
    private final java.nio.file.Path mavenRoot;
    boolean down;

    FakeTransport(java.nio.file.Path mavenRoot) throws IOException {
        this.index = Json.parseObject(resource("index.json"));
        this.mavenRoot = mavenRoot;
    }

    static String resource(String name) throws IOException {
        try (InputStream in = FakeTransport.class.getResourceAsStream("/com/cpdra/osv/" + name)) {
            if (in == null) return null;
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    @Override
    public byte[] get(String url) throws IOException {
        requests.add("GET " + url);
        if (down) throw new IOException("network is down (test)");
        if (url.startsWith("https://api.osv.dev/v1/vulns/")) {
            String body = resource("vulns/" + url.substring(url.lastIndexOf('/') + 1) + ".json");
            return body == null ? null : body.getBytes(StandardCharsets.UTF_8);
        }
        if (url.contains("known_exploited_vulnerabilities")) return resource("kev.json").getBytes(StandardCharsets.UTF_8);
        if (url.startsWith("https://api.first.org/data/v1/epss")) {
            // made-up scores, only to test the plumbing
            return "{\"data\":[{\"cve\":\"CVE-2021-44228\",\"epss\":\"0.97\"},{\"cve\":\"CVE-2022-42889\",\"epss\":\"0.95\"}]}"
                    .getBytes(StandardCharsets.UTF_8);
        }
        if (url.startsWith("https://repo1.maven.org/maven2/") && mavenRoot != null) {
            java.nio.file.Path f = mavenRoot.resolve(url.substring("https://repo1.maven.org/maven2/".length()));
            return java.nio.file.Files.isRegularFile(f) ? java.nio.file.Files.readAllBytes(f) : null;
        }
        return null;
    }

    @Override
    public byte[] postJson(String url, String json) throws IOException {
        requests.add("POST " + url);
        if (down) throw new IOException("network is down (test)");
        if (!url.equals("https://api.osv.dev/v1/querybatch")) throw new IOException("unexpected POST " + url);
        // Answer with every recorded id of the package; the client must check the version ranges itself.
        List<Object> results = new ArrayList<>();
        for (Object q : Json.arr(Json.parse(json), "queries")) {
            String name = Json.str(Json.obj(q, "package"), "name");
            List<Object> vulns = new ArrayList<>();
            for (Object id : Json.arr(index, name)) vulns.add(Json.map("id", id));
            results.add(Json.map("vulns", vulns));
        }
        return Json.writeCompact(Json.map("results", results)).getBytes(StandardCharsets.UTF_8);
    }
}

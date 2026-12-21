package com.cpdra.resolve;

import com.cpdra.parser.InvalidPomException;
import com.cpdra.parser.PomModel;
import com.cpdra.parser.PomParser;
import com.cpdra.util.HttpTransport;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Maven Central (or another remote repository) over HTTP, with a disk cache, so each pom is downloaded once
 * (default cache: ~/.cpdra/cache/maven). Only used with --online. Network problems become warnings:
 * the analysis carries on with what is known.
 */
public final class RemoteRepository implements PomRepository {

    public static final String MAVEN_CENTRAL = "https://repo1.maven.org/maven2/";

    private final String baseUrl;
    private final Path cacheDir;
    private final HttpTransport http;
    private final PomParser parser = new PomParser();
    private final Map<String, Optional<PomModel>> memory = new ConcurrentHashMap<>();
    private final List<String> problems = new CopyOnWriteArrayList<>();
    private volatile boolean unreachable;

    public RemoteRepository(String baseUrl, Path cacheDir, HttpTransport http) {
        this.baseUrl = baseUrl.endsWith("/") ? baseUrl : baseUrl + "/";
        this.cacheDir = cacheDir;
        this.http = http;
    }

    @Override
    public PomModel find(String groupId, String artifactId, String version) {
        if (groupId == null || artifactId == null || version == null) return null;
        if (!LocalRepository.safe(groupId) || !LocalRepository.safe(artifactId) || !LocalRepository.safe(version)) return null;
        String rel = PomRepository.layoutPath(groupId, artifactId, version);
        return memory.computeIfAbsent(rel, this::load).orElse(null);
    }

    private Optional<PomModel> load(String rel) {
        Path cached = cacheDir == null ? null : cacheDir.resolve(rel);
        try {
            if (cached != null && Files.isRegularFile(cached)) {
                return Optional.of(parser.readModel(cached));
            }
            if (unreachable) return Optional.empty(); // stop hammering after the first network failure
            byte[] body = http.get(baseUrl + rel);
            if (body == null) return Optional.empty(); // 404
            if (cached != null) {
                Files.createDirectories(cached.getParent());
                Path tmp = Files.createTempFile(cached.getParent(), "dl", ".tmp");
                Files.write(tmp, body);
                Files.move(tmp, cached, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            }
            return Optional.of(parser.readModel(cached != null ? cached : Path.of(rel), body));
        } catch (IOException e) {
            unreachable = true;
            problems.add("Could not download from " + baseUrl + " (" + e.getMessage() + "); continuing offline");
            return Optional.empty();
        } catch (InvalidPomException | RuntimeException e) {
            return Optional.empty();
        }
    }

    /** Network problems seen so far (shown as warnings). */
    public List<String> getProblems() {
        return Collections.unmodifiableList(problems);
    }

    @Override
    public String describe() {
        return "remote repository " + baseUrl + (cacheDir == null ? "" : " (cache " + cacheDir + ")");
    }
}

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

    /** maven-metadata.xml older than this is downloaded again (new releases appear all the time). */
    static final java.time.Duration METADATA_TTL = java.time.Duration.ofHours(24);
    private final Map<String, List<String>> metadata = new ConcurrentHashMap<>();

    @Override
    public List<String> availableVersions(String groupId, String artifactId) {
        if (groupId == null || artifactId == null || !LocalRepository.safe(groupId) || !LocalRepository.safe(artifactId)) {
            return List.of();
        }
        return metadata.computeIfAbsent(MavenMetadata.layoutPath(groupId, artifactId), this::loadMetadata);
    }

    private List<String> loadMetadata(String rel) {
        Path cached = cacheDir == null ? null : cacheDir.resolve(rel);
        try {
            if (cached != null && Files.isRegularFile(cached) && Files.getLastModifiedTime(cached).toInstant()
                    .isAfter(java.time.Instant.now().minus(METADATA_TTL))) {
                return MavenMetadata.versions(Files.readAllBytes(cached));
            }
            if (unreachable) return cached != null && Files.isRegularFile(cached)
                    ? MavenMetadata.versions(Files.readAllBytes(cached)) : List.of(); // stale is better than nothing
            byte[] body = http.get(baseUrl + rel);
            if (body == null) return List.of();
            if (cached != null) {
                Files.createDirectories(cached.getParent());
                Path tmp = Files.createTempFile(cached.getParent(), "md", ".tmp");
                Files.write(tmp, body);
                Files.move(tmp, cached, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            }
            return MavenMetadata.versions(body);
        } catch (IOException e) {
            unreachable = true;
            problems.add("Could not download from " + baseUrl + " (" + e.getMessage() + "); continuing offline");
            return List.of();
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

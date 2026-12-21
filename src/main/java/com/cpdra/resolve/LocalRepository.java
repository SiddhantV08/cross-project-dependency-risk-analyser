package com.cpdra.resolve;

import com.cpdra.parser.InvalidPomException;
import com.cpdra.parser.PomModel;
import com.cpdra.parser.PomParser;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * A folder in standard Maven repository layout, e.g. ~/.m2/repository or samples/mock-repo.
 * Results (including "not found") are cached, and the cache is thread-safe.
 */
public final class LocalRepository implements PomRepository {

    private final Path root;
    private final PomParser parser = new PomParser();
    private final Map<String, Optional<PomModel>> cache = new ConcurrentHashMap<>();

    public LocalRepository(Path root) {
        this.root = root;
    }

    public Path getRoot() {
        return root;
    }

    @Override
    public PomModel find(String groupId, String artifactId, String version) {
        if (groupId == null || artifactId == null || version == null) return null;
        if (!safe(groupId) || !safe(artifactId) || !safe(version)) return null; // no "../" tricks
        String rel = PomRepository.layoutPath(groupId, artifactId, version);
        return cache.computeIfAbsent(rel, r -> {
            Path file = root.resolve(r);
            if (!Files.isRegularFile(file)) return Optional.empty();
            try {
                return Optional.of(parser.readModel(file));
            } catch (InvalidPomException | RuntimeException e) {
                return Optional.empty();
            }
        }).orElse(null);
    }

    /**
     * Versions from maven-metadata*.xml files in the library's folder (Maven keeps e.g. maven-metadata-central.xml
     * there). The version sub-folders are NOT used: they only show what happens to be downloaded.
     */
    @Override
    public List<String> availableVersions(String groupId, String artifactId) {
        if (groupId == null || artifactId == null || !safe(groupId) || !safe(artifactId)) return List.of();
        Path dir = root.resolve(groupId.replace('.', '/')).resolve(artifactId);
        if (!Files.isDirectory(dir)) return List.of();
        java.util.LinkedHashSet<String> all = new java.util.LinkedHashSet<>();
        try (java.util.stream.Stream<Path> files = Files.list(dir)) {
            for (Path f : (Iterable<Path>) files::iterator) {
                String name = f.getFileName().toString();
                if (name.startsWith("maven-metadata") && name.endsWith(".xml") && !name.contains("local")) {
                    all.addAll(MavenMetadata.versions(Files.readAllBytes(f)));
                }
            }
        } catch (java.io.IOException | RuntimeException e) {
            return List.of();
        }
        return new java.util.ArrayList<>(all);
    }

    /** Coordinates must not contain path separators or "..", or a pom could point us anywhere on disk. */
    static boolean safe(String part) {
        return !part.contains("..") && !part.contains("/") && !part.contains("\\") && !part.contains(":")
                && !part.isBlank();
    }

    @Override
    public String describe() {
        return "local repository " + root;
    }
}

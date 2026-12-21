package com.cpdra.parser;

import com.cpdra.model.Project;
import com.cpdra.resolve.PomRepository;

import java.io.IOException;
import java.nio.file.FileVisitResult;
import java.nio.file.FileVisitOption;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Finds every build file inside a folder and turns each one into a Project.
 *
 * Robustness rules (bug fixes vs version 1):
 *  - ONE bad file never stops the scan: InvalidPomException AND any RuntimeException
 *    (e.g. an unexpected NumberFormatException) become a warning for that file only;
 *  - if the folder is deeper than the depth limit, a warning says how many folders were not searched;
 *  - two poms with the same groupId:artifactId are reported with BOTH versions and paths,
 *    and the newer one is kept.
 *
 * Maven poms are read in two passes: first all raw models, then each project is built
 * with its whole parent chain ({@link EffectiveModelBuilder}), using scanned poms first and then the repository.
 */
public class ProjectLoader {

    public static final int DEFAULT_MAX_DEPTH = 12;
    private static final Set<String> IGNORED = Set.of("target", "build", ".git", "node_modules", ".idea", ".gradle", "out");

    private final int maxDepth;
    private final PomRepository repository;
    private boolean scanSourceFolders;
    private final List<String> warnings = new ArrayList<>();
    private Map<String, PomModel> lastRawModels = new LinkedHashMap<>();

    public ProjectLoader() {
        this(DEFAULT_MAX_DEPTH, PomRepository.NONE);
    }

    public ProjectLoader(int maxDepth, PomRepository repository) {
        this.maxDepth = Math.max(1, maxDepth);
        this.repository = repository == null ? PomRepository.NONE : repository;
    }

    /**
     * Whether to look inside a module's src/ folder. Off by default: real projects keep pom.xml files there only
     * as test fixtures or archetype templates (Apache Maven itself has hundreds), which are not real projects.
     */
    public ProjectLoader scanSourceFolders(boolean on) {
        this.scanSourceFolders = on;
        return this;
    }

    /** Version-1 style API: returns the projects; read warnings with {@link #getWarnings()}. */
    public List<Project> loadFolder(Path folder) throws IOException {
        return load(folder).getProjects();
    }

    public LoadResult load(Path folder) throws IOException {
        warnings.clear();
        if (folder == null || !Files.isDirectory(folder)) {
            throw new IOException("Not a folder: " + folder);
        }
        List<Path> buildFiles = findBuildFiles(folder);

        // Pass 1: raw models (Maven) or finished projects (other ecosystems)
        Map<String, PomModel> modelsByKey = new LinkedHashMap<>();
        List<Project> otherProjects = new ArrayList<>();
        PomParser pomParser = new PomParser();
        for (Path file : buildFiles) {
            ProjectParser parser = ParserFactory.getParser(file);
            try {
                if (parser instanceof PomParser) {
                    PomModel model = pomParser.readModel(file);
                    warnings.addAll(model.getWarnings());
                    if (model.getEffectiveGroupId() == null) {
                        warnings.add("Skipped: " + file + ": missing <groupId>");
                        continue;
                    }
                    PomModel existing = modelsByKey.get(model.getKey());
                    if (existing != null) {
                        PomModel keep = newer(existing, model);
                        warnings.add("Duplicate project " + model.getKey() + ": version "
                                + existing.getEffectiveVersionText() + " in " + existing.getFile() + " and version "
                                + model.getEffectiveVersionText() + " in " + model.getFile()
                                + " (kept " + keep.getEffectiveVersionText() + " from " + keep.getFile() + ")");
                        if (keep == existing) continue;
                    }
                    modelsByKey.put(model.getKey(), model);
                } else if (parser != null) {
                    otherProjects.add(parser.parse(file));
                }
            } catch (InvalidPomException e) {
                warnings.add("Skipped: " + e.getMessage());
            } catch (RuntimeException e) {
                warnings.add("Skipped: " + file + ": unexpected problem (" + e + ")");
            }
        }

        // Pass 2: effective Maven projects with the full parent chain
        Map<String, Project> byKey = buildProjects(modelsByKey, repository, warnings);
        for (Project p : otherProjects) {
            if (byKey.containsKey(p.getKey())) {
                warnings.add("Duplicate project " + p.getKey() + " in " + p.getSourceFile() + " (ignored)");
            } else {
                byKey.put(p.getKey(), p);
            }
        }
        if (byKey.isEmpty()) {
            warnings.add("No build files (pom.xml, package.json, build.gradle) found in " + folder);
        }
        lastRawModels = modelsByKey;
        return new LoadResult(new ArrayList<>(byKey.values()), warnings, modelsByKey);
    }

    /**
     * Pass 2 on its own: effective projects from raw models. Public and static so the what-if simulator can
     * rebuild a workspace from EDITED models (a changed parent property affects every child).
     */
    public static Map<String, Project> buildProjects(Map<String, PomModel> modelsByKey, PomRepository repository,
                                                     List<String> warnings) {
        Map<Path, PomModel> modelsByPath = new LinkedHashMap<>();
        for (PomModel m : modelsByKey.values()) {
            if (m.getFile() != null) modelsByPath.put(m.getFile().toAbsolutePath().normalize(), m);
        }
        ScannedLookup lookup = new ScannedLookup(modelsByKey, modelsByPath,
                repository == null ? PomRepository.NONE : repository);
        EffectiveModelBuilder builder = new EffectiveModelBuilder(lookup);
        Map<String, Project> byKey = new LinkedHashMap<>();
        for (PomModel model : modelsByKey.values()) {
            try {
                byKey.put(model.getKey(), builder.build(model));
            } catch (InvalidPomException e) {
                warnings.add("Skipped: " + e.getMessage());
            } catch (RuntimeException e) {
                warnings.add("Skipped: " + model.getFile() + ": unexpected problem (" + e + ")");
            }
            warnings.addAll(builder.drainWarnings());
        }
        return byKey;
    }

    public PomRepository getRepository() {
        return repository;
    }

    private List<Path> findBuildFiles(Path folder) throws IOException {
        List<Path> found = new ArrayList<>();
        List<Path> tooDeep = new ArrayList<>();
        int[] sourceFolders = {0};
        Files.walkFileTree(folder, EnumSet.noneOf(FileVisitOption.class), maxDepth, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
                if (!dir.equals(folder) && isIgnored(dir)) return FileVisitResult.SKIP_SUBTREE;
                if (!scanSourceFolders && !dir.equals(folder) && isModuleSourceFolder(dir)) {
                    sourceFolders[0]++;
                    return FileVisitResult.SKIP_SUBTREE;
                }
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                if (attrs.isDirectory()) {
                    // walkFileTree reports folders AT the depth limit as "files": we will not look inside them
                    if (!isIgnored(file)) tooDeep.add(file);
                } else if (ParserFactory.isSupported(file)) {
                    found.add(file);
                }
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFileFailed(Path file, IOException exc) {
                warnings.add("Could not read " + file + " (" + exc.getMessage() + ")");
                return FileVisitResult.CONTINUE;
            }
        });
        if (!tooDeep.isEmpty()) {
            warnings.add("Scan depth limit (" + maxDepth + ") reached: " + tooDeep.size()
                    + " folder(s) were NOT searched, e.g. " + tooDeep.get(0) + ". Use --max-depth to go deeper.");
        }
        if (sourceFolders[0] > 0 && found.isEmpty()) {
            warnings.add("No projects found outside src/ folders; build files inside src/ are skipped as test "
                    + "fixtures. Use --scan-src to include them.");
        }
        Collections.sort(found);
        return found;
    }

    /** A folder called "src" next to a build file: the source tree of a module. */
    private static boolean isModuleSourceFolder(Path dir) {
        Path name = dir.getFileName();
        if (name == null || !name.toString().equals("src") || dir.getParent() == null) return false;
        for (String build : new String[]{"pom.xml", "build.gradle", "build.gradle.kts", "package.json"}) {
            if (Files.isRegularFile(dir.getParent().resolve(build))) return true;
        }
        return false;
    }

    private static boolean isIgnored(Path dir) {
        Path name = dir.getFileName();
        return name != null && IGNORED.contains(name.toString());
    }

    private static PomModel newer(PomModel a, PomModel b) {
        try {
            com.cpdra.model.Version va = com.cpdra.model.Version.parseOrNull(a.getEffectiveVersionText());
            com.cpdra.model.Version vb = com.cpdra.model.Version.parseOrNull(b.getEffectiveVersionText());
            if (va == null) return vb == null ? a : b;
            if (vb == null) return a;
            return vb.isNewerThan(va) ? b : a;
        } catch (RuntimeException e) {
            return a;
        }
    }

    public List<String> getWarnings() {
        return Collections.unmodifiableList(warnings);
    }

    public Map<String, PomModel> getRawModels() {
        return Collections.unmodifiableMap(lastRawModels);
    }

    /** Finds parents in the scanned set (by relativePath, then by key), then in the repository. */
    private static final class ScannedLookup implements EffectiveModelBuilder.PomLookup {
        private final Map<String, PomModel> byKey;
        private final Map<Path, PomModel> byPath;
        private final PomRepository repository;

        ScannedLookup(Map<String, PomModel> byKey, Map<Path, PomModel> byPath, PomRepository repository) {
            this.byKey = byKey;
            this.byPath = byPath;
            this.repository = repository;
        }

        @Override
        public PomModel findParent(PomModel child) {
            PomModel.ParentRef ref = child.getParent();
            if (ref == null) return null;
            if (child.getFile() != null && !ref.relativePath.isEmpty() && child.getFile().getParent() != null) {
                Path rel = child.getFile().getParent().resolve(ref.relativePath);
                if (!rel.toString().endsWith(".xml")) rel = rel.resolve("pom.xml");
                PomModel onDisk = byPath.get(rel.toAbsolutePath().normalize());
                if (onDisk != null && onDisk.getKey().equals(ref.key())) return onDisk;
            }
            PomModel scanned = byKey.get(ref.key());
            if (scanned != null) return scanned;
            return repository.find(ref.groupId, ref.artifactId, ref.version);
        }

        @Override
        public PomModel find(String groupId, String artifactId, String version) {
            PomModel scanned = byKey.get(groupId + ":" + artifactId);
            if (scanned != null) return scanned;
            return repository.find(groupId, artifactId, version);
        }
    }
}

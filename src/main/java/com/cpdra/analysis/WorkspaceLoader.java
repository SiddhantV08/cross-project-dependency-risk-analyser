package com.cpdra.analysis;

import com.cpdra.config.AnalysisConfig;
import com.cpdra.config.SuppressionFile;
import com.cpdra.model.Project;
import com.cpdra.parser.LoadResult;
import com.cpdra.parser.ProjectLoader;
import com.cpdra.resolve.ChainRepository;
import com.cpdra.resolve.DependencyResolution;
import com.cpdra.resolve.LocalRepository;
import com.cpdra.resolve.PomRepository;
import com.cpdra.vuln.VulnerabilityDatabase;
import com.cpdra.vuln.VulnerabilitySource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * All the I/O of an analysis in one place: scan the folder, read poms (with parents from repositories),
 * resolve dependencies, choose the vulnerability source and read the suppression file.
 * The result is a {@link Workspace}; analysing it is pure computation.
 */
public class WorkspaceLoader {

    private final AnalysisConfig config;
    private final Consumer<String> progress;

    public WorkspaceLoader(AnalysisConfig config, Consumer<String> progress) {
        this.config = config;
        this.progress = progress == null ? s -> { } : progress;
    }

    public Workspace load(Path folder) throws IOException {
        List<String> warnings = new ArrayList<>();
        PomRepository repository = buildRepository(warnings);

        progress.accept("Reading build files in " + folder + " ...");
        ProjectLoader loader = new ProjectLoader(config.getMaxScanDepth(), repository);
        LoadResult loaded = loader.load(folder);
        warnings.addAll(loaded.getWarnings());

        Map<String, DependencyResolution> resolutions = new LinkedHashMap<>();
        java.util.Set<String> internal = new java.util.HashSet<>();
        for (Project p : loaded.getProjects()) internal.add(p.getKey());
        for (Project p : loaded.getProjects()) {
            resolutions.put(p.getKey(), DependencyResolution.directOnly(p, internal::contains));
        }

        VulnerabilitySource vulns = VulnerabilityDatabase.getInstance();

        Path ignoreFile = config.getSuppressionFile() != null ? config.getSuppressionFile()
                : folder.resolve(SuppressionFile.DEFAULT_NAME);
        if (config.getSuppressionFile() != null && !Files.isRegularFile(ignoreFile)) {
            warnings.add("Suppression file " + ignoreFile + " does not exist");
        }
        SuppressionFile suppressions = SuppressionFile.load(ignoreFile, LocalDate.now());

        String name = folder.toAbsolutePath().normalize().getFileName() == null ? folder.toString()
                : folder.toAbsolutePath().normalize().getFileName().toString();
        return new Workspace(name, folder, loaded.getProjects(), warnings, loaded.getRawModels(), resolutions,
                vulns, suppressions, p -> DependencyResolution.directOnly(p, internal::contains));
    }

    /** Local repositories from the config (e.g. ~/.m2/repository, samples/mock-repo). */
    PomRepository buildRepository(List<String> warnings) {
        List<PomRepository> repos = new ArrayList<>();
        for (Path p : config.getRepositories()) {
            if (Files.isDirectory(p)) repos.add(new LocalRepository(p));
        }
        return repos.isEmpty() ? PomRepository.NONE : new ChainRepository(repos);
    }
}

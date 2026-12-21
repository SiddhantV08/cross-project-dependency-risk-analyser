package com.cpdra.analysis;

import com.cpdra.config.AnalysisConfig;
import com.cpdra.config.SuppressionFile;
import com.cpdra.model.Project;
import com.cpdra.parser.LoadResult;
import com.cpdra.parser.ProjectLoader;
import com.cpdra.resolve.ChainRepository;
import com.cpdra.resolve.DependencyResolution;
import com.cpdra.resolve.DependencyTreeParser;
import com.cpdra.resolve.LocalRepository;
import com.cpdra.resolve.PomRepository;
import com.cpdra.resolve.RemoteRepository;
import com.cpdra.resolve.ResolvedDependency;
import com.cpdra.resolve.TransitiveResolver;
import com.cpdra.util.HttpTransport;
import com.cpdra.util.JdkHttpTransport;
import com.cpdra.vuln.CombinedVulnerabilitySource;
import com.cpdra.vuln.ExploitIntel;
import com.cpdra.vuln.OsvClient;
import com.cpdra.vuln.VulnerabilityDatabase;
import com.cpdra.vuln.VulnerabilityEntry;
import com.cpdra.vuln.VulnerabilitySource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * All the I/O of an analysis in one place:
 * <ol>
 *   <li>scan the folder and read the build files (parents from the scanned set, local repositories, Maven Central);</li>
 *   <li>resolve every project's dependencies: a {@code mvn dependency:tree} file, the transitive resolver,
 *       or direct dependencies only;</li>
 *   <li>choose the vulnerability source: the built-in database, or OSV.dev + CISA KEV + EPSS when online;</li>
 *   <li>read the suppression file.</li>
 * </ol>
 * The result is an immutable {@link Workspace}; analysing it afterwards is pure computation.
 * Every network problem becomes a warning, and the analysis goes on with what is known.
 */
public class WorkspaceLoader {

    private final AnalysisConfig config;
    private final Consumer<String> progress;
    private final HttpTransport http;

    public WorkspaceLoader(AnalysisConfig config, Consumer<String> progress) {
        this(config, progress, null);
    }

    /** @param http the network; null = the real one when {@code config.isOnline()}, otherwise none */
    public WorkspaceLoader(AnalysisConfig config, Consumer<String> progress, HttpTransport http) {
        this.config = config;
        this.progress = progress == null ? s -> { } : progress;
        this.http = !config.isOnline() ? HttpTransport.OFFLINE : http != null ? http : new JdkHttpTransport();
    }

    public Workspace load(Path folder) throws IOException {
        List<String> warnings = new ArrayList<>();
        List<RemoteRepository> remotes = new ArrayList<>();
        PomRepository repository = buildRepository(remotes);

        progress.accept("Reading build files in " + folder + " ...");
        ProjectLoader loader = new ProjectLoader(config.getMaxScanDepth(), repository)
                .scanSourceFolders(config.isScanSourceFolders());
        LoadResult loaded = loader.load(folder);
        warnings.addAll(loaded.getWarnings());

        Set<String> internal = new HashSet<>();
        for (Project p : loaded.getProjects()) internal.add(p.getKey());

        // ---- dependencies
        Function<Project, DependencyResolution> resolver;
        if (config.isTransitive()) {
            TransitiveResolver tr = new TransitiveResolver(repository, loaded.getRawModels(), internal::contains,
                    config.getMaxTransitiveDepth());
            resolver = tr::resolve;
        } else {
            resolver = p -> DependencyResolution.directOnly(p, internal::contains);
        }
        Map<String, DependencyResolution> fromTree = Map.of();
        if (config.getDependencyTreeFile() != null) {
            try {
                fromTree = DependencyTreeParser.parse(config.getDependencyTreeFile(), internal::contains);
            } catch (IOException e) {
                warnings.add("Could not read dependency tree file " + config.getDependencyTreeFile() + " (" + e.getMessage() + ")");
            }
        }
        progress.accept("Resolving dependencies of " + loaded.getProjects().size() + " projects ...");
        Map<String, DependencyResolution> resolutions = new LinkedHashMap<>();
        List<String> withoutTree = new ArrayList<>();
        for (Project p : loaded.getProjects()) {
            DependencyResolution r = fromTree.get(p.getKey());
            if (r == null) {
                if (!fromTree.isEmpty()) withoutTree.add(p.getName());
                r = resolver.apply(p);
            }
            resolutions.put(p.getKey(), r);
        }
        if (config.getDependencyTreeFile() != null && !withoutTree.isEmpty()) {
            warnings.add("The dependency tree file has no tree for " + withoutTree.size() + " project(s) ("
                    + preview(withoutTree) + "); they were resolved from their poms instead");
        }
        if (config.isTransitive()) addUnresolvedWarning(resolutions, warnings, repository);
        for (RemoteRepository r : remotes) warnings.addAll(r.getProblems());

        // ---- vulnerabilities
        VulnerabilitySource vulns = VulnerabilityDatabase.getInstance();
        if (config.isOnline()) vulns = onlineSource(resolutions, warnings);

        // ---- suppressions
        Path ignoreFile = config.getSuppressionFile() != null ? config.getSuppressionFile()
                : folder.resolve(SuppressionFile.DEFAULT_NAME);
        if (config.getSuppressionFile() != null && !Files.isRegularFile(ignoreFile)) {
            warnings.add("Suppression file " + ignoreFile + " does not exist");
        }
        SuppressionFile suppressions = SuppressionFile.load(ignoreFile, LocalDate.now());

        String name = folder.toAbsolutePath().normalize().getFileName() == null ? folder.toString()
                : folder.toAbsolutePath().normalize().getFileName().toString();
        return new Workspace(name, folder, loaded.getProjects(), warnings, loaded.getRawModels(), resolutions,
                vulns, suppressions, resolver, repository);
    }

    /** Local repositories from the config (e.g. ~/.m2/repository, samples/mock-repo), then Maven Central if online. */
    PomRepository buildRepository(List<RemoteRepository> remotes) {
        List<PomRepository> repos = new ArrayList<>();
        for (Path p : config.getRepositories()) {
            if (Files.isDirectory(p)) repos.add(new LocalRepository(p));
        }
        if (config.isOnline()) {
            RemoteRepository central = new RemoteRepository(RemoteRepository.MAVEN_CENTRAL,
                    config.getCacheDir() == null ? null : config.getCacheDir().resolve("maven"), http);
            remotes.add(central);
            repos.add(central);
        }
        return repos.isEmpty() ? PomRepository.NONE : new ChainRepository(repos);
    }

    private VulnerabilitySource onlineSource(Map<String, DependencyResolution> resolutions, List<String> warnings) {
        Set<String> coords = new LinkedHashSet<>();
        for (DependencyResolution r : resolutions.values()) {
            for (ResolvedDependency d : r.getDependencies()) if (d.version() != null) coords.add(d.coordinate());
        }
        progress.accept("Checking " + coords.size() + " library versions on OSV.dev ...");
        Map<String, List<VulnerabilityEntry>> osv;
        try {
            osv = new OsvClient(http, config.getCacheDir()).lookup(coords);
        } catch (IOException | RuntimeException e) {
            warnings.add("OSV.dev not reachable (" + e.getMessage() + "); using the built-in vulnerability database");
            osv = Map.of();
        }
        Set<String> cves = new LinkedHashSet<>();
        for (List<VulnerabilityEntry> l : osv.values()) for (VulnerabilityEntry e : l) cves.add(e.getCveId());
        for (VulnerabilityEntry e : VulnerabilityDatabase.getInstance().all()) cves.add(e.getCveId());
        progress.accept("Fetching CISA KEV and EPSS data ...");
        ExploitIntel intel = ExploitIntel.fetch(http, config.getCacheDir(), cves, warnings);
        return new CombinedVulnerabilitySource(osv, VulnerabilityDatabase.getInstance(), intel);
    }

    /** One summary warning instead of one per library. */
    private static void addUnresolvedWarning(Map<String, DependencyResolution> resolutions, List<String> warnings,
                                             PomRepository repository) {
        if (repository == PomRepository.NONE) return; // no repository at all: nothing to look in (direct deps only)
        Set<String> missing = new LinkedHashSet<>();
        for (DependencyResolution r : resolutions.values()) missing.addAll(r.getUnresolved());
        if (missing.isEmpty()) return;
        warnings.add("Transitive dependencies unknown for " + missing.size() + " librar" + (missing.size() == 1 ? "y" : "ies")
                + " whose pom is not in " + repository.describe() + " (" + preview(new ArrayList<>(missing))
                + "). Use --repo <dir>, ~/.m2, --online or --tree-file for a complete picture.");
    }

    private static String preview(List<String> items) {
        if (items.size() <= 3) return String.join(", ", items);
        return String.join(", ", items.subList(0, 3)) + " and " + (items.size() - 3) + " more";
    }
}

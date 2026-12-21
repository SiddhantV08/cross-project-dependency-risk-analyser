package com.cpdra.config;

import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;

/**
 * Every setting of one analysis run, frozen in an immutable object.
 *
 * Version 1 kept settings in a mutable global singleton that the rules read directly, so tests could
 * interfere with each other and the analysis thread could read half-updated values. Now the config is
 * built once ({@link Builder}) and handed to the analyser and to every rule (constructor injection).
 * Immutable objects are automatically thread-safe.
 *
 * Design patterns: Builder, Immutable Object.
 */
public final class AnalysisConfig {

    // --- rules
    private final int hubThreshold;
    private final int hubHighThreshold;
    private final double externalHubRatio;
    private final int externalHubMinProjects;
    private final TestScopePolicy testScopePolicy;
    private final double nonProductionWeight;
    private final boolean includeNonProductionEdges;
    private final int cycleCap;
    // --- levels
    private final int mediumRiskFrom;
    private final int highRiskFrom;
    // --- scoring (see docs/SCORING.md)
    private final double saturationK;
    private final double propagationDecay;
    private final double criticalityWeight;
    private final double overallMaxBlend;
    private final double exploitedMultiplier;
    // --- loading and resolution
    private final int maxScanDepth;
    private final boolean scanSourceFolders;
    private final boolean transitive;
    private final int maxTransitiveDepth;
    private final List<Path> repositories;
    private final boolean online;
    private final Path cacheDir;
    private final Path dependencyTreeFile;
    private final com.cpdra.policy.Policy policy;
    private final Path suppressionFile;            // null = <folder>/.cpdra-ignore
    // --- monte carlo
    private final int monteCarloTrials;
    private final long seed;
    private final double maxFailureProbability;

    private AnalysisConfig(Builder b) {
        this.hubThreshold = b.hubThreshold;
        this.hubHighThreshold = b.hubHighThreshold;
        this.externalHubRatio = b.externalHubRatio;
        this.externalHubMinProjects = b.externalHubMinProjects;
        this.testScopePolicy = b.testScopePolicy;
        this.nonProductionWeight = b.nonProductionWeight;
        this.includeNonProductionEdges = b.includeNonProductionEdges;
        this.cycleCap = b.cycleCap;
        this.mediumRiskFrom = b.mediumRiskFrom;
        this.highRiskFrom = b.highRiskFrom;
        this.saturationK = b.saturationK;
        this.propagationDecay = b.propagationDecay;
        this.criticalityWeight = b.criticalityWeight;
        this.overallMaxBlend = b.overallMaxBlend;
        this.exploitedMultiplier = b.exploitedMultiplier;
        this.maxScanDepth = b.maxScanDepth;
        this.scanSourceFolders = b.scanSourceFolders;
        this.transitive = b.transitive;
        this.maxTransitiveDepth = b.maxTransitiveDepth;
        this.repositories = List.copyOf(b.repositories);
        this.online = b.online;
        this.cacheDir = b.cacheDir;
        this.dependencyTreeFile = b.dependencyTreeFile;
        this.policy = b.policy;
        this.suppressionFile = b.suppressionFile;
        this.monteCarloTrials = b.monteCarloTrials;
        this.seed = b.seed;
        this.maxFailureProbability = b.maxFailureProbability;
    }

    /** The defaults: offline, no extra repositories, transitive resolution on. */
    public static AnalysisConfig defaults() {
        return builder().build();
    }

    public static Builder builder() {
        return new Builder();
    }

    /** A builder pre-filled with these values (to change one setting). */
    public Builder toBuilder() {
        Builder b = new Builder();
        b.hubThreshold = hubThreshold;
        b.hubHighThreshold = hubHighThreshold;
        b.externalHubRatio = externalHubRatio;
        b.externalHubMinProjects = externalHubMinProjects;
        b.testScopePolicy = testScopePolicy;
        b.nonProductionWeight = nonProductionWeight;
        b.includeNonProductionEdges = includeNonProductionEdges;
        b.cycleCap = cycleCap;
        b.mediumRiskFrom = mediumRiskFrom;
        b.highRiskFrom = highRiskFrom;
        b.saturationK = saturationK;
        b.propagationDecay = propagationDecay;
        b.criticalityWeight = criticalityWeight;
        b.overallMaxBlend = overallMaxBlend;
        b.exploitedMultiplier = exploitedMultiplier;
        b.maxScanDepth = maxScanDepth;
        b.scanSourceFolders = scanSourceFolders;
        b.transitive = transitive;
        b.maxTransitiveDepth = maxTransitiveDepth;
        b.repositories = new ArrayList<>(repositories);
        b.online = online;
        b.cacheDir = cacheDir;
        b.dependencyTreeFile = dependencyTreeFile;
        b.policy = policy;
        b.suppressionFile = suppressionFile;
        b.monteCarloTrials = monteCarloTrials;
        b.seed = seed;
        b.maxFailureProbability = maxFailureProbability;
        return b;
    }

    public int getHubThreshold() { return hubThreshold; }
    public int getHubHighThreshold() { return hubHighThreshold; }
    public double getExternalHubRatio() { return externalHubRatio; }
    public int getExternalHubMinProjects() { return externalHubMinProjects; }
    public TestScopePolicy getTestScopePolicy() { return testScopePolicy; }
    public double getNonProductionWeight() { return nonProductionWeight; }
    public boolean isIncludeNonProductionEdges() { return includeNonProductionEdges; }
    public int getCycleCap() { return cycleCap; }
    public int getMediumRiskFrom() { return mediumRiskFrom; }
    public int getHighRiskFrom() { return highRiskFrom; }
    public double getSaturationK() { return saturationK; }
    public double getPropagationDecay() { return propagationDecay; }
    public double getCriticalityWeight() { return criticalityWeight; }
    public double getOverallMaxBlend() { return overallMaxBlend; }
    public double getExploitedMultiplier() { return exploitedMultiplier; }
    public int getMaxScanDepth() { return maxScanDepth; }

    /** False (default): build files inside a module's src/ folder (test fixtures, templates) are not projects. */
    public boolean isScanSourceFolders() { return scanSourceFolders; }
    public boolean isTransitive() { return transitive; }
    public int getMaxTransitiveDepth() { return maxTransitiveDepth; }
    public List<Path> getRepositories() { return repositories; }
    public boolean isOnline() { return online; }
    public Path getCacheDir() { return cacheDir; }
    public Path getDependencyTreeFile() { return dependencyTreeFile; }
    public Path getSuppressionFile() { return suppressionFile; }

    /** The team policy (rules + gates); never null. */
    public com.cpdra.policy.Policy getPolicy() { return policy; }
    public int getMonteCarloTrials() { return monteCarloTrials; }
    public long getSeed() { return seed; }
    public double getMaxFailureProbability() { return maxFailureProbability; }

    /** Design pattern: Builder. Every setter checks its value, so a built config is always valid. */
    public static final class Builder {
        private int hubThreshold = 3;
        private int hubHighThreshold = 6;
        private double externalHubRatio = 0.7;
        private int externalHubMinProjects = 3;
        private TestScopePolicy testScopePolicy = TestScopePolicy.DOWNWEIGHT;
        private double nonProductionWeight = 0.25;
        private boolean includeNonProductionEdges = false;
        private int cycleCap = 200;
        private int mediumRiskFrom = 25;
        private int highRiskFrom = 50;
        private double saturationK = 20;
        private double propagationDecay = 0.5;
        private double criticalityWeight = 0.3;
        private double overallMaxBlend = 0.5;
        private double exploitedMultiplier = 1.5;
        private int maxScanDepth = 12;
        private boolean scanSourceFolders;
        private boolean transitive = true;
        private int maxTransitiveDepth = 20;
        private List<Path> repositories = new ArrayList<>();
        private boolean online = false;
        private Path cacheDir = Paths.get(System.getProperty("user.home", "."), ".cpdra", "cache");
        private Path dependencyTreeFile;
        private com.cpdra.policy.Policy policy = com.cpdra.policy.Policy.NONE;
        private Path suppressionFile;
        private int monteCarloTrials = 10_000;
        private long seed = 42L;
        private double maxFailureProbability = 0.3;

        private Builder() {
        }

        public Builder hubThreshold(int v) {
            if (v < 1) throw new IllegalArgumentException("hub threshold must be at least 1");
            this.hubThreshold = v;
            if (hubHighThreshold < v) hubHighThreshold = v * 2;
            return this;
        }

        public Builder hubHighThreshold(int v) {
            if (v < hubThreshold) throw new IllegalArgumentException("high threshold must be >= hub threshold");
            this.hubHighThreshold = v;
            return this;
        }

        public Builder externalHubRatio(double v) {
            if (v <= 0 || v > 1) throw new IllegalArgumentException("ratio must be in (0, 1]");
            this.externalHubRatio = v;
            return this;
        }

        public Builder externalHubMinProjects(int v) {
            this.externalHubMinProjects = Math.max(1, v);
            return this;
        }

        public Builder testScopePolicy(TestScopePolicy p) {
            this.testScopePolicy = p == null ? TestScopePolicy.DOWNWEIGHT : p;
            return this;
        }

        public Builder nonProductionWeight(double w) {
            if (w < 0 || w > 1) throw new IllegalArgumentException("weight must be in [0, 1]");
            this.nonProductionWeight = w;
            return this;
        }

        public Builder includeNonProductionEdges(boolean b) {
            this.includeNonProductionEdges = b;
            return this;
        }

        public Builder cycleCap(int v) {
            this.cycleCap = Math.max(1, v);
            return this;
        }

        public Builder riskLevels(int mediumFrom, int highFrom) {
            if (mediumFrom < 0 || highFrom <= mediumFrom || highFrom > 100) {
                throw new IllegalArgumentException("need 0 <= medium < high <= 100");
            }
            this.mediumRiskFrom = mediumFrom;
            this.highRiskFrom = highFrom;
            return this;
        }

        public Builder saturationK(double k) {
            if (k <= 0) throw new IllegalArgumentException("k must be positive");
            this.saturationK = k;
            return this;
        }

        public Builder propagationDecay(double d) {
            if (d < 0 || d >= 1) throw new IllegalArgumentException("decay must be in [0, 1)");
            this.propagationDecay = d;
            return this;
        }

        public Builder criticalityWeight(double w) {
            this.criticalityWeight = Math.max(0, w);
            return this;
        }

        public Builder overallMaxBlend(double b) {
            if (b < 0 || b > 1) throw new IllegalArgumentException("blend must be in [0, 1]");
            this.overallMaxBlend = b;
            return this;
        }

        public Builder exploitedMultiplier(double m) {
            this.exploitedMultiplier = Math.max(1, m);
            return this;
        }

        public Builder scanSourceFolders(boolean on) {
            this.scanSourceFolders = on;
            return this;
        }

        public Builder maxScanDepth(int d) {
            this.maxScanDepth = Math.max(1, d);
            return this;
        }

        public Builder transitive(boolean t) {
            this.transitive = t;
            return this;
        }

        public Builder maxTransitiveDepth(int d) {
            this.maxTransitiveDepth = Math.max(1, d);
            return this;
        }

        public Builder addRepository(Path p) {
            if (p != null) repositories.add(p);
            return this;
        }

        public Builder repositories(List<Path> list) {
            this.repositories = new ArrayList<>(list);
            return this;
        }

        public Builder online(boolean o) {
            this.online = o;
            return this;
        }

        public Builder cacheDir(Path p) {
            if (p != null) this.cacheDir = p;
            return this;
        }

        public Builder dependencyTreeFile(Path p) {
            this.dependencyTreeFile = p;
            return this;
        }

        public Builder policy(com.cpdra.policy.Policy p) {
            this.policy = p == null ? com.cpdra.policy.Policy.NONE : p;
            return this;
        }

        public Builder suppressionFile(Path p) {
            this.suppressionFile = p;
            return this;
        }

        public Builder monteCarloTrials(int n) {
            this.monteCarloTrials = Math.max(0, n);
            return this;
        }

        public Builder seed(long s) {
            this.seed = s;
            return this;
        }

        public Builder maxFailureProbability(double p) {
            if (p < 0 || p > 1) throw new IllegalArgumentException("probability must be in [0, 1]");
            this.maxFailureProbability = p;
            return this;
        }

        public AnalysisConfig build() {
            return new AnalysisConfig(this);
        }
    }
}

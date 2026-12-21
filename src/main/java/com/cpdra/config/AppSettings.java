package com.cpdra.config;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * The GUI's preferences (one copy for the whole app): online mode, extra repositories, test-scope policy.
 * It no longer feeds the rules directly: {@link #toAnalysisConfig()} takes an immutable snapshot that
 * is handed to the analyser. Fields are volatile because the Swing thread writes them while a background
 * analysis may be starting.
 *
 * Design pattern: Singleton (lazy holder idiom: thread-safe without synchronized).
 */
public final class AppSettings {

    private volatile boolean online = false;
    private volatile TestScopePolicy testScopePolicy = TestScopePolicy.DOWNWEIGHT;
    private volatile int hubThreshold = 3;
    private volatile boolean useUserMavenRepository = true;
    private final List<Path> extraRepositories = new ArrayList<>();

    private AppSettings() {
        // private: nobody else can create one
    }

    private static final class Holder {
        private static final AppSettings INSTANCE = new AppSettings();
    }

    public static AppSettings getInstance() {
        return Holder.INSTANCE;
    }

    public boolean isOnline() {
        return online;
    }

    public void setOnline(boolean online) {
        this.online = online;
    }

    public TestScopePolicy getTestScopePolicy() {
        return testScopePolicy;
    }

    public void setTestScopePolicy(TestScopePolicy p) {
        this.testScopePolicy = p == null ? TestScopePolicy.DOWNWEIGHT : p;
    }

    public int getHubThreshold() {
        return hubThreshold;
    }

    public void setHubThreshold(int hubThreshold) {
        if (hubThreshold < 1) throw new IllegalArgumentException("threshold must be at least 1");
        this.hubThreshold = hubThreshold;
    }

    public boolean isUseUserMavenRepository() {
        return useUserMavenRepository;
    }

    public void setUseUserMavenRepository(boolean use) {
        this.useUserMavenRepository = use;
    }

    public synchronized void addRepository(Path p) {
        if (p != null && !extraRepositories.contains(p)) extraRepositories.add(p);
    }

    public synchronized List<Path> getRepositories() {
        return List.copyOf(extraRepositories);
    }

    /** An immutable snapshot of the current preferences, for one analysis run. */
    public synchronized AnalysisConfig toAnalysisConfig() {
        AnalysisConfig.Builder b = AnalysisConfig.builder()
                .online(online)
                .testScopePolicy(testScopePolicy)
                .hubThreshold(hubThreshold);
        if (useUserMavenRepository) b.addRepository(userMavenRepository());
        for (Path p : extraRepositories) b.addRepository(p);
        return b.build();
    }

    /** ~/.m2/repository */
    public static Path userMavenRepository() {
        return Path.of(System.getProperty("user.home", "."), ".m2", "repository");
    }
}

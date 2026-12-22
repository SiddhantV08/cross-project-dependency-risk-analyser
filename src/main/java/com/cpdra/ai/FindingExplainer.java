package com.cpdra.ai;

import com.cpdra.analysis.RiskReport;
import com.cpdra.model.Project;
import com.cpdra.risk.RiskFinding;
import com.cpdra.util.Hashing;
import com.cpdra.util.HttpTransport;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * "Explain this finding": a plain-English explanation and a workaround, from an {@link AiProvider}
 * (Claude, Google Gemini, Ollama, ... or the built-in explainer that needs no AI at all).
 *
 * <p>Privacy: before anything is sent, the names of the user's own projects are replaced by neutral labels
 * ("internal-module-1"). Only public facts go out: library coordinates, versions, CVE ids, the rule and
 * the finding text. The exact text sent is available via {@link #prompt} so the UI can show it.
 * Answers are cached on disk by a hash of provider + model + prompt, so the same question is never sent twice.
 */
public final class FindingExplainer {

    public static final String API_URL = ClaudeProvider.API_URL;
    public static final String MODEL = ClaudeProvider.MODEL;

    static final String SYSTEM = String.join("\n",
            "You help software developers understand findings from a dependency risk analyser for Java/Maven projects.",
            "Explain the finding you are given for a developer who is not a security expert.",
            "Answer in plain text (no Markdown, no headings with #), at most about 250 words, in exactly these parts:",
            "WHAT IT MEANS: one or two sentences.",
            "WHY IT MATTERS: the realistic impact, without exaggerating; say if it is only a build-hygiene issue.",
            "HOW TO FIX: the concrete step (for example the version to upgrade to, or which dependency to cut).",
            "IF YOU CANNOT FIX IT YET: a short-term workaround or mitigation, or say that none is sensible.",
            "Only state facts you are confident about. If you are unsure about a CVE detail, say so instead of guessing.",
            "Project names such as internal-module-1 are anonymised on purpose; refer to them as they are written.");

    /** @param source who answered, e.g. "Google Gemini (gemini-flash-latest)" */
    public record Explanation(String text, String source, boolean cached) {
        /** Kept for older callers. */
        public String model() { return source; }
    }

    private final AiProvider provider;
    private final Path cacheDir;

    /** @param cacheDir where answers are cached (null = no cache) */
    public FindingExplainer(AiProvider provider, Path cacheDir) {
        this.provider = provider;
        this.cacheDir = cacheDir;
    }

    /** Claude with the given credentials (null = not signed in). */
    public FindingExplainer(HttpTransport http, AiCredentials credentials, Path cacheDir) {
        this(new ClaudeProvider(http, credentials), cacheDir);
    }

    public AiProvider getProvider() { return provider; }

    /** The exact user message that would be sent for this finding (already anonymised). */
    public static String prompt(RiskFinding f, RiskReport report) {
        Map<String, String> labels = labels(report);
        StringBuilder t = new StringBuilder();
        t.append("Rule: ").append(f.getRuleName()).append('\n');
        t.append("Severity: ").append(f.getSeverity()).append('\n');
        if (f.getProjectKey() != null) t.append("Project: ").append(anonymise(f.getProjectKey(), labels)).append('\n');
        if (f.getLibraryKey() != null) {
            t.append("Library: ").append(anonymise(f.getLibraryKey(), labels))
             .append(f.getVersion() == null ? "" : " " + f.getVersion()).append('\n');
        }
        if (f.getCveId() != null) t.append("Vulnerability id: ").append(f.getCveId()).append('\n');
        if (f.getScope() != null) t.append("Scope: ").append(f.getScope()).append('\n');
        if (!f.getEvidencePath().isEmpty()) {
            List<String> path = new ArrayList<>();
            for (String p : f.getEvidencePath()) path.add(anonymise(p, labels));
            t.append("Dependency path: ").append(String.join(" -> ", path)).append('\n');
        }
        t.append("Problem: ").append(anonymise(f.getProblem(), labels)).append('\n');
        if (f.getFix() != null) t.append("Suggested fix from the tool: ").append(anonymise(f.getFix(), labels)).append('\n');
        if (f.getFixVersion() != null) t.append("First fixed version known to the tool: ").append(f.getFixVersion()).append('\n');
        return t.toString();
    }

    /** Explains a finding; throws IOException with a message meant for the user. */
    public Explanation explain(RiskFinding finding, RiskReport report) throws IOException {
        if (provider instanceof BuiltInExplainer builtIn) {
            return new Explanation(builtIn.explain(finding), provider.name(), false);
        }
        String prompt = prompt(finding, report);
        Path cached = cacheDir == null ? null
                : cacheDir.resolve(Hashing.sha256Hex(provider.cacheId() + "\n" + SYSTEM + "\n" + prompt, 40) + ".txt");
        if (cached != null && Files.isRegularFile(cached)) {
            return new Explanation(Files.readString(cached, StandardCharsets.UTF_8), provider.name(), true);
        }
        String answer = provider.complete(SYSTEM, prompt);
        if (cached != null) {
            Files.createDirectories(cached.getParent());
            Files.writeString(cached, answer, StandardCharsets.UTF_8);
        }
        return new Explanation(answer, provider.name(), false);
    }

    /** Internal project keys and names -> internal-module-1, -2, ... (longest first, so keys win over names). */
    static Map<String, String> labels(RiskReport report) {
        Map<String, String> labels = new LinkedHashMap<>();
        int i = 1;
        for (Project p : report.getWorkspace().getProjects()) {
            String label = "internal-module-" + i++;
            labels.putIfAbsent(p.getKey(), label);
            labels.putIfAbsent(p.getName(), label);
            labels.putIfAbsent(p.getArtifactId(), label);
            if (p.getGroupId() != null && p.getGroupId().contains(".")) labels.putIfAbsent(p.getGroupId(), "internal-group");
        }
        Map<String, String> sorted = new LinkedHashMap<>();
        labels.entrySet().stream().filter(e -> e.getKey() != null && e.getKey().length() >= 3)
                .sorted(Comparator.comparingInt((Map.Entry<String, String> e) -> e.getKey().length()).reversed())
                .forEach(e -> sorted.put(e.getKey(), e.getValue()));
        return sorted;
    }

    static String anonymise(String text, Map<String, String> labels) {
        if (text == null) return null;
        String out = text;
        // whole words only: a project called "core" must not turn log4j-core into log4j-internal-module-1
        for (Map.Entry<String, String> e : labels.entrySet()) {
            out = out.replaceAll("(?<![\\w.-])" + java.util.regex.Pattern.quote(e.getKey()) + "(?![\\w-]|\\.\\w)",
                    java.util.regex.Matcher.quoteReplacement(e.getValue()));
        }
        return out;
    }
}

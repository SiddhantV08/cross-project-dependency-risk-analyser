package com.cpdra.ai;

import com.cpdra.analysis.RiskReport;
import com.cpdra.model.Project;
import com.cpdra.risk.RiskFinding;
import com.cpdra.util.Hashing;
import com.cpdra.util.HttpTransport;
import com.cpdra.util.Json;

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
 * Optional AI help (off unless the user asks): explains one finding in plain English and suggests a
 * workaround, using Claude through the Messages API.
 *
 * <p>Privacy: before anything is sent, the names of the user's own projects are replaced by neutral labels
 * ("internal-module-1"). Only public facts go out: library coordinates, versions, CVE ids, the rule and
 * the finding text. The exact text sent is available via {@link #prompt} so the UI can show it.
 *
 * <p>Plain JDK: the request is built with the project's own JSON writer and sent over java.net.http
 * (the official Java SDK would add dependencies, which this course project does not allow).
 * Answers are cached on disk by a hash of model + prompt, so the same finding is never paid for twice.
 */
public final class FindingExplainer {

    public static final String API_URL = "https://api.anthropic.com/v1/messages";
    public static final String MODEL = "claude-opus-5-5";
    static final String API_VERSION = "2026-10-21";
    static final String FALLBACK_BETA = "server-side-fallback-2026-07-01";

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

    public record Explanation(String text, String model, boolean cached) {
    }

    private final HttpTransport http;
    private final AiCredentials credentials;
    private final Path cacheDir;

    /** @param cacheDir where answers are cached (null = no cache) */
    public FindingExplainer(HttpTransport http, AiCredentials credentials, Path cacheDir) {
        this.http = http;
        this.credentials = credentials;
        this.cacheDir = cacheDir;
    }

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
        String prompt = prompt(finding, report);
        Path cached = cacheDir == null ? null : cacheDir.resolve(Hashing.sha256Hex(MODEL + "\n" + SYSTEM + "\n" + prompt, 40) + ".txt");
        if (cached != null && Files.isRegularFile(cached)) {
            return new Explanation(Files.readString(cached, StandardCharsets.UTF_8), MODEL, true);
        }
        if (credentials == null) throw new IOException("Not signed in to the Claude API. " + AiCredentials.HOW_TO);

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", MODEL);
        body.put("max_tokens", 16000);
        body.put("output_config", Json.map("effort", "medium"));
        body.put("fallbacks", "default");   // if a safety classifier declines, the API retries on a fallback model
        body.put("system", SYSTEM);
        body.put("messages", List.of(Json.map("role", "user", "content", prompt)));

        Map<String, String> headers = new LinkedHashMap<>(credentials.headers());
        headers.put("anthropic-version", API_VERSION);
        headers.put("anthropic-beta", FALLBACK_BETA);
        HttpTransport.Response response = http.post(API_URL, headers, Json.writeCompact(body));
        String raw = response.body() == null ? "" : new String(response.body(), StandardCharsets.UTF_8);
        if (response.status() != 200) throw new IOException(errorMessage(response.status(), raw));

        Map<String, Object> json;
        try {
            json = Json.parseObject(raw);
        } catch (RuntimeException e) {
            throw new IOException("Unexpected answer from the Claude API");
        }
        String stop = Json.str(json, "stop_reason");
        if ("refusal".equals(stop)) {
            throw new IOException("Claude declined to explain this finding. Use the tool's own fix advice instead.");
        }
        StringBuilder text = new StringBuilder();
        for (Object block : Json.arr(json, "content")) {
            if ("text".equals(Json.str(block, "type"))) text.append(Json.str(block, "text"));   // skip thinking/fallback blocks
        }
        if (text.length() == 0) throw new IOException("The Claude API returned no text (stop reason: " + stop + ")");
        if ("max_tokens".equals(stop)) text.append("\n[answer was cut off]");
        String answer = text.toString().trim();
        String model = Json.str(json, "model");
        if (cached != null) {
            Files.createDirectories(cached.getParent());
            Files.writeString(cached, answer, StandardCharsets.UTF_8);
        }
        return new Explanation(answer, model == null ? MODEL : model, false);
    }

    static String errorMessage(int status, String raw) {
        String apiMessage = null;
        try {
            apiMessage = Json.str(Json.obj(Json.parseObject(raw), "error"), "message");
        } catch (RuntimeException ignored) {
            // not JSON: fall back to the status code
        }
        String hint = switch (status) {
            case 401 -> "The Claude API did not accept the credentials (expired sign-in or wrong key). " + AiCredentials.HOW_TO;
            case 403 -> "This account may not use the Claude API with this model.";
            case 429 -> "Too many requests right now (rate limit). Try again in a minute.";
            case 529, 503 -> "The Claude API is busy. Try again in a minute.";
            default -> "The Claude API answered with HTTP " + status + ".";
        };
        return apiMessage == null || status == 401 ? hint : hint + " (" + apiMessage + ")";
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

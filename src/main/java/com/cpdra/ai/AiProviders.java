package com.cpdra.ai;

import com.cpdra.util.HttpTransport;
import com.cpdra.util.Json;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;

/**
 * Picks the AI service (Factory). "auto" takes the first one that is set up on this computer:
 * <ol>
 *   <li>Claude, if signed in (ANTHROPIC_API_KEY, ANTHROPIC_AUTH_TOKEN or ant auth login) - paid, best answers;</li>
 *   <li>Google Gemini, if GEMINI_API_KEY is set - free key from aistudio.google.com;</li>
 *   <li>any OpenAI-compatible service, if CPDRA_AI_URL is set (Groq, OpenRouter, ...), key in CPDRA_AI_KEY;</li>
 *   <li>Ollama, if it runs on this computer - free and private, nothing leaves the machine;</li>
 *   <li>otherwise the built-in explanation, which needs nothing and always works.</li>
 * </ol>
 * Keys are read from the environment (or typed into the window for one session) and are never written to disk.
 */
public final class AiProviders {

    public static final List<String> NAMES = List.of("auto", "builtin", "gemini", "ollama", "claude", "custom");

    public static final String SETUP_HELP = String.join("\n",
            "Explain works without any setup (built-in explanation). For AI answers, pick one:",
            "  Free, online:   create a free Google Gemini key at https://aistudio.google.com/apikey,",
            "                  then set GEMINI_API_KEY (or paste it in the window under \"AI settings\").",
            "  Free, private:  install Ollama (https://ollama.com), run: ollama pull qwen2.5-coder:7b",
            "  Paid, best:     ant auth login, or set ANTHROPIC_API_KEY (Claude).",
            "  Other:          CPDRA_AI_URL (+ CPDRA_AI_KEY, CPDRA_AI_MODEL) for any OpenAI-compatible service.");

    private AiProviders() {
    }

    /** The provider for a name from {@link #NAMES}; "auto" or null means the first one that is set up. */
    public static AiProvider choose(String requested, HttpTransport http, Function<String, String> env, String sessionGeminiKey) {
        String which = requested == null ? "auto" : requested.toLowerCase(Locale.ROOT);
        String model = blank(env.apply("CPDRA_AI_MODEL"));
        String geminiKey = sessionGeminiKey != null && !sessionGeminiKey.isBlank() ? sessionGeminiKey.trim()
                : blank(env.apply("GEMINI_API_KEY"));
        switch (which) {
            case "builtin": return new BuiltInExplainer();
            case "claude": return new ClaudeProvider(http, AiCredentials.resolve());
            case "gemini": return OpenAiCompatibleProvider.gemini(http, geminiKey, model);
            case "ollama": return OpenAiCompatibleProvider.ollama(http, model != null ? model : ollamaModel(http));
            case "custom": return custom(http, env, model);
            case "auto": break;
            default: throw new IllegalArgumentException("unknown AI provider \"" + requested + "\"; use one of " + NAMES);
        }
        AiCredentials claude = AiCredentials.resolve();
        if (claude != null) return new ClaudeProvider(http, claude);
        if (geminiKey != null) return OpenAiCompatibleProvider.gemini(http, geminiKey, model);
        if (blank(env.apply("CPDRA_AI_URL")) != null) return custom(http, env, model);
        String local = ollamaModel(http);
        if (local != null) return OpenAiCompatibleProvider.ollama(http, model != null ? model : local);
        return new BuiltInExplainer();
    }

    private static AiProvider custom(HttpTransport http, Function<String, String> env, String model) {
        String url = blank(env.apply("CPDRA_AI_URL"));
        if (url == null || !(url.startsWith("https://") || url.startsWith("http://localhost") || url.startsWith("http://127.0.0.1"))) {
            throw new IllegalArgumentException("set CPDRA_AI_URL to an https:// chat-completions URL");
        }
        return new OpenAiCompatibleProvider(http, "AI service at " + java.net.URI.create(url).getHost(), url,
                blank(env.apply("CPDRA_AI_KEY")), model == null ? "default" : model, "Check CPDRA_AI_KEY.");
    }

    /** The first model of a running local Ollama, or null if it does not run (or has no model). */
    static String ollamaModel(HttpTransport http) {
        try {
            Map<String, Object> tags = Json.parseObject(new String(http.get("http://localhost:11434/api/tags"), StandardCharsets.UTF_8));
            for (Object m : Json.arr(tags, "models")) {
                String name = Json.str(m, "name");
                if (name != null && !name.contains("embed")) return name;
            }
        } catch (Exception e) {
            // not installed or not running
        }
        return null;
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}

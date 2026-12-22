package com.cpdra.ai;

import com.cpdra.util.HttpTransport;
import com.cpdra.util.Json;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Claude through the Messages API over plain java.net.http (paid; best answers). */
public final class ClaudeProvider implements AiProvider {

    public static final String API_URL = "https://api.anthropic.com/v1/messages";
    public static final String MODEL = "claude-opus-5-5";
    static final String API_VERSION = "2026-10-21";
    static final String FALLBACK_BETA = "server-side-fallback-2026-07-01";

    private final HttpTransport http;
    private final AiCredentials credentials;

    public ClaudeProvider(HttpTransport http, AiCredentials credentials) {
        this.http = http;
        this.credentials = credentials;
    }

    @Override public String name() { return "Claude (" + MODEL + ")"; }
    @Override public String destination() { return "api.anthropic.com"; }
    @Override public String cacheId() { return MODEL; }

    @Override
    public String complete(String system, String prompt) throws IOException {
        if (credentials == null) throw new IOException("Not signed in to the Claude API. " + AiCredentials.HOW_TO);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", MODEL);
        body.put("max_tokens", 16000);
        body.put("output_config", Json.map("effort", "medium"));
        body.put("fallbacks", "default");   // if a safety classifier declines, the API retries on a fallback model
        body.put("system", system);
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
        return text.toString().trim();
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
}

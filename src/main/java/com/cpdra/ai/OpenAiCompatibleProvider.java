package com.cpdra.ai;

import com.cpdra.util.HttpTransport;
import com.cpdra.util.Json;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Any service that speaks the widely copied "chat completions" format: Google Gemini (free key), Groq,
 * OpenRouter, and a local Ollama (no key). One class, because only the URL, key and model differ.
 */
public final class OpenAiCompatibleProvider implements AiProvider {

    public static final String GEMINI_URL = "https://generativelanguage.googleapis.com/v1beta/openai/chat/completions";
    public static final String GEMINI_MODEL = "gemini-flash-latest";
    public static final String OLLAMA_URL = "http://localhost:11434/v1/chat/completions";

    private final HttpTransport http;
    private final String label;
    private final String url;
    private final String apiKey;    // null for a local model
    private final String model;
    private final String keyHint;   // what to tell the user when the key is refused

    public OpenAiCompatibleProvider(HttpTransport http, String label, String url, String apiKey, String model, String keyHint) {
        this.http = http;
        this.label = label;
        this.url = url;
        this.apiKey = apiKey;
        this.model = model;
        this.keyHint = keyHint;
    }

    public static OpenAiCompatibleProvider gemini(HttpTransport http, String key, String model) {
        return new OpenAiCompatibleProvider(http, "Google Gemini", GEMINI_URL, key, model == null ? GEMINI_MODEL : model,
                "Create a free key at https://aistudio.google.com/apikey and set GEMINI_API_KEY.");
    }

    public static OpenAiCompatibleProvider ollama(HttpTransport http, String model) {
        return new OpenAiCompatibleProvider(http, "Ollama on this computer", OLLAMA_URL, null, model,
                "Start Ollama (https://ollama.com) and download a model, e.g. ollama pull qwen2.5-coder:7b.");
    }

    @Override public String name() { return label + " (" + model + ")"; }
    @Override public String cacheId() { return url + "|" + model; }

    @Override
    public String destination() {
        String host = URI.create(url).getHost();
        return "localhost".equals(host) || "127.0.0.1".equals(host) ? null : host;
    }

    @Override
    public String complete(String system, String prompt) throws IOException {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", model);
        body.put("messages", List.of(Json.map("role", "system", "content", system),
                Json.map("role", "user", "content", prompt)));
        Map<String, String> headers = new LinkedHashMap<>();
        if (apiKey != null) headers.put("Authorization", "Bearer " + apiKey);

        HttpTransport.Response response;
        try {
            response = http.post(url, headers, Json.writeCompact(body));
        } catch (IOException e) {
            throw new IOException(label + " could not be reached. " + keyHint);
        }
        String raw = response.body() == null ? "" : new String(response.body(), StandardCharsets.UTF_8);
        if (response.status() != 200) throw new IOException(errorMessage(response.status(), raw));
        try {
            Map<String, Object> json = Json.parseObject(raw);
            List<Object> choices = Json.arr(json, "choices");
            if (choices.isEmpty()) throw new IOException(label + " returned no answer.");
            String text = Json.str(Json.obj(choices.get(0), "message"), "content");
            if (text == null || text.isBlank()) throw new IOException(label + " returned an empty answer.");
            if ("length".equals(Json.str(choices.get(0), "finish_reason"))) text += "\n[answer was cut off]";
            return text.trim();
        } catch (RuntimeException e) {
            throw new IOException("Unexpected answer from " + label);
        }
    }

    String errorMessage(int status, String raw) {
        String apiMessage = null;
        try {
            Object error = Json.parseObject(raw).get("error");
            apiMessage = error instanceof Map ? Json.str(error, "message") : String.valueOf(error);
        } catch (RuntimeException ignored) {
            // not JSON
        }
        String hint = switch (status) {
            case 400 -> label + " rejected the request.";
            case 401, 403 -> label + " did not accept the key. " + keyHint;
            case 404 -> label + " does not know the model \"" + model + "\". Set CPDRA_AI_MODEL to another model.";
            case 429 -> label + ": free limit reached for now. Wait a minute, or use the built-in explanation.";
            case 500, 502, 503 -> label + " is busy. Try again in a minute.";
            default -> label + " answered with HTTP " + status + ".";
        };
        if (apiMessage != null && apiMessage.length() > 200) apiMessage = apiMessage.substring(0, 200) + "...";
        return apiMessage == null || status == 401 || status == 403 ? hint : hint + " (" + apiMessage + ")";
    }
}

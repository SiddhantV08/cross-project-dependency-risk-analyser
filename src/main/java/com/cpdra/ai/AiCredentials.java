package com.cpdra.ai;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * How we authenticate to the Claude API, in this order:
 * <ol>
 *   <li>ANTHROPIC_API_KEY  (sent as x-api-key)</li>
 *   <li>ANTHROPIC_AUTH_TOKEN (sent as Authorization: Bearer)</li>
 *   <li>the browser sign-in of Anthropic's "ant" CLI (ant auth login): a short-lived access token from
 *       {@code ant auth print-credentials --access-token}</li>
 * </ol>
 * Credentials are only ever sent to api.anthropic.com and are never written to disk or logs.
 */
public record AiCredentials(String headerName, String headerValue, String description) {

    public static final String HOW_TO = "Sign in with Anthropic's CLI (run: ant auth login), or set the "
            + "ANTHROPIC_API_KEY environment variable, then try again. API usage is billed to that Claude Console account.";

    public Map<String, String> headers() {
        return Map.of(headerName, headerValue);
    }

    /** Finds credentials, or returns null (show {@link #HOW_TO}). */
    public static AiCredentials resolve() {
        String key = System.getenv("ANTHROPIC_API_KEY");
        if (key != null && !key.isBlank()) return new AiCredentials("x-api-key", key.trim(), "ANTHROPIC_API_KEY");
        String token = System.getenv("ANTHROPIC_AUTH_TOKEN");
        if (token != null && !token.isBlank()) {
            return new AiCredentials("Authorization", "Bearer " + token.trim(), "ANTHROPIC_AUTH_TOKEN");
        }
        String signIn = antAccessToken();
        return signIn == null ? null : new AiCredentials("Authorization", "Bearer " + signIn, "ant auth login");
    }

    /** The ant CLI's current access token, or null (not installed, not signed in, or not Anthropic's ant). */
    static String antAccessToken() {
        try {
            Process p = new ProcessBuilder("ant", "auth", "print-credentials", "--access-token")
                    .redirectError(ProcessBuilder.Redirect.DISCARD).start();
            String line;
            try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
                line = r.readLine();
            }
            if (!p.waitFor(15, TimeUnit.SECONDS)) {
                p.destroyForcibly();
                return null;
            }
            // a token is one line without spaces; anything else (e.g. Apache Ant's output) is not one
            if (p.exitValue() != 0 || line == null || line.isBlank() || line.trim().contains(" ")) return null;
            return line.trim();
        } catch (Exception e) {
            return null;
        }
    }
}

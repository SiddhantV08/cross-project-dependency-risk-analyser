package com.cpdra;

import com.cpdra.ai.AiCredentials;
import com.cpdra.ai.AiProvider;
import com.cpdra.ai.AiProviders;
import com.cpdra.ai.BuiltInExplainer;
import com.cpdra.ai.FindingExplainer;
import com.cpdra.ai.OpenAiCompatibleProvider;
import com.cpdra.analysis.RiskAnalyzer;
import com.cpdra.analysis.RiskReport;
import com.cpdra.config.AnalysisConfig;
import com.cpdra.risk.RiskFinding;
import com.cpdra.util.HttpTransport;
import com.cpdra.util.Json;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** The free / local / built-in explanation sources. Fakes only: never the network. */
class AiProvidersTest {

    /** Plays Gemini or Ollama: records requests, answers in the chat-completions format. */
    static final class FakeChat implements HttpTransport {
        final List<String> urls = new ArrayList<>();
        final List<Map<String, Object>> bodies = new ArrayList<>();
        final List<Map<String, String>> headers = new ArrayList<>();
        String ollamaTags;          // null = Ollama not running
        int status = 200;

        @Override
        public byte[] get(String url) throws IOException {
            if (url.endsWith("/api/tags") && ollamaTags != null) return ollamaTags.getBytes(StandardCharsets.UTF_8);
            throw new IOException("connection refused");
        }

        @Override
        public byte[] postJson(String url, String json) throws IOException {
            throw new IOException("not expected");
        }

        @Override
        public Response post(String url, Map<String, String> h, String json) {
            urls.add(url);
            bodies.add(Json.parseObject(json));
            headers.add(h);
            String answer = status == 200
                    ? "{\"choices\":[{\"message\":{\"role\":\"assistant\",\"content\":\"WHAT IT MEANS: Log4Shell.\"},\"finish_reason\":\"stop\"}]}"
                    : "{\"error\":{\"message\":\"Resource has been exhausted\"}}";
            return new Response(status, answer.getBytes(StandardCharsets.UTF_8));
        }
    }

    private static RiskReport sample3() {
        return RiskAnalyzer.withDefaultRules(AnalysisConfig.builder().monteCarloTrials(0).build())
                .analyzeFolder(Path.of("samples", "sample3-vulnerable-hospital"));
    }

    private static RiskFinding log4shell(RiskReport r) {
        return r.getFindings().stream().filter(f -> "CVE-2021-44228".equals(f.getCveId())).findFirst().orElseThrow();
    }

    @Test
    void builtInExplanationWorksForEveryFindingWithoutNetwork() throws Exception {
        RiskReport r = sample3();
        FindingExplainer ex = new FindingExplainer(new BuiltInExplainer(), null);
        for (RiskFinding f : r.getFindings()) {
            String text = ex.explain(f, r).text();
            assertTrue(text.startsWith("WHAT IT MEANS:") && text.contains("HOW TO FIX:"), text);
        }
        String text = ex.explain(log4shell(r), r).text();
        assertTrue(text.contains("CVE-2021-44228") && text.contains("2.15.0"), text);
        RiskReport loops = RiskAnalyzer.withDefaultRules(AnalysisConfig.builder().monteCarloTrials(0).build())
                .analyzeFolder(Path.of("samples", "sample2-circular-banking"));
        RiskFinding cycle = loops.getFindings().stream().filter(f -> "circular-dependency".equals(f.getRuleId())).findFirst().orElseThrow();
        assertTrue(ex.explain(cycle, loops).text().contains("loop"));
    }

    @Test
    void geminiGetsAStandardRequestWithTheKeyAndAnonymisedText(@TempDir Path cache) throws Exception {
        RiskReport r = sample3();
        FakeChat api = new FakeChat();
        AiProvider gemini = OpenAiCompatibleProvider.gemini(api, "free-key", null);
        assertEquals("generativelanguage.googleapis.com", gemini.destination());
        FindingExplainer.Explanation e = new FindingExplainer(gemini, cache).explain(log4shell(r), r);
        assertEquals("WHAT IT MEANS: Log4Shell.", e.text());
        assertEquals(OpenAiCompatibleProvider.GEMINI_URL, api.urls.get(0));
        assertEquals("Bearer free-key", api.headers.get(0).get("Authorization"));
        Map<String, Object> body = api.bodies.get(0);
        assertEquals(OpenAiCompatibleProvider.GEMINI_MODEL, body.get("model"));
        String sent = Json.writeCompact(body);
        assertFalse(sent.contains("org.medicare") || sent.contains("Patient Service"), "project names must not be sent");
        assertTrue(sent.contains("CVE-2021-44228"));

        assertTrue(new FindingExplainer(gemini, cache).explain(log4shell(r), r).cached(), "second time from the cache");
        assertEquals(1, api.bodies.size());
    }

    @Test
    void ollamaIsLocalAndUsesNoKey() throws Exception {
        RiskReport r = sample3();
        FakeChat api = new FakeChat();
        api.ollamaTags = "{\"models\":[{\"name\":\"nomic-embed-text:latest\"},{\"name\":\"qwen2.5-coder:7b\"}]}";
        AiProvider p = AiProviders.choose("ollama", api, k -> null, null);
        assertNull(p.destination(), "nothing leaves the computer");
        assertTrue(p.name().contains("qwen2.5-coder:7b"), "embedding models are skipped: " + p.name());
        new FindingExplainer(p, null).explain(log4shell(r), r);
        assertEquals(OpenAiCompatibleProvider.OLLAMA_URL, api.urls.get(0));
        assertNull(api.headers.get(0).get("Authorization"));
    }

    @Test
    void automaticChoiceFallsBackStepByStep() {
        Assumptions.assumeTrue(AiCredentials.resolve() == null, "Claude credentials on this machine would win");
        FakeChat api = new FakeChat();
        assertInstanceOf(BuiltInExplainer.class, AiProviders.choose("auto", api, k -> null, null), "nothing set up");

        api.ollamaTags = "{\"models\":[{\"name\":\"llama3.2:3b\"}]}";
        assertTrue(AiProviders.choose("auto", api, k -> null, null).name().startsWith("Ollama"));

        Map<String, String> env = new HashMap<>();
        env.put("GEMINI_API_KEY", "k");
        assertTrue(AiProviders.choose("auto", api, env::get, null).name().startsWith("Google Gemini"), "a key beats local");
        assertTrue(AiProviders.choose(null, api, k -> null, "typed-in-window").name().startsWith("Google Gemini"));
        assertThrows(IllegalArgumentException.class, () -> AiProviders.choose("chatgpt", api, k -> null, null));
    }

    @Test
    void freeLimitAndBadKeyGiveUsefulMessages() {
        RiskReport r = sample3();
        FakeChat api = new FakeChat();
        api.status = 429;
        IOException e = assertThrows(IOException.class,
                () -> new FindingExplainer(OpenAiCompatibleProvider.gemini(api, "k", null), null).explain(log4shell(r), r));
        assertTrue(e.getMessage().contains("free limit"), e.getMessage());
        api.status = 401;
        e = assertThrows(IOException.class,
                () -> new FindingExplainer(OpenAiCompatibleProvider.gemini(api, "k", null), null).explain(log4shell(r), r));
        assertTrue(e.getMessage().contains("aistudio.google.com"), e.getMessage());
        e = assertThrows(IOException.class, () -> new FindingExplainer(
                OpenAiCompatibleProvider.ollama(HttpTransport.OFFLINE, "x"), null).explain(log4shell(r), r));
        assertTrue(e.getMessage().contains("ollama.com"), e.getMessage());
    }

    @Test
    void customServicesMustUseHttps() {
        assertThrows(IllegalArgumentException.class,
                () -> AiProviders.choose("custom", new FakeChat(), Map.of("CPDRA_AI_URL", "http://evil.example/v1")::get, null));
        AiProvider ok = AiProviders.choose("custom", new FakeChat(),
                Map.of("CPDRA_AI_URL", "https://api.groq.com/openai/v1/chat/completions")::get, null);
        assertEquals("api.groq.com", ok.destination());
    }
}

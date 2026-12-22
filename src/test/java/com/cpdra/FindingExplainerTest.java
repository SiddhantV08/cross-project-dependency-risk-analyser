package com.cpdra;

import com.cpdra.ai.AiCredentials;
import com.cpdra.ai.FindingExplainer;
import com.cpdra.analysis.RiskAnalyzer;
import com.cpdra.analysis.RiskReport;
import com.cpdra.config.AnalysisConfig;
import com.cpdra.risk.RiskFinding;
import com.cpdra.util.HttpTransport;
import com.cpdra.util.Json;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** The optional AI explanation: request shape, privacy, caching and error handling, against a fake API. */
class FindingExplainerTest {

    private static final AiCredentials KEY = new AiCredentials("x-api-key", "test-key", "test");

    /** Plays the Messages API: records requests, returns a canned answer. */
    static final class FakeApi implements HttpTransport {
        final List<Map<String, Object>> bodies = new ArrayList<>();
        final List<Map<String, String>> headers = new ArrayList<>();
        int status = 200;
        String answer = "{\"model\":\"claude-opus-5-5\",\"stop_reason\":\"end_turn\",\"content\":["
                + "{\"type\":\"thinking\",\"thinking\":\"\"},"
                + "{\"type\":\"text\",\"text\":\"WHAT IT MEANS: log4j 2.14.1 has Log4Shell.\"}]}";

        @Override
        public byte[] get(String url) throws IOException {
            throw new IOException("not expected");
        }

        @Override
        public byte[] postJson(String url, String json) throws IOException {
            throw new IOException("not expected");
        }

        @Override
        public Response post(String url, Map<String, String> h, String json) {
            assertEquals(FindingExplainer.API_URL, url);
            bodies.add(Json.parseObject(json));
            headers.add(h);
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
    void projectNamesNeverLeaveTheMachine() {
        RiskReport r = sample3();
        for (RiskFinding f : r.getFindings()) {
            String p = FindingExplainer.prompt(f, r);
            assertFalse(p.contains("medicare"), p);
            assertFalse(p.contains("patient-service") || p.contains("Patient Service"), p);
        }
        String p = FindingExplainer.prompt(log4shell(r), r);
        assertTrue(p.contains("org.apache.logging.log4j:log4j-core 2.14.1"), "public library names stay: " + p);
        assertTrue(p.contains("internal-module-"), p);
    }

    @Test
    void sendsAWellFormedRequestAndCachesTheAnswer(@TempDir Path cache) throws Exception {
        RiskReport r = sample3();
        FakeApi api = new FakeApi();
        FindingExplainer ex = new FindingExplainer(api, KEY, cache);
        FindingExplainer.Explanation e = ex.explain(log4shell(r), r);
        assertEquals("WHAT IT MEANS: log4j 2.14.1 has Log4Shell.", e.text(), "only text blocks, not thinking");
        assertFalse(e.cached());

        Map<String, Object> body = api.bodies.get(0);
        assertEquals("claude-opus-5-5", body.get("model"));
        assertEquals("default", body.get("fallbacks"));
        assertNotNull(body.get("system"));
        assertEquals("test-key", api.headers.get(0).get("x-api-key"));
        assertEquals("server-side-fallback-2026-07-01", api.headers.get(0).get("anthropic-beta"));
        assertNotNull(api.headers.get(0).get("anthropic-version"));

        FindingExplainer.Explanation again = new FindingExplainer(api, null, cache).explain(log4shell(r), r);
        assertTrue(again.cached());
        assertEquals(1, api.bodies.size(), "second time comes from the cache, no credentials needed");
    }

    @Test
    void errorsAreExplainedToTheUser() {
        RiskReport r = sample3();
        FakeApi api = new FakeApi();
        api.status = 401;
        api.answer = "{\"type\":\"error\",\"error\":{\"type\":\"authentication_error\",\"message\":\"invalid x-api-key\"}}";
        IOException e = assertThrows(IOException.class, () -> new FindingExplainer(api, KEY, null).explain(log4shell(r), r));
        assertTrue(e.getMessage().contains("ant auth login"), e.getMessage());

        api.status = 429;
        api.answer = "{\"error\":{\"message\":\"slow down\"}}";
        e = assertThrows(IOException.class, () -> new FindingExplainer(api, KEY, null).explain(log4shell(r), r));
        assertTrue(e.getMessage().contains("rate limit") && e.getMessage().contains("slow down"), e.getMessage());

        api.status = 200;
        api.answer = "{\"stop_reason\":\"refusal\",\"content\":[]}";
        e = assertThrows(IOException.class, () -> new FindingExplainer(api, KEY, null).explain(log4shell(r), r));
        assertTrue(e.getMessage().contains("declined"));

        IOException noKey = assertThrows(IOException.class,
                () -> new FindingExplainer(new FakeApi(), null, null).explain(log4shell(r), r));
        assertTrue(noKey.getMessage().contains("ANTHROPIC_API_KEY"));
    }

    @Test
    void shortProjectNamesDoNotMangleLibraryNames() throws Exception {
        java.lang.reflect.Method m = FindingExplainer.class.getDeclaredMethod("anonymise", String.class, Map.class);
        m.setAccessible(true);
        Object out = m.invoke(null, "core uses log4j-core and org.acme.core:core-api; core.", Map.of("core", "internal-module-1"));
        assertEquals("internal-module-1 uses log4j-core and org.acme.core:core-api; internal-module-1.", out);
    }

    @Test
    void cliExplainsAFindingByNumber(@TempDir Path cache) {
        FakeApi api = new FakeApi();
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        int code = new com.cpdra.cli.CliRunner(new java.io.PrintStream(out, true),
                new java.io.PrintStream(new java.io.ByteArrayOutputStream(), true)).withTransport(api)
                .run(new String[]{"--cli", "samples/sample3-vulnerable-hospital", "--trials", "0", "--no-m2",
                        "--explain", "999"});
        assertEquals(com.cpdra.cli.CliRunner.ERROR, code, "no finding 999");
        assertTrue(api.bodies.isEmpty());
    }
}

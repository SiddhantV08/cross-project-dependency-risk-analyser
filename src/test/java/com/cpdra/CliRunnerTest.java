package com.cpdra;

import com.cpdra.cli.CliRunner;
import com.cpdra.util.Json;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Exit codes and report files of the headless mode. */
class CliRunnerTest {

    @TempDir
    Path tmp;

    private final ByteArrayOutputStream out = new ByteArrayOutputStream();
    private final ByteArrayOutputStream err = new ByteArrayOutputStream();

    private int run(String... args) {
        return new CliRunner(new PrintStream(out, true, StandardCharsets.UTF_8), new PrintStream(err, true, StandardCharsets.UTF_8))
                .run(args);
    }

    private static String sample(String name) {
        return Path.of("samples", name).toString();
    }

    @Test
    void healthySampleExitsZeroEvenWithFailOn() {
        assertEquals(0, run("--cli", sample("sample1-healthy-shop"), "--no-m2", "--fail-on", "LOW", "--trials", "0"));
    }

    @Test
    void failOnReturnsOne() {
        assertEquals(1, run("--cli", sample("sample3-vulnerable-hospital"), "--no-m2", "--fail-on", "CRITICAL", "--trials", "0"));
        assertTrue(out.toString().contains("FAIL"));
    }

    @Test
    void noFailOnMeansZero() {
        assertEquals(0, run("--cli", sample("sample3-vulnerable-hospital"), "--no-m2", "--quiet", "--trials", "0"));
    }

    @Test
    void usageErrorsReturnTwo() {
        assertEquals(2, run("--cli"));
        assertEquals(2, run("--cli", sample("sample1-healthy-shop"), "--bogus"));
        assertEquals(2, run("--cli", sample("sample1-healthy-shop"), "--fail-on", "SCARY"));
        assertEquals(2, run("--cli", tmp.resolve("does-not-exist").toString()));
        assertEquals(0, run("--help"));
    }

    @Test
    void writesEveryReportFormat() throws Exception {
        Path html = tmp.resolve("r.html");
        Path csv = tmp.resolve("r.csv");
        Path json = tmp.resolve("r.json");
        Path sarif = tmp.resolve("r.sarif");
        Path sbom = tmp.resolve("bom.cdx.json");
        int code = run("--cli", sample("sample3-vulnerable-hospital"), "--no-m2", "--trials", "0", "--out", html.toString(),
                "--out", csv.toString(), "--json", json.toString(), "--sarif", sarif.toString(), "--sbom", sbom.toString());
        assertEquals(0, code, err.toString());
        assertTrue(Files.readString(html).contains("<html"));
        assertTrue(Files.readAllLines(csv).size() > 10);

        Map<String, Object> report = Json.parseObject(Files.readString(json));
        assertEquals("cpdra-report/2", report.get("schema"));
        assertEquals(4, ((List<?>) report.get("projects")).size());

        Map<String, Object> s = Json.parseObject(Files.readString(sarif));
        assertEquals("2.1.0", s.get("version"));
        Map<?, ?> run = (Map<?, ?>) ((List<?>) s.get("runs")).get(0);
        List<?> results = (List<?>) run.get("results");
        assertTrue(results.size() >= 10);
        String sarifText = Files.readString(sarif);
        assertTrue(sarifText.contains("patient-service/pom.xml"), "results point at the pom");

        Map<String, Object> bom = Json.parseObject(Files.readString(sbom));
        assertEquals("CycloneDX", bom.get("bomFormat"));
        assertTrue(Files.readString(sbom).contains("pkg:maven/org.apache.logging.log4j/log4j-core@2.14.1"));
        assertTrue(Files.readString(sbom).contains("CVE-2021-44228"));
    }

    @Test
    void csvCellsCannotInjectFormulas() throws Exception {
        assertEquals("\"'=1+1\"", com.cpdra.export.CsvExporter.cell("=1+1"));
        assertEquals("\"a,b\"", com.cpdra.export.CsvExporter.cell("a,b"));
    }
}

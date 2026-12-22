package com.cpdra;

import com.cpdra.analysis.RiskAnalyzer;
import com.cpdra.analysis.RiskReport;
import com.cpdra.config.AnalysisConfig;
import com.cpdra.export.PdfExporter;
import com.cpdra.export.ReportExporter;
import com.cpdra.util.PdfDocument;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.awt.Color;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.Inflater;

import static org.junit.jupiter.api.Assertions.*;

/** The hand-written PDF writer and the PDF report. */
class PdfExportTest {

    private static String latin1(byte[] b) {
        return new String(b, StandardCharsets.ISO_8859_1);
    }

    /** Every xref entry must point exactly at "n 0 obj"; otherwise PDF readers have to repair the file. */
    private static void assertValidStructure(byte[] pdf) {
        String s = latin1(pdf);
        assertTrue(s.startsWith("%PDF-1.4\n"));
        assertTrue(s.endsWith("%%EOF\n"));
        int startxref = Integer.parseInt(s.substring(s.lastIndexOf("startxref\n") + 10, s.lastIndexOf("\n%%EOF")).trim());
        assertTrue(s.startsWith("xref\n", startxref), "startxref points at the xref table");
        String[] lines = s.substring(startxref).split("\n");
        int count = Integer.parseInt(lines[1].split(" ")[1]);
        for (int i = 1; i < count; i++) {
            int offset = Integer.parseInt(lines[2 + i].substring(0, 10));
            assertTrue(s.startsWith(i + " 0 obj\n", offset), "object " + i + " at its xref offset");
        }
    }

    /** All page content streams, decompressed. */
    private static String contentText(byte[] pdf) throws Exception {
        String s = latin1(pdf);
        StringBuilder all = new StringBuilder();
        Matcher m = Pattern.compile("<< /Length (\\d+) /Filter /FlateDecode >>\nstream\n").matcher(s);
        while (m.find()) {
            int len = Integer.parseInt(m.group(1));
            byte[] data = java.util.Arrays.copyOfRange(pdf, m.end(), m.end() + len);
            Inflater inf = new Inflater();
            inf.setInput(data);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            while (!inf.finished()) out.write(buf, 0, inf.inflate(buf));
            all.append(latin1(out.toByteArray()));
        }
        return all.toString();
    }

    @Test
    void writesAValidFileWithTextShapesAndImages() throws Exception {
        PdfDocument pdf = new PdfDocument("Test (1)");
        pdf.newPage();
        pdf.text(40, 60, "Hello (world) \\ café → done", 12, true, Color.BLACK);
        pdf.rect(40, 80, 100, 20, Color.RED);
        pdf.line(40, 120, 200, 120, 1, Color.BLUE);
        java.awt.image.BufferedImage img = new java.awt.image.BufferedImage(3, 2, java.awt.image.BufferedImage.TYPE_INT_RGB);
        pdf.image(img, 40, 140, 30, 20);
        pdf.newPage();
        pdf.text(40, 60, "second page", 10, false, Color.BLACK);
        byte[] bytes = pdf.toBytes();
        assertValidStructure(bytes);
        String s = latin1(bytes);
        assertTrue(s.contains("/Count 2"));
        assertTrue(s.contains("/Subtype /Image /Width 3 /Height 2"));
        assertTrue(s.contains("/Title (Test \\(1\\))"), "parentheses in strings are escaped");
        String content = contentText(bytes);
        assertTrue(content.contains("(Hello \\(world\\) \\\\ café -> done) Tj"), content);
        assertTrue(content.contains("(second page) Tj"));
    }

    @Test
    void wrapsTextToTheColumnWidth() {
        List<String> lines = PdfDocument.wrap("The quick brown fox jumps over the lazy dog again and again", 10, false, 100);
        assertTrue(lines.size() > 2);
        for (String line : lines) assertTrue(PdfDocument.textWidth(line, 10, false) <= 100, line);
        assertEquals("The quick brown fox jumps over the lazy dog again and again", String.join(" ", lines));
        List<String> cut = PdfDocument.wrap("org.apache.logging.log4j:log4j-core-with-a-very-long-name", 10, false, 60);
        for (String line : cut) assertTrue(PdfDocument.textWidth(line, 10, false) <= 60, "long words are cut: " + line);
        assertEquals(556 + 556 + 500 + 556, PdfDocument.textWidth("abcd", 1000, false), 0.01f, "Helvetica widths");
    }

    @Test
    void reportContainsSummaryScoresFixesProblemsAndPictures(@TempDir Path dir) throws Exception {
        RiskReport r = RiskAnalyzer.withDefaultRules(AnalysisConfig.builder().monteCarloTrials(2000).build())
                .analyzeFolder(Path.of("samples", "sample3-vulnerable-hospital"));
        Path file = dir.resolve("report.pdf");
        ReportExporter exporter = ReportExporter.forFile(file);
        assertInstanceOf(PdfExporter.class, exporter);
        assertInstanceOf(PdfExporter.class, ReportExporter.forFormat("pdf"));
        exporter.export(r, file);
        byte[] bytes = Files.readAllBytes(file);
        assertValidStructure(bytes);
        String content = contentText(bytes);
        for (String expected : new String[]{"(Dependency Risk Report) Tj", "(89) Tj", "(HIGH RISK) Tj",
                "(Patient Service) Tj", "Recommended fixes", "(Upgrade log4j-core to 2.17.2) Tj", "CVE-2021-44228",
                "(Dependency map) Tj", "(Dependency structure matrix) Tj", "(Failure simulation) Tj"}) {
            assertTrue(content.contains(expected), "missing: " + expected);
        }
        int pages = Integer.parseInt(latin1(bytes).replaceAll("(?s).*/Count (\\d+).*", "$1"));
        assertTrue(content.contains("(Page 1 of " + pages + ") Tj") && content.contains("(Page " + pages + " of " + pages + ") Tj"));
        assertEquals(3, latin1(bytes).split("/Subtype /Image").length - 1, "map, matrix and simulation chart");
    }

    @Test
    void cliWritesPdf(@TempDir Path dir) {
        Path file = dir.resolve("out.pdf");
        int code = new com.cpdra.cli.CliRunner(new java.io.PrintStream(new ByteArrayOutputStream(), true),
                new java.io.PrintStream(new ByteArrayOutputStream(), true))
                .run(new String[]{"--cli", "samples/sample1-healthy-shop", "--no-m2", "--trials", "0", "--pdf", file.toString()});
        assertEquals(0, code);
        assertTrue(Files.isRegularFile(file));
    }
}

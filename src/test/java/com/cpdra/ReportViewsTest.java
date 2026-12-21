package com.cpdra;

import com.cpdra.analysis.RiskAnalyzer;
import com.cpdra.analysis.RiskReport;
import com.cpdra.config.AnalysisConfig;
import com.cpdra.export.HtmlExporter;
import com.cpdra.export.ImageRenderer;
import com.cpdra.sim.FixPlanner;
import com.cpdra.ui.charts.DsmModel;
import com.cpdra.util.Json;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;

/** Phase 3 views: dependency structure matrix, self-contained HTML report, PNG rendering. */
class ReportViewsTest {

    private static RiskReport analyse(String sample, int trials) {
        return RiskAnalyzer.withDefaultRules(AnalysisConfig.builder().monteCarloTrials(trials).build())
                .analyzeFolder(Path.of("samples", sample));
    }

    @Test
    void dsmShowsLoopsAsBlocksWithMarksAboveTheDiagonal() {
        DsmModel bank = new DsmModel(analyse("sample2-circular-banking", 0));
        assertEquals(5, bank.size());
        assertEquals(2, bank.blocks().size(), "two loops");
        assertEquals(2, bank.marksAboveDiagonal(), "one back edge per loop");
        int loopMarks = 0;
        for (int i = 0; i < bank.size(); i++) {
            for (int j = 0; j < bank.size(); j++) if (bank.mark(i, j) == DsmModel.Mark.LOOP) loopMarks++;
        }
        assertEquals(5, loopMarks, "3 edges in the big loop + 2 in the small one");
    }

    @Test
    void dsmOfALayeredArchitectureIsLowerTriangular() {
        DsmModel erp = new DsmModel(analyse("sample4-college-erp", 0));
        assertEquals(0, erp.marksAboveDiagonal());
        assertTrue(erp.blocks().isEmpty());
        assertEquals("ERP Core", erp.name(0), "the shared core comes first: everybody uses it");
        assertTrue(erp.describe(1, 0).contains("uses ERP Core"));
    }

    @Test
    void htmlReportIsSelfContainedAndCarriesTheData() {
        RiskReport r = analyse("sample2-circular-banking", 2000);
        List<Map<String, Object>> plan = new ArrayList<>();
        for (FixPlanner.FixAction a : new FixPlanner(r).plan(5)) plan.add(a.toMap());
        String html = new HtmlExporter().build(r.withFixPlan(plan));

        assertFalse(html.contains("<script src"), "no external scripts");
        assertFalse(html.contains("<link"), "no external stylesheets");
        Matcher urls = Pattern.compile("https?://[^\"'<>\\s)]+").matcher(html);
        while (urls.find()) assertEquals("http://www.w3.org/2000/svg", urls.group(), "only the SVG namespace name");

        Matcher data = Pattern.compile("<script id=\"data\" type=\"application/json\">(.*?)</script>", Pattern.DOTALL).matcher(html);
        assertTrue(data.find());
        Object parsed = Json.parse(data.group(1).replace("<\\/", "</"));
        assertEquals(56, (int) Json.num(parsed, "overallScore", -1));
        assertEquals(5, Json.obj(parsed, "layout").size(), "graph positions for every project");
        assertFalse(Json.arr(parsed, "fixPlan").isEmpty());
        assertNotNull(Json.obj(parsed, "monteCarlo"));
        assertTrue(html.contains("<noscript>") && html.contains("Accounts"), "readable without JavaScript too");
    }

    @Test
    void htmlCannotBeBrokenOutOfByProjectText(@TempDir Path dir) throws IOException {
        TestFiles.write(dir, "pom.xml", TestFiles.pom("<groupId>g</groupId><artifactId>a</artifactId><version>1</version>"
                + "<name>&lt;/script&gt;&lt;script&gt;alert(1)&lt;/script&gt;</name>"));
        RiskReport r = RiskAnalyzer.withDefaultRules(AnalysisConfig.builder().monteCarloTrials(0).build()).analyzeFolder(dir);
        String html = new HtmlExporter().build(r);
        assertFalse(html.contains("<script>alert(1)"), "names are escaped in the static part and inert in the JSON");
        assertEquals(2, html.split("</script>", -1).length - 1, "only the page's own two script blocks end");
    }

    @Test
    void renderPngWritesGraphLibrariesDsmAndMonteCarlo(@TempDir Path dir) throws IOException {
        List<Path> files = ImageRenderer.render(analyse("sample2-circular-banking", 1000), dir.resolve("bank.png"));
        assertEquals(List.of("bank.png", "bank-libraries.png", "bank-dsm.png", "bank-montecarlo.png"),
                files.stream().map(p -> p.getFileName().toString()).toList());
        for (Path f : files) assertTrue(Files.size(f) > 2000, f + " is a real image");
    }
}

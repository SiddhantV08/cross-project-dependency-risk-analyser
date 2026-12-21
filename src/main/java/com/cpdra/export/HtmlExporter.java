package com.cpdra.export;

import com.cpdra.analysis.ProjectScore;
import com.cpdra.analysis.RiskReport;
import com.cpdra.risk.RiskFinding;
import com.cpdra.ui.charts.DsmModel;
import com.cpdra.ui.graph.ForceLayout;
import com.cpdra.ui.graph.GraphModel;
import com.cpdra.util.Json;

import java.awt.geom.Point2D;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * A self-contained, interactive HTML report: ONE file, no CDN, no network, works when opened from disk.
 *
 * The page is a template (resource report-template.html) with vanilla JavaScript and SVG. This class fills in
 * the same data as the JSON report ({@link ReportJson}) plus two things only Java can compute cheaply: the graph
 * layout (the same deterministic force layout as the app, so the picture matches) and the DSM row order.
 * A &lt;noscript&gt; summary keeps the report readable without JavaScript.
 *
 * Design patterns: Strategy (one of the {@link ReportExporter}s, chosen by the Factory method forFile).
 */
public class HtmlExporter implements ReportExporter {

    private static final String TEMPLATE = "report-template.html";

    @Override
    public String getExtension() {
        return "html";
    }

    @Override
    public String getDescription() {
        return "interactive HTML report";
    }

    @Override
    public void export(RiskReport report, Path file) throws IOException {
        Files.writeString(file, build(report), StandardCharsets.UTF_8);
    }

    public String build(RiskReport report) {
        Map<String, Object> data = new LinkedHashMap<>(ReportJson.toMap(report));
        data.put("layout", layout(report));
        data.put("dsm", dsm(report));
        String json = Json.writeCompact(data)
                // keep the JSON inert inside <script>: no "</script>" or "<!--" can end the block early
                .replace("</", "<\\/").replace("<!--", "<\\!--");
        return template()
                .replace("/*TITLE*/", esc("Dependency risk report: " + report.getSourceName()))
                .replace("/*STATIC*/", staticSummary(report))
                .replace("/*DATA*/", json);
    }

    private static Map<String, Object> layout(RiskReport report) {
        GraphModel model = GraphModel.from(report, false);
        Map<String, Point2D.Double> pos = ForceLayout.layout(model, 42, () -> false);
        Map<String, Object> out = new LinkedHashMap<>();
        for (Map.Entry<String, Point2D.Double> e : pos.entrySet()) {
            out.put(e.getKey(), List.of(Math.round(e.getValue().x * 10) / 10.0, Math.round(e.getValue().y * 10) / 10.0));
        }
        return out;
    }

    private static Map<String, Object> dsm(RiskReport report) {
        DsmModel m = new DsmModel(report);
        List<Object> order = new ArrayList<>();
        for (int i = 0; i < m.size(); i++) order.add(m.key(i));
        List<Object> blocks = new ArrayList<>();
        for (DsmModel.Block b : m.blocks()) blocks.add(List.of(b.start(), b.end()));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("order", order);
        out.put("blocks", blocks);
        return out;
    }

    /** Plain tables for readers without JavaScript (and for search engines / printing). */
    private static String staticSummary(RiskReport report) {
        StringBuilder h = new StringBuilder();
        h.append("<h2>").append(esc(report.getSourceName())).append(": overall ").append(report.getOverallScore())
         .append("/100</h2><table><tr><th>Project</th><th>Score</th><th>Level</th><th>Breakdown</th></tr>");
        for (ProjectScore s : report.getScores()) {
            h.append("<tr><td>").append(esc(s.getProject().getName())).append("</td><td>").append(s.getScore())
             .append("</td><td>").append(s.getLevel()).append("</td><td>").append(esc(s.breakdown())).append("</td></tr>");
        }
        h.append("</table><h2>Findings</h2><ul>");
        for (RiskFinding f : report.getFindings()) h.append("<li>").append(esc(f.toString())).append("</li>");
        return h.append("</ul>").toString();
    }

    private static String template() {
        try (InputStream in = HtmlExporter.class.getResourceAsStream(TEMPLATE)) {
            if (in == null) throw new IllegalStateException("missing resource " + TEMPLATE);
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    static String esc(String s) {
        if (s == null) return "";
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&#39;");
    }
}

package com.cpdra.export;

import com.cpdra.analysis.ProjectScore;
import com.cpdra.analysis.RiskReport;
import com.cpdra.risk.RiskFinding;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** Saves the report as a simple web page (replaced by the interactive report in phase 3). */
public class HtmlExporter implements ReportExporter {

    @Override
    public String getExtension() {
        return "html";
    }

    @Override
    public String getDescription() {
        return "Web page (*.html)";
    }

    @Override
    public void export(RiskReport report, Path file) throws IOException {
        Files.writeString(file, build(report), StandardCharsets.UTF_8);
    }

    public String build(RiskReport report) {
        StringBuilder h = new StringBuilder("<!DOCTYPE html><html><head><meta charset='utf-8'><title>Dependency risk report</title></head><body>");
        h.append("<h1>").append(esc(report.getSourceName())).append(" - overall ").append(report.getOverallScore()).append("/100</h1><table>");
        for (ProjectScore s : report.getScores()) {
            h.append("<tr><td>").append(esc(s.getProject().getName())).append("</td><td>").append(s.getScore())
             .append("</td><td>").append(esc(s.breakdown())).append("</td></tr>");
        }
        h.append("</table><ul>");
        for (RiskFinding f : report.getFindings()) h.append("<li>").append(esc(f.toString())).append("</li>");
        return h.append("</ul></body></html>").toString();
    }

    static String esc(String s) {
        if (s == null) return "";
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&#39;");
    }
}

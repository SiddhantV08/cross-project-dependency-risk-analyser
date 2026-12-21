package com.cpdra.export;

import com.cpdra.analysis.RiskReport;
import com.cpdra.risk.RiskFinding;

import java.io.IOException;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** Saves every finding as one row of a CSV file (opens in Excel). */
public class CsvExporter implements ReportExporter {

    @Override
    public String getExtension() {
        return "csv";
    }

    @Override
    public String getDescription() {
        return "CSV spreadsheet (*.csv)";
    }

    @Override
    public void export(RiskReport report, Path file) throws IOException {
        try (PrintWriter out = new PrintWriter(Files.newBufferedWriter(file, StandardCharsets.UTF_8))) {
            out.println("Severity,Project,Rule,Library,Version,CVE,Scope,Problem,Fix,Fingerprint");
            for (RiskFinding f : report.getFindings()) {
                out.println(String.join(",",
                        cell(f.getSeverity().name()), cell(f.getProjectKey()), cell(f.getRuleName()),
                        cell(f.getLibraryKey()), cell(f.getVersion()), cell(f.getCveId()),
                        cell(f.getScope() == null ? null : f.getScope().label()),
                        cell(f.getProblem()), cell(f.getFix()), cell(f.getFingerprint())));
            }
        }
    }

    /**
     * Wrap in quotes and double any quotes inside, so commas don't break the columns.
     * Cells starting with = + - @ get a leading apostrophe so Excel won't run them as formulas (CSV injection).
     */
    public static String cell(String value) {
        String v = value == null ? "" : value;
        if (!v.isEmpty() && "=+-@".indexOf(v.charAt(0)) >= 0) v = "'" + v;
        return "\"" + v.replace("\"", "\"\"") + "\"";
    }
}

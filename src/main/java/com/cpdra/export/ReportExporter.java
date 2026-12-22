package com.cpdra.export;

import com.cpdra.analysis.RiskReport;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Locale;

/**
 * Saves a report to a file. Each file format is its own class.
 *
 * Design pattern: Factory Method ({@link #forFile} / {@link #forFormat} pick the class),
 * Strategy (callers only see this interface).
 */
public interface ReportExporter {

    /** File extension without the dot, e.g. "csv". */
    String getExtension();

    String getDescription();

    void export(RiskReport report, Path file) throws IOException;

    /**
     * Picks the exporter from the file name:
     * .csv -> CSV, .pdf -> PDF, .sarif / .sarif.json -> SARIF, .cdx.json / bom.json -> CycloneDX SBOM,
     * .json -> JSON report, anything else -> interactive HTML.
     */
    static ReportExporter forFile(Path file) {
        String name = file.getFileName().toString().toLowerCase(Locale.ROOT);
        if (name.endsWith(".csv")) return new CsvExporter();
        if (name.endsWith(".pdf")) return new PdfExporter();
        if (name.endsWith(".sarif") || name.endsWith(".sarif.json")) return new SarifExporter();
        if (name.endsWith(".cdx.json") || name.equals("bom.json") || name.endsWith(".sbom.json")) return new CycloneDxExporter();
        if (name.endsWith(".json")) return new JsonExporter();
        return new HtmlExporter();
    }

    /** By format name: html, pdf, csv, json, sarif, sbom. */
    static ReportExporter forFormat(String format) {
        switch (format.toLowerCase(Locale.ROOT)) {
            case "csv": return new CsvExporter();
            case "json": return new JsonExporter();
            case "sarif": return new SarifExporter();
            case "sbom": case "cyclonedx": return new CycloneDxExporter();
            case "html": return new HtmlExporter();
            case "pdf": return new PdfExporter();
            default: throw new IllegalArgumentException("unknown report format: " + format);
        }
    }
}

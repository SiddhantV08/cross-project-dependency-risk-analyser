package com.cpdra.export;

import com.cpdra.analysis.RiskReport;
import com.cpdra.util.Json;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** The whole report as JSON (schema "cpdra-report/2"); also the input format for --baseline. */
public class JsonExporter implements ReportExporter {

    @Override
    public String getExtension() {
        return "json";
    }

    @Override
    public String getDescription() {
        return "JSON report (*.json)";
    }

    @Override
    public void export(RiskReport report, Path file) throws IOException {
        Files.writeString(file, Json.write(ReportJson.toMap(report)) + "\n", StandardCharsets.UTF_8);
    }
}

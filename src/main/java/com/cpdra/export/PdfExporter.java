package com.cpdra.export;

import com.cpdra.analysis.ProjectScore;
import com.cpdra.analysis.RiskReport;
import com.cpdra.risk.RiskFinding;
import com.cpdra.risk.Severity;
import com.cpdra.sim.FixPlanner;
import com.cpdra.util.PdfDocument;

import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * A printable PDF report (A4): summary, project scores, recommended fixes, every problem with its fix,
 * the dependency map, the matrix and the failure simulation chart. Meant for people who will not run the
 * tool: a manager, a teacher, an audit file.
 *
 * <p>Built on {@link PdfDocument}, so no PDF library is needed. If the report carries no fix plan, a short one
 * is computed here (for workspaces of up to {@value #PLAN_LIMIT_PROJECTS} projects, to keep exports fast).
 */
public class PdfExporter implements ReportExporter {

    static final int PLAN_LIMIT_PROJECTS = 60;
    private static final int MAX_FINDINGS = 300;

    private static final float MARGIN = 42;
    private static final Color INK = new Color(30, 41, 59);
    private static final Color MUTED = new Color(100, 116, 139);
    private static final Color RULE = new Color(203, 213, 225);
    private static final Color ZEBRA = new Color(248, 250, 252);
    private static final Color LOW = new Color(22, 163, 74);
    private static final Color MEDIUM = new Color(217, 119, 6);
    private static final Color HIGH = new Color(220, 38, 38);
    private static final Color CRITICAL = new Color(127, 29, 29);

    @Override public String getExtension() { return "pdf"; }
    @Override public String getDescription() { return "PDF report (printable)"; }

    @Override
    public void export(RiskReport report, Path file) throws IOException {
        Files.write(file, render(report));
    }

    /** The PDF file content. */
    public byte[] render(RiskReport report) {
        Layout l = new Layout(new PdfDocument("Dependency risk report - " + report.getSourceName()), report.getSourceName());
        cover(l, report);
        summary(l, report);
        projects(l, report);
        fixes(l, report);
        problems(l, report);
        pictures(l, report);
        gatesAndWarnings(l, report);
        method(l);
        l.footers();
        return l.pdf.toBytes();
    }

    // ------------------------------------------------------------------ sections

    private static void cover(Layout l, RiskReport r) {
        PdfDocument pdf = l.pdf;
        pdf.newPage();
        pdf.rect(0, 0, pdf.getWidth(), 96, INK);
        pdf.text(MARGIN, 46, "Dependency Risk Report", 24, true, Color.WHITE);
        pdf.text(MARGIN, 72, r.getSourceName() + "   ·   " + r.getScores().size() + " project(s)   ·   "
                + r.getCreatedAt().format(DateTimeFormatter.ofPattern("d MMMM yyyy, HH:mm")), 11, false, new Color(203, 213, 225));
        l.y = 124;
    }

    private static void summary(Layout l, RiskReport r) {
        PdfDocument pdf = l.pdf;
        int score = r.getOverallScore();
        Color c = scoreColor(score);
        pdf.rect(MARGIN, l.y, 128, 74, c);
        String s = String.valueOf(score);
        pdf.text(MARGIN + 64 - PdfDocument.textWidth(s, 34, true) / 2, l.y + 42, s, 34, true, Color.WHITE);
        String level = level(score) + " RISK";
        pdf.text(MARGIN + 64 - PdfDocument.textWidth(level, 10, true) / 2, l.y + 62, level, 10, true, Color.WHITE);

        float x = MARGIN + 146;
        Map<Severity, Integer> counts = r.countBySeverity();
        Severity[] order = {Severity.CRITICAL, Severity.HIGH, Severity.MEDIUM, Severity.LOW};
        for (Severity sev : order) {
            pdf.rect(x, l.y, 82, 34, light(of(sev)));
            pdf.rect(x, l.y, 4, 34, of(sev));
            pdf.text(x + 12, l.y + 22, String.valueOf(counts.get(sev)), 16, true, INK);
            pdf.text(x + 40, l.y + 21, sev.name().charAt(0) + sev.name().substring(1).toLowerCase(), 9, false, INK);
            x += 88;
        }
        List<String> lines = PdfDocument.wrap(verdict(r), 10.5f, false, l.contentWidth() - 146);
        float ty = l.y + 52;
        for (String line : lines.subList(0, Math.min(2, lines.size()))) {
            pdf.text(MARGIN + 146, ty, line, 10.5f, false, INK);
            ty += 14;
        }
        l.y += 92;
        l.paragraph("Overall score from 0 (no risk) to 100. LOW is below 25, MEDIUM 25 to 49, HIGH 50 and above. "
                + "Vulnerability data: " + r.getVulnerabilitySource() + ".", 9, MUTED);
    }

    private static void projects(Layout l, RiskReport r) {
        l.heading("Projects, worst first");
        l.paragraph("Score = own problems + risk inherited from the projects and libraries it uses + a bonus for "
                + "projects that many others depend on. \"Affected if it fails\" counts the projects that depend on it.", 9, MUTED);
        Table t = new Table(l, new String[]{"Project", "Score", "Level", "Own", "Inherited", "Criticality", "Affected if it fails"},
                new float[]{0.34f, 0.09f, 0.11f, 0.09f, 0.11f, 0.12f, 0.14f});
        for (ProjectScore s : r.getScores()) {
            t.row(new String[]{s.getProject().getName(), String.valueOf(s.getScore()), s.getLevel().name(),
                    String.valueOf(Math.round(s.getOwnRisk())), String.valueOf(Math.round(s.getInheritedRisk())),
                    "+" + Math.round(s.getCriticalityBonus()), String.valueOf(s.getAffectedProjects())},
                    1, scoreColor(s.getScore()));
        }
        l.y += 10;
    }

    private static void fixes(Layout l, RiskReport r) {
        List<String[]> rows = new ArrayList<>();
        if (!r.getFixPlan().isEmpty()) {
            for (Map<String, Object> m : r.getFixPlan()) {
                rows.add(new String[]{String.valueOf(m.get("action")), String.valueOf(m.get("overallAfter")),
                        String.valueOf(m.get("findingsResolved")), effort(((Number) m.get("effort")).doubleValue())});
            }
        } else if (r.getScores().size() <= PLAN_LIMIT_PROJECTS && !r.getFindings().isEmpty()) {
            for (FixPlanner.FixAction a : new FixPlanner(r).plan(10)) {
                rows.add(new String[]{a.command().describe(), String.valueOf(a.delta().getOverallAfter()),
                        String.valueOf(a.delta().getResolved().size()), effort(a.effort())});
            }
        }
        if (rows.isEmpty()) return;
        l.heading("Recommended fixes, best first");
        l.paragraph("Each fix was simulated: the score is what the overall score becomes if only this fix is made "
                + "(current score: " + r.getOverallScore() + "). Ranked by risk removed per unit of work.", 9, MUTED);
        Table t = new Table(l, new String[]{"#", "Fix", "Score after", "Problems fixed", "Work"},
                new float[]{0.06f, 0.52f, 0.13f, 0.15f, 0.14f});
        int n = 1;
        for (String[] row : rows) {
            t.row(new String[]{String.valueOf(n++), row[0], row[1], row[2], row[3]}, -1, null);
        }
        l.y += 10;
    }

    private static void problems(Layout l, RiskReport r) {
        l.heading("Problems found (" + r.getFindings().size() + ")");
        if (r.getFindings().isEmpty()) {
            l.paragraph("No problems were found.", 10, INK);
            return;
        }
        Table t = new Table(l, new String[]{"Severity", "Project", "Problem", "How to fix"},
                new float[]{0.12f, 0.17f, 0.42f, 0.29f});
        int shown = 0;
        for (RiskFinding f : r.getFindings()) {
            if (shown++ == MAX_FINDINGS) {
                l.paragraph("... and " + (r.getFindings().size() - MAX_FINDINGS) + " more (see the HTML or CSV report).", 9, MUTED);
                break;
            }
            ProjectScore s = f.getProjectKey() == null ? null : r.getScoreFor(f.getProjectKey());
            t.row(new String[]{f.getSeverity().name(), s == null ? "(several)" : s.getProject().getName(),
                    f.getProblem(), f.getFix() == null ? "" : f.getFix()}, 0, of(f.getSeverity()));
        }
        l.y += 10;
    }

    private static void pictures(Layout l, RiskReport r) {
        if (r.getScores().isEmpty()) return;
        picture(l, "Dependency map", "An arrow from A to B means A uses B. Red arrows are loops. Colours show each "
                + "project's risk level." + (r.getScores().size() > 30 ? " With " + r.getScores().size()
                + " projects the map is crowded; the matrix below is easier to read at this size." : ""), ImageRenderer.graph(r, false, 760, 470, null, 2));
        picture(l, "Dependency structure matrix", "Row uses column. Marks above the diagonal are loops; the "
                + "diagonal shows each project's own risk level.", ImageRenderer.dsm(r, 0, 0, null, 2));
        if (r.getMonteCarlo() != null) {
            picture(l, "Failure simulation", "Thousands of random failure scenarios: how many projects usually go down, "
                    + "and which projects do the most damage when they fail.", ImageRenderer.monteCarlo(r, 900, 500, 2));
        }
    }

    private static void picture(Layout l, String title, String caption, BufferedImage img) {
        float w = l.contentWidth();
        float h = w * img.getHeight() / img.getWidth();
        float maxH = l.pdf.getHeight() - 2 * MARGIN - 80;
        if (h > maxH) {
            w = w * maxH / h;
            h = maxH;
        }
        l.ensure(h + 60);
        l.heading(title);
        l.paragraph(caption, 9, MUTED);
        l.pdf.image(img, MARGIN, l.y, w, h);
        l.pdf.line(MARGIN, l.y, MARGIN + w, l.y, 0.5f, RULE);
        l.y += h + 16;
    }

    private static void gatesAndWarnings(Layout l, RiskReport r) {
        if (!r.getPolicyGates().isEmpty()) {
            l.heading("Policy gates");
            Table t = new Table(l, new String[]{"Result", "Gate", "Details"}, new float[]{0.12f, 0.38f, 0.50f});
            for (Map<String, Object> g : r.getPolicyGates()) {
                boolean passed = Boolean.TRUE.equals(g.get("passed"));
                t.row(new String[]{passed ? "PASS" : "FAIL", String.valueOf(g.get("gate")), String.valueOf(g.get("detail"))},
                        0, passed ? LOW : HIGH);
            }
            l.y += 10;
        }
        if (!r.getWarnings().isEmpty()) {
            l.heading("Notes from the analysis (" + r.getWarnings().size() + ")");
            l.paragraph("Files that could not be read or checked. They are not risks by themselves, but results for "
                    + "those parts may be incomplete.", 9, MUTED);
            int n = 0;
            for (String w : r.getWarnings()) {
                if (n++ == 40) {
                    l.paragraph("... and " + (r.getWarnings().size() - 40) + " more.", 9, MUTED);
                    break;
                }
                l.paragraph("· " + w, 8.5f, INK);
            }
        }
    }

    private static void method(Layout l) {
        l.heading("How to read this report");
        l.paragraph("Severity: CRITICAL and HIGH problems should be fixed soon (for example known security holes "
                + "in libraries); MEDIUM within weeks; LOW is housekeeping. A project's score combines its own "
                + "problems, part of the risk of everything it depends on (halved at every step), and how many other "
                + "projects depend on it. The overall score blends the worst project with the average, so one "
                + "disaster cannot hide among many healthy projects. The recommended fixes were simulated by "
                + "re-running the full analysis on a changed copy; no files were modified.", 9.5f, INK);
    }

    // ------------------------------------------------------------------ text helpers

    private static String verdict(RiskReport r) {
        if (r.getFindings().isEmpty()) return "No problems found. Nothing needs to be done.";
        Map<Severity, Integer> c = r.countBySeverity();
        int urgent = c.get(Severity.CRITICAL) + c.get(Severity.HIGH);
        ProjectScore worst = r.getScores().get(0);
        if (urgent == 0) return "Only minor problems were found; fix them when the projects are next changed.";
        return urgent + " serious problem(s) should be fixed soon. The most exposed project is "
                + worst.getProject().getName() + " (" + worst.getScore() + "/100).";
    }

    private static String effort(double e) {
        return e <= 1 ? "Small" : e < 3 ? "Medium" : "Large";
    }

    private static String level(int score) {
        return score >= 50 ? "HIGH" : score >= 25 ? "MEDIUM" : "LOW";
    }

    private static Color scoreColor(int score) {
        return score >= 50 ? HIGH : score >= 25 ? MEDIUM : LOW;
    }

    private static Color of(Severity s) {
        switch (s) {
            case CRITICAL: return CRITICAL;
            case HIGH: return HIGH;
            case MEDIUM: return MEDIUM;
            default: return LOW;
        }
    }

    private static Color light(Color c) {
        return new Color((c.getRed() + 6 * 255) / 7, (c.getGreen() + 6 * 255) / 7, (c.getBlue() + 6 * 255) / 7);
    }

    // ------------------------------------------------------------------ page flow

    /** A cursor that moves down the page and starts a new page when the next block does not fit. */
    private static final class Layout {
        final PdfDocument pdf;
        final String source;
        float y;

        Layout(PdfDocument pdf, String source) {
            this.pdf = pdf;
            this.source = source;
        }

        float contentWidth() {
            return pdf.getWidth() - 2 * MARGIN;
        }

        float bottom() {
            return pdf.getHeight() - MARGIN - 18;
        }

        void ensure(float height) {
            if (y + height > bottom()) {
                pdf.newPage();
                y = MARGIN;
            }
        }

        void heading(String text) {
            ensure(110);   // keep a heading together with the first lines below it
            y += 8;
            pdf.text(MARGIN, y + 12, text, 14, true, INK);
            y += 20;
            pdf.line(MARGIN, y, MARGIN + contentWidth(), y, 0.8f, RULE);
            y += 10;
        }

        void paragraph(String text, float size, Color color) {
            List<String> lines = PdfDocument.wrap(text, size, false, contentWidth());
            if (lines.size() <= 12) ensure(lines.size() * (size + 4));   // short paragraphs are never split
            for (String line : lines) {
                ensure(size + 4);
                pdf.text(MARGIN, y + size, line, size, false, color);
                y += size + 4;
            }
            y += 6;
        }

        void footers() {
            int n = pdf.getPageCount();
            for (int i = 0; i < n; i++) {
                pdf.setPage(i);
                float fy = pdf.getHeight() - MARGIN + 10;
                pdf.line(MARGIN, fy - 12, pdf.getWidth() - MARGIN, fy - 12, 0.5f, RULE);
                pdf.text(MARGIN, fy, "Cross-Project Dependency Risk Analyser  ·  " + source, 8, false, MUTED);
                String page = "Page " + (i + 1) + " of " + n;
                pdf.text(pdf.getWidth() - MARGIN - PdfDocument.textWidth(page, 8, false), fy, page, 8, false, MUTED);
            }
        }
    }

    /** A table whose rows wrap their text and repeat the header row on every new page. */
    private static final class Table {
        private static final float SIZE = 8.5f;
        private static final float LINE = 11f;
        private static final float PAD = 4f;
        final Layout l;
        final String[] headers;
        final float[] widths;
        int rows;

        Table(Layout l, String[] headers, float[] fractions) {
            this.l = l;
            this.headers = headers;
            this.widths = new float[fractions.length];
            for (int i = 0; i < fractions.length; i++) widths[i] = fractions[i] * l.contentWidth();
            l.ensure(LINE * 3 + 2 * PAD);
            header();
        }

        private void header() {
            List<List<String>> wrapped = new ArrayList<>();
            int lines = 1;
            for (int i = 0; i < headers.length; i++) {
                List<String> w = PdfDocument.wrap(headers[i], SIZE, true, widths[i] - 2 * PAD);
                wrapped.add(w);
                lines = Math.max(lines, w.size());
            }
            float h = lines * LINE + 2 * PAD;
            l.pdf.rect(MARGIN, l.y, l.contentWidth(), h, INK);
            float x = MARGIN;
            for (int i = 0; i < headers.length; i++) {
                float ty = l.y + PAD + SIZE;
                for (String line : wrapped.get(i)) {
                    l.pdf.text(x + PAD, ty, line, SIZE, true, Color.WHITE);
                    ty += LINE;
                }
                x += widths[i];
            }
            l.y += h;
        }

        /**
         * @param colourColumn column drawn as a coloured label (-1 = none)
         * @param colour       its colour
         */
        void row(String[] cells, int colourColumn, Color colour) {
            List<List<String>> wrapped = new ArrayList<>();
            int lines = 1;
            for (int i = 0; i < cells.length; i++) {
                boolean bold = i == colourColumn;
                List<String> w = PdfDocument.wrap(cells[i], SIZE, bold, widths[i] - 2 * PAD);
                wrapped.add(w);
                lines = Math.max(lines, w.size());
            }
            float h = lines * LINE + 2 * PAD;
            if (l.y + h > l.bottom()) {
                l.pdf.newPage();
                l.y = MARGIN;
                header();
            }
            if (rows++ % 2 == 1) l.pdf.rect(MARGIN, l.y, l.contentWidth(), h, ZEBRA);
            float x = MARGIN;
            for (int i = 0; i < cells.length; i++) {
                List<String> w = wrapped.get(i);
                if (i == colourColumn && colour != null) {
                    float lw = PdfDocument.textWidth(cells[i], SIZE, true) + 2 * PAD;
                    l.pdf.rect(x + PAD - 2, l.y + PAD - 1, Math.min(lw, widths[i] - PAD), LINE + 1, colour);
                    l.pdf.text(x + PAD + 1, l.y + PAD + SIZE, w.get(0), SIZE, true, Color.WHITE);
                } else {
                    float ty = l.y + PAD + SIZE;
                    for (String line : w) {
                        l.pdf.text(x + PAD, ty, line, SIZE, false, INK);
                        ty += LINE;
                    }
                }
                x += widths[i];
            }
            l.y += h;
            l.pdf.line(MARGIN, l.y, MARGIN + l.contentWidth(), l.y, 0.4f, RULE);
        }
    }
}

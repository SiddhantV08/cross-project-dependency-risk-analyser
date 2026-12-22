package com.cpdra.ui;

import com.cpdra.analysis.ProjectScore;
import com.cpdra.analysis.RiskReport;
import com.cpdra.risk.Severity;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JEditorPane;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.FlowLayout;
import java.awt.Font;
import java.util.Map;

/**
 * Plain-English help for people who have never heard of dependency graphs: the "Start here" tab, a short
 * banner above every other tab ("what am I looking at, what should I do here"), and a one-line verdict
 * after each analysis. All texts are fixed strings, kept in one place so they are easy to improve.
 */
final class UiHelp {

    /** Text for one tab: a title, what it shows, and what to do with it. */
    record Tab(String what, String todo, String tooltip) {
    }

    static final Tab PROJECTS = new Tab(
            "Every project that was found, with its risk score from 0 (safe) to 100 (urgent). Worst first.",
            "Click a project to see, below the table, why it got its score and which problems it has.",
            "The list of projects and their risk scores");
    static final Tab GRAPH = new Tab(
            "A map of which project uses which. An arrow A → B means \"A needs B to work\". "
                    + "Red arrows are loops (projects that need each other), which should not exist.",
            "Click a project: orange shows what breaks if it breaks; blue shows what it relies on. "
                    + "Scroll to zoom, drag to move. \"Animate blast radius\" plays the chain reaction.",
            "A picture of how the projects depend on each other");
    static final Tab PROBLEMS = new Tab(
            "Every problem found, most serious first. CRITICAL and HIGH should be fixed soon; LOW is housekeeping.",
            "Read the \"Fix\" column. Select a problem and press \"Explain\" for a plain-English explanation.",
            "Every problem found, with how to fix it");
    static final Tab MATRIX = new Tab(
            "The same information as the map, as a grid: a mark in row A, column B means A uses B. "
                    + "Coloured blocks are loops. This view stays readable even with hundreds of projects.",
            "Click a cell to see that dependency. Marks above the diagonal point at a loop.",
            "Dependency structure matrix: who uses whom, as a grid");
    static final Tab SIMULATION = new Tab(
            "\"What if some projects break at random?\" The app ran this thousands of times. The chart shows how "
                    + "many projects usually go down, and which projects cause the most damage when they fail.",
            "Projects at the top of the ranking are the ones to protect best (tests, reviews, monitoring).",
            "Monte Carlo simulation of failures spreading");
    static final Tab WHAT_IF = new Tab(
            "A safe practice area: the app pretends fixes were made and recalculates every score. "
                    + "Nothing on disk changes. Undo and Redo work like in a text editor.",
            "Step 1: press \"Find the best fixes\", then \"Try all fixes\" (or try one). Step 2: compare the scores. "
                    + "Step 3: \"Save the changes as patch files\" for a developer to apply.",
            "Simulate fixes and get a ranked fix plan");
    static final Tab EXTRA = new Tab(
            "Checks that do not change the score: libraries with newer versions, licenses that may be a legal "
                    + "problem (GPL), and projects that change together in git. Also your policy file results.",
            "Use it as a to-do list for maintenance. Tick \"Online\" for up-to-date version information.",
            "Outdated libraries, licenses, git coupling, policy gates");
    static final Tab WARNINGS = new Tab(
            "Things the app could not read or check, for example a broken pom.xml file. Nothing here is a risk "
                    + "by itself, but it means the results may be incomplete.",
            "If many libraries \"could not be checked\", tick \"Online\" and analyse again.",
            "Files that could not be read and other notes");

    private UiHelp() {
    }

    /** Wraps a tab's content with its explanation banner. */
    static JPanel explained(Tab help, Component content) {
        JPanel panel = new JPanel(new BorderLayout());
        JLabel banner = new JLabel("<html><b>What you see:</b>&nbsp; " + help.what()
                + "<br><b>What to do:</b>&nbsp; " + help.todo() + "</html>");
        banner.setFont(banner.getFont().deriveFont(Font.PLAIN, 13f));
        banner.setOpaque(true);
        banner.setBackground(new Color(0xEEF4FB));
        banner.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(0, 0, 1, 0, new Color(0xC8D6E8)),
                BorderFactory.createEmptyBorder(6, 10, 6, 10)));
        panel.add(banner, BorderLayout.NORTH);
        panel.add(content, BorderLayout.CENTER);
        return panel;
    }

    /** One sentence after an analysis: how bad, and what to do first. */
    static String verdict(RiskReport report) {
        if (report.getScores().isEmpty()) {
            return "No projects were found. Choose a folder that contains pom.xml (or package.json / build.gradle) files.";
        }
        Map<Severity, Integer> c = report.countBySeverity();
        int urgent = c.get(Severity.CRITICAL) + c.get(Severity.HIGH);
        ProjectScore worst = report.getScores().get(0);
        String level = report.getOverallScore() >= 50 ? "HIGH risk" : report.getOverallScore() >= 25 ? "MEDIUM risk" : "LOW risk";
        if (report.getFindings().isEmpty()) return "LOW risk: no problems found. Nothing to do.";
        if (urgent == 0) {
            return level + ": only minor problems. See \"All problems\" when you have time.";
        }
        return level + ": " + urgent + " serious problem(s). Worst project: " + worst.getProject().getName()
                + " (" + worst.getScore() + "/100). Go to \"Fix it\" and press \"Find the best fixes\".";
    }

    /** The "Start here" tab: what the app is for, in three steps, without jargon. */
    static Component startHere(Runnable trySample) {
        JEditorPane text = new JEditorPane("text/html", START_HTML);
        text.setEditable(false);
        text.setBorder(BorderFactory.createEmptyBorder(12, 18, 12, 18));
        JButton tryIt = new JButton("Try it now with the example hospital system");
        tryIt.addActionListener(e -> trySample.run());
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.LEFT, 18, 8));
        buttons.add(tryIt);
        JPanel panel = new JPanel(new BorderLayout());
        panel.add(buttons, BorderLayout.NORTH);
        JScrollPane scroll = new JScrollPane(text);
        panel.add(scroll, BorderLayout.CENTER);
        javax.swing.SwingUtilities.invokeLater(() -> scroll.getVerticalScrollBar().setValue(0));
        return panel;
    }

    static final String START_HTML = """
            <html><body style="font-family: sans-serif; font-size: 12px;">
            <h2>What is this app?</h2>
            <p>Most software is built from many smaller <b>projects</b> that use each other, plus hundreds of
            <b>libraries</b> written by other people. If one of them has a security hole, is out of date, or breaks,
            everything that uses it is in trouble too, and nobody sees that by looking at one project alone.</p>
            <p>This app reads all your projects at once, draws the map of <i>who uses whom</i>, finds the dangerous
            spots, gives every project a <b>risk score from 0 to 100</b>, and tells you what to fix first.</p>

            <h2>How to use it, in 3 steps</h2>
            <ol>
              <li><b>Open your projects</b>: "Open folder or zip..." (a folder with pom.xml files),
                  "Open GitHub link..." (paste a repository address), or pick an example and press "Load sample".</li>
              <li><b>Read the result</b>: the dark bar at the top gives the score and one sentence on what to do.
                  "Projects" lists the projects, worst first; "All problems" lists every problem with its fix.</li>
              <li><b>Fix it</b>: in "Fix it", press "Find the best fixes", then "Try all fixes". The app tries each
                  fix for you and shows how much the score drops. "Save the changes as patch files" writes them as
                  files for a developer. Your own files are never changed.</li>
            </ol>

            <h2>What the scores mean</h2>
            <table cellpadding="4">
              <tr><td bgcolor="#16a34a"><font color="white">&nbsp;0-24 LOW&nbsp;</font></td><td>fine; maybe some housekeeping</td></tr>
              <tr><td bgcolor="#f59e0b"><font color="white">&nbsp;25-49 MEDIUM&nbsp;</font></td><td>should be fixed in the next weeks</td></tr>
              <tr><td bgcolor="#dc2626"><font color="white">&nbsp;50-100 HIGH&nbsp;</font></td><td>fix soon: known security holes or fragile structure</td></tr>
            </table>
            <p>A project's score also includes part of the risk of the projects it uses: if you depend on something
            dangerous, you are in danger too.</p>

            <h2>The problems it looks for</h2>
            <ul>
              <li><b>Vulnerable library</b>: a library with a publicly known security hole (for example "Log4Shell").</li>
              <li><b>Circular dependency</b>: projects that need each other in a loop, so none can be changed alone.</li>
              <li><b>Single point of failure</b>: one project that many others need; if it breaks, they all break.</li>
              <li><b>Version conflict</b>: different projects use different versions of the same library.</li>
              <li><b>Missing or unstable version</b>: the build could silently pick a different version tomorrow.</li>
            </ul>

            <h2>Which tab is for what?</h2>
            <table cellpadding="3">
              <tr><td><b>Projects</b></td><td>scores, worst first, and why</td></tr>
              <tr><td><b>Dependency map</b></td><td>the picture of who uses whom; click a project to see what breaks with it</td></tr>
              <tr><td><b>All problems</b></td><td>every problem with its fix; "Explain" for a plain explanation</td></tr>
              <tr><td><b>Matrix</b></td><td>the same map as a grid, for big systems</td></tr>
              <tr><td><b>Failure simulation</b></td><td>which projects cause the most damage when they fail</td></tr>
              <tr><td><b>Fix it</b></td><td>try fixes safely, get a ranked fix plan, save patches</td></tr>
              <tr><td><b>Extra checks</b></td><td>outdated libraries, risky licenses, your team's policy</td></tr>
              <tr><td><b>Warnings</b></td><td>files that could not be read</td></tr>
            </table>

            <h2>Good to know</h2>
            <ul>
              <li>Everything works <b>offline</b>. Tick "Online" for the newest security and version data.</li>
              <li>The app only <b>reads</b> your files; it never changes them.</li>
              <li><b>Export report...</b> saves a PDF to print or email (or a web page, or a spreadsheet).</li>
              <li>Hover over a tab name or button for a short explanation. Every tab starts with a blue
                  "What you see / What to do" box.</li>
              <li>Want the full story? See docs/BEGINNERS-GUIDE.md (no jargon) and docs/TECHNICAL-GUIDE.md.</li>
            </ul>
            </body></html>
            """;
}

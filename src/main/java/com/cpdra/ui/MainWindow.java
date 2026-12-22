package com.cpdra.ui;

import com.cpdra.analysis.AnalysisListener;
import com.cpdra.analysis.ProjectScore;
import com.cpdra.analysis.RiskLevel;
import com.cpdra.analysis.RiskReport;
import com.cpdra.analysis.RiskAnalyzer;
import com.cpdra.export.ReportExporter;
import com.cpdra.model.Dependency;
import com.cpdra.risk.RiskFinding;
import com.cpdra.risk.Severity;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JFileChooser;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JTabbedPane;
import javax.swing.JTable;
import javax.swing.JTextArea;
import javax.swing.JToolBar;
import javax.swing.ListSelectionModel;
import javax.swing.SwingUtilities;
import javax.swing.SwingWorker;
import javax.swing.filechooser.FileNameExtensionFilter;
import javax.swing.table.DefaultTableCellRenderer;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * The main window. It listens to the analyser and refreshes every tab when a report arrives.
 *
 * Design pattern: Observer (implements AnalysisListener).
 * OOM concepts: inheritance (extends JFrame), interface implementation, composition (has panels and tables).
 */
public class MainWindow extends JFrame implements AnalysisListener {

    private final com.cpdra.analysis.AnalysisListener edtListener = new SwingAnalysisListener(this);

    private final ProjectTableModel projectModel = new ProjectTableModel();
    private final RiskTableModel riskModel = new RiskTableModel();
    private final JTable projectTable = new JTable(projectModel);
    private final JTable riskTable = new JTable(riskModel);
    private final JTextArea detailsArea = new JTextArea();
    private final JTextArea warningsArea = new JTextArea();
    private final GraphPanel graphPanel = new GraphPanel();
    private final DsmPanel dsmPanel = new DsmPanel();
    private final MonteCarloPanel monteCarloPanel = new MonteCarloPanel();
    private final WhatIfPanel whatIfPanel = new WhatIfPanel();
    private final InsightsPanel insightsPanel = new InsightsPanel();
    private final JTabbedPane tabs = new JTabbedPane();
    private final JLabel summaryLabel = new JLabel("Open a folder that contains pom.xml files to begin.");
    /** One plain-English sentence: how bad is it and what to do first. */
    private final JLabel verdictLabel = new JLabel("New here? Read the \"Start here\" tab, or press \"Load sample\" to try it.");
    private final JComboBox<String> sampleBox = new JComboBox<>();
    private final JButton exportButton = new JButton("Export report...");
    { exportButton.setToolTipText("Save the results as an interactive HTML page, CSV (Excel), JSON, SARIF or SBOM"); }

    private RiskReport currentReport;

    public MainWindow() {
        super("Cross-Project Dependency Risk Analyser");
        setDefaultCloseOperation(EXIT_ON_CLOSE);
        setSize(new Dimension(1180, 760));
        setLocationRelativeTo(null);
        // the bundled mock repository lets sample5 resolve transitive dependencies offline
        java.nio.file.Path mock = java.nio.file.Paths.get("samples", "mock-repo");
        if (java.nio.file.Files.isDirectory(mock)) com.cpdra.config.AppSettings.getInstance().addRepository(mock);
        buildLayout();
    }

    private void buildLayout() {
        // Toolbar
        JToolBar bar = new JToolBar();
        bar.setFloatable(false);
        JButton openButton = new JButton("Open folder or zip...");
        openButton.addActionListener(e -> chooseFolder());
        openButton.setToolTipText("Analyse a folder (or a .zip) that contains projects with pom.xml files");
        bar.add(openButton);
        JButton linkButton = new JButton("Open GitHub link...");
        linkButton.addActionListener(e -> openLink());
        linkButton.setToolTipText("Paste a GitHub repository address; it is downloaded and analysed");
        bar.add(linkButton);
        bar.addSeparator();

        bar.add(new JLabel(" Sample: "));
        fillSampleBox();
        sampleBox.setMaximumSize(new Dimension(260, 28));
        bar.add(sampleBox);
        JButton loadSample = new JButton("Load sample");
        loadSample.setToolTipText("Analyse one of the built-in example systems");
        loadSample.addActionListener(e -> {
            Object s = sampleBox.getSelectedItem();
            if (s != null) startAnalysis(findSamplesFolder().resolve(s.toString()));
        });
        bar.add(loadSample);
        bar.addSeparator();

        exportButton.setEnabled(false);
        exportButton.addActionListener(e -> exportReport());
        bar.add(exportButton);
        bar.addSeparator();

        // Network features are opt-in: OSV.dev, CISA KEV, EPSS and Maven Central (cached in ~/.cpdra/cache)
        JCheckBox online = new JCheckBox("Online (OSV.dev, Maven Central)");
        online.setSelected(com.cpdra.config.AppSettings.getInstance().isOnline());
        online.setToolTipText("Look up vulnerabilities on OSV.dev and missing poms on Maven Central. Off = fully offline.");
        online.setToolTipText("Use the internet for the newest security and version data (off = fully offline)");
        online.addActionListener(e -> com.cpdra.config.AppSettings.getInstance().setOnline(online.isSelected()));
        bar.add(online);

        // Summary strip
        JPanel summary = new JPanel(new java.awt.GridLayout(0, 1, 0, 2));
        summary.setBorder(BorderFactory.createEmptyBorder(8, 12, 8, 12));
        summary.setBackground(UiColors.HEADER);
        summaryLabel.setForeground(Color.WHITE);
        summaryLabel.setFont(summaryLabel.getFont().deriveFont(Font.BOLD, 14f));
        summary.add(summaryLabel);
        verdictLabel.setForeground(new Color(0xDDE6F2));
        verdictLabel.setFont(verdictLabel.getFont().deriveFont(Font.PLAIN, 13f));
        summary.add(verdictLabel);

        JPanel top = new JPanel(new BorderLayout());
        top.add(bar, BorderLayout.NORTH);
        top.add(summary, BorderLayout.SOUTH);

        // Projects tab: table on top, details of the selected project below
        setUpTable(projectTable, 6, true);
        projectTable.getSelectionModel().addListSelectionListener(e -> {
            if (e.getValueIsAdjusting()) return;
            ProjectScore row = projectModel.getRow(projectTable.getSelectedRow());
            showDetails(row);
            if (row != null) graphPanel.select(row.getProject().getKey());
        });
        // clicking a node in the graph selects the project in the table (and so shows its details)
        graphPanel.setSelectionListener(key -> {
            for (int i = 0; i < projectModel.getRowCount(); i++) {
                ProjectScore r = projectModel.getRow(i);
                if (r != null && r.getProject().getKey().equals(key)) {
                    projectTable.setRowSelectionInterval(i, i);
                    return;
                }
            }
        });
        detailsArea.setEditable(false);
        detailsArea.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 13));
        detailsArea.setBorder(BorderFactory.createEmptyBorder(8, 8, 8, 8));
        JSplitPane projectsTab = new JSplitPane(JSplitPane.VERTICAL_SPLIT,
                new JScrollPane(projectTable), new JScrollPane(detailsArea));
        projectsTab.setResizeWeight(0.4);

        // Risks tab
        setUpTable(riskTable, 0, false);
        riskTable.getColumnModel().getColumn(0).setMaxWidth(90);
        riskTable.getColumnModel().getColumn(3).setPreferredWidth(420);
        riskTable.getColumnModel().getColumn(4).setPreferredWidth(320);

        warningsArea.setEditable(false);
        warningsArea.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 13));

        // Every tab gets a plain-English banner: what it shows and what to do with it (see UiHelp)
        tabs.addTab("Start here", UiHelp.startHere(() -> {
            sampleBox.setSelectedItem("sample3-vulnerable-hospital");
            startAnalysis(findSamplesFolder().resolve("sample3-vulnerable-hospital"));
        }));
        addExplainedTab("Projects", UiHelp.PROJECTS, projectsTab);
        addExplainedTab("Dependency map", UiHelp.GRAPH, graphPanel);
        addExplainedTab("All problems", UiHelp.PROBLEMS, risksTab());
        addExplainedTab("Matrix", UiHelp.MATRIX, dsmPanel);
        addExplainedTab("Failure simulation", UiHelp.SIMULATION, monteCarloPanel);
        addExplainedTab("Fix it", UiHelp.WHAT_IF, whatIfPanel);
        addExplainedTab("Extra checks", UiHelp.EXTRA, insightsPanel);
        addExplainedTab("Warnings", UiHelp.WARNINGS, new JScrollPane(warningsArea));

        getContentPane().setLayout(new BorderLayout());
        getContentPane().add(top, BorderLayout.NORTH);
        getContentPane().add(tabs, BorderLayout.CENTER);
    }

    /**
     * Native look of the operating system, with fonts of at least 13 pt (the Windows default of 11 pt is hard
     * to read on today's screens). Call once, before the first window is created.
     */
    public static void useNativeLook() {
        try {
            javax.swing.UIManager.setLookAndFeel(javax.swing.UIManager.getSystemLookAndFeelClassName());
        } catch (Exception ignored) {
            return;   // the default look is fine
        }
        boolean segoe = java.util.Arrays.asList(java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment()
                .getAvailableFontFamilyNames()).contains("Segoe UI");
        javax.swing.UIDefaults defaults = javax.swing.UIManager.getLookAndFeelDefaults();
        for (Object key : java.util.Collections.list(defaults.keys())) {
            if (defaults.get(key) instanceof javax.swing.plaf.FontUIResource f) {
                String family = segoe && !f.getFamily().toLowerCase().contains("mono") ? "Segoe UI" : f.getFamily();
                defaults.put(key, new javax.swing.plaf.FontUIResource(family, f.getStyle(), Math.max(13, f.getSize())));
            }
        }
    }

    private void addExplainedTab(String title, UiHelp.Tab help, Component content) {
        tabs.addTab(title, null, UiHelp.explained(help, content), help.tooltip());
    }

    /** Colours a table row by its level/severity column. */
    private void setUpTable(JTable table, int colourColumn, boolean isLevel) {
        table.setRowHeight(26);
        table.setAutoCreateRowSorter(true);
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        table.setDefaultRenderer(Object.class, new DefaultTableCellRenderer() {
            @Override
            public Component getTableCellRendererComponent(JTable t, Object value, boolean selected,
                                                           boolean focus, int row, int column) {
                Component c = super.getTableCellRendererComponent(t, value, selected, focus, row, column);
                if (!selected) {
                    String key = String.valueOf(t.getValueAt(row, colourColumn));
                    Color base = isLevel ? UiColors.of(RiskLevel.valueOf(key)) : UiColors.of(Severity.valueOf(key));
                    c.setBackground(column == colourColumn ? base : UiColors.light(base));
                    c.setForeground(column == colourColumn ? Color.WHITE : Color.BLACK);
                }
                return c;
            }
        });
        table.setDefaultRenderer(Integer.class, table.getDefaultRenderer(Object.class));
    }

    // ---------- actions ----------

    private void chooseFolder() {
        JFileChooser chooser = new JFileChooser(findSamplesFolder().toFile());
        chooser.setFileSelectionMode(JFileChooser.FILES_AND_DIRECTORIES);
        chooser.setFileFilter(new javax.swing.filechooser.FileNameExtensionFilter("Folders and .zip archives", "zip"));
        chooser.setDialogTitle("Choose a folder (or .zip) that contains projects with pom.xml files");
        if (chooser.showOpenDialog(this) != JFileChooser.APPROVE_OPTION) return;
        Path chosen = chooser.getSelectedFile().toPath();
        if (!com.cpdra.util.ZipInput.isZip(chosen)) {
            startAnalysis(chosen);
            return;
        }
        try {
            // extracted copies are deleted when the app exits
            Path dir = com.cpdra.util.ZipInput.extract(chosen);
            Runtime.getRuntime().addShutdownHook(new Thread(() -> com.cpdra.util.ZipInput.deleteQuietly(dir)));
            startAnalysis(dir);
        } catch (java.io.IOException e) {
            javax.swing.JOptionPane.showMessageDialog(this, "Could not read " + chosen.getFileName() + ":\n"
                    + e.getMessage(), "Open zip", javax.swing.JOptionPane.ERROR_MESSAGE);
        }
    }

    /** Asks for a GitHub (or https .zip) link, downloads it in the background, then analyses it. */
    private void openLink() {
        String link = javax.swing.JOptionPane.showInputDialog(this,
                "GitHub repository link, e.g. https://github.com/owner/repo\n"
                        + "(or .../tree/branch/folder, or an https link to a .zip)", "Open GitHub link",
                javax.swing.JOptionPane.QUESTION_MESSAGE);
        if (link == null || link.isBlank()) return;
        com.cpdra.util.RepoDownloader.Target target;
        try {
            target = com.cpdra.util.RepoDownloader.parse(link);
        } catch (IllegalArgumentException e) {
            javax.swing.JOptionPane.showMessageDialog(this, e.getMessage(), "Open GitHub link",
                    javax.swing.JOptionPane.ERROR_MESSAGE);
            return;
        }
        summaryLabel.setText("Downloading " + target.displayName() + " ...");
        new SwingWorker<com.cpdra.util.RepoDownloader.Fetched, Void>() {
            @Override
            protected com.cpdra.util.RepoDownloader.Fetched doInBackground() throws Exception {
                return com.cpdra.util.RepoDownloader.fetch(target, new com.cpdra.util.JdkHttpTransport());
            }

            @Override
            protected void done() {
                try {
                    com.cpdra.util.RepoDownloader.Fetched f = get();
                    Runtime.getRuntime().addShutdownHook(new Thread(() -> com.cpdra.util.ZipInput.deleteQuietly(f.cleanup())));
                    startAnalysis(f.folder());
                } catch (Exception e) {
                    Throwable cause = e.getCause() != null ? e.getCause() : e;
                    summaryLabel.setText("Download failed");
                    javax.swing.JOptionPane.showMessageDialog(MainWindow.this, cause.getMessage(), "Open GitHub link",
                            javax.swing.JOptionPane.ERROR_MESSAGE);
                }
            }
        }.execute();
    }

    /** Runs the analysis in the background so the window does not freeze. */
    public void startAnalysis(Path folder) {
        summaryLabel.setText("Analysing " + folder.getFileName() + " ...");
        // A fresh analyser with an immutable snapshot of the current settings for every run
        RiskAnalyzer analyzer = RiskAnalyzer.withDefaultRules(configFor(folder));
        analyzer.addListener(edtListener);
        new SwingWorker<RiskReport, Void>() {
            @Override
            protected RiskReport doInBackground() {
                return analyzer.analyzeFolder(folder);
            }
        }.execute();
    }

    /** Same as startAnalysis but waits for the result. Used by tests and screenshots. */
    public RiskReport analyseNow(Path folder) {
        return RiskAnalyzer.withDefaultRules(configFor(folder)).analyzeFolder(folder);
    }

    /** Current settings plus the folder's own policy file (.cpdra-policy.json), if it has one. */
    private com.cpdra.config.AnalysisConfig configFor(Path folder) {
        java.util.List<String> problems = new java.util.ArrayList<>();
        com.cpdra.policy.Policy policy = com.cpdra.policy.Policy.load(
                folder.resolve(com.cpdra.policy.Policy.DEFAULT_NAME), problems);
        policyWarnings = java.util.List.copyOf(problems);
        return com.cpdra.config.AppSettings.getInstance().toAnalysisConfig().toBuilder().policy(policy).build();
    }

    private volatile java.util.List<String> policyWarnings = java.util.List.of();

    public void selectTab(int index) {
        tabs.setSelectedIndex(index);
    }

    private String summaryText(RiskReport report) {
        Map<Severity, Integer> c = report.countBySeverity();
        return String.format("%s  |  %d projects  |  overall score %d/100  |  critical %d   high %d   medium %d   low %d",
                report.getSourceName(), report.getScores().size(), report.getOverallScore(),
                c.get(Severity.CRITICAL), c.get(Severity.HIGH), c.get(Severity.MEDIUM), c.get(Severity.LOW))
                + policySummary(report);
    }

    private void exportReport() {
        if (currentReport == null) return;
        RiskReport report = currentReport;
        JFileChooser chooser = new JFileChooser();
        chooser.setDialogTitle("Save the report");
        chooser.setAcceptAllFileFilterUsed(false);
        FileNameExtensionFilter pdf = new FileNameExtensionFilter("PDF document, for printing and sharing (*.pdf)", "pdf");
        FileNameExtensionFilter html = new FileNameExtensionFilter("Interactive web page (*.html)", "html");
        FileNameExtensionFilter csv = new FileNameExtensionFilter("Spreadsheet for Excel (*.csv)", "csv");
        FileNameExtensionFilter json = new FileNameExtensionFilter("JSON, for other programs (*.json)", "json");
        for (FileNameExtensionFilter f : new FileNameExtensionFilter[]{pdf, html, csv, json}) chooser.addChoosableFileFilter(f);
        chooser.setFileFilter(pdf);
        chooser.setSelectedFile(new File("dependency-risk-report.pdf"));
        chooser.addPropertyChangeListener(JFileChooser.FILE_FILTER_CHANGED_PROPERTY, e -> {
            if (e.getNewValue() instanceof FileNameExtensionFilter f) {
                chooser.setSelectedFile(new File("dependency-risk-report." + f.getExtensions()[0]));
            }
        });
        if (chooser.showSaveDialog(this) != JFileChooser.APPROVE_OPTION) return;

        File chosen = chooser.getSelectedFile();
        String ext = ((FileNameExtensionFilter) chooser.getFileFilter()).getExtensions()[0];
        if (!chosen.getName().toLowerCase().endsWith("." + ext)) chosen = new File(chosen.getPath() + "." + ext);
        Path file = chosen.toPath();
        summaryLabel.setText("Saving the report ...");
        setCursor(java.awt.Cursor.getPredefinedCursor(java.awt.Cursor.WAIT_CURSOR));
        // a PDF with pictures and a simulated fix plan takes a moment: do it off the GUI thread
        new SwingWorker<Void, Void>() {
            @Override
            protected Void doInBackground() throws Exception {
                ReportExporter.forFile(file).export(report, file);
                return null;
            }

            @Override
            protected void done() {
                setCursor(null);
                summaryLabel.setText(summaryText(report));
                try {
                    get();
                    int open = JOptionPane.showConfirmDialog(MainWindow.this, "Report saved to\n" + file + "\n\nOpen it now?",
                            "Report saved", JOptionPane.YES_NO_OPTION);
                    if (open == JOptionPane.YES_OPTION && java.awt.Desktop.isDesktopSupported()) {
                        java.awt.Desktop.getDesktop().open(file.toFile());
                    }
                } catch (Exception ex) {
                    Throwable c = ex.getCause() != null ? ex.getCause() : ex;
                    JOptionPane.showMessageDialog(MainWindow.this, "Could not save: " + c.getMessage(),
                            "Error", JOptionPane.ERROR_MESSAGE);
                }
            }
        }.execute();
    }

    private void showDetails(ProjectScore s) {
        if (s == null) {
            detailsArea.setText("");
            return;
        }
        StringBuilder t = new StringBuilder();
        t.append(s.getProject().getName()).append("   [").append(s.getProject().getKey()).append(":")
         .append(s.getProject().getVersion()).append("]\n");
        t.append("File: ").append(s.getProject().getSourceFile()).append("\n");
        t.append("Score: ").append(s.getScore()).append("/100  (").append(s.getLevel()).append(")  = ")
         .append(s.breakdown()).append("\n")
         .append("Projects affected if it breaks: ").append(s.getAffectedProjects()).append("\n\n");

        t.append("Dependencies:\n");
        for (Dependency d : s.getProject().getDependencies()) {
            boolean internal = currentReport.getGraph().isInternal(d.getKey());
            t.append("  ").append(internal ? "[internal] " : "           ").append(d.getKey()).append("  ")
             .append(d.hasVersion() ? d.getVersion().getText() : "(no version)")
             .append(d.isVersionFromParent() ? "  (from parent)" : "")
             .append("  scope=").append(d.getScope()).append("\n");
        }
        t.append("\nFindings:\n");
        if (s.getFindings().isEmpty()) t.append("  None. Looks healthy.\n");
        for (RiskFinding f : s.getFindings()) {
            t.append("  [").append(f.getSeverity()).append("] ").append(f.getRuleName()).append(": ")
             .append(f.getProblem()).append("\n      Fix: ").append(f.getFix()).append("\n");
        }
        detailsArea.setText(t.toString());
        detailsArea.setCaretPosition(0);
    }

    // ---------- AnalysisListener (Observer) ----------

    @Override
    public void onAnalysisStarted(String sourceName, int projectCount) {
        summaryLabel.setText("Analysing " + projectCount + " projects from " + sourceName + " ...");
    }

    @Override
    public void onAnalysisFinished(RiskReport report) {
        {
            currentReport = report;
            if (tabs.getSelectedIndex() == 0) tabs.setSelectedIndex(1);   // from "Start here" to the results
            projectModel.setReport(report);
            riskModel.setReport(report);
            graphPanel.setReport(report);
            dsmPanel.setReport(report);
            monteCarloPanel.setReport(report);
            whatIfPanel.setReport(report);
            insightsPanel.setReport(report);
            exportButton.setEnabled(true);
            for (int i = 0; i < sampleBox.getItemCount(); i++) {
                if (sampleBox.getItemAt(i).equals(report.getSourceName())) sampleBox.setSelectedIndex(i);
            }

            summaryLabel.setText(summaryText(report));
            summaryLabel.setToolTipText(UiHelp.verdict(report));
            verdictLabel.setText(UiHelp.verdict(report));

            java.util.List<String> all = new java.util.ArrayList<>(policyWarnings);
            all.addAll(report.getWarnings());
            warningsArea.setText(all.isEmpty()
                    ? "No warnings. Every pom.xml was read successfully."
                    : String.join("\n", all));
            if (projectModel.getRowCount() > 0) projectTable.setRowSelectionInterval(0, 0);
        }
    }

    @Override
    public void onAnalysisFailed(String message) {
        summaryLabel.setText("Analysis failed");
        JOptionPane.showMessageDialog(this, message, "Error", JOptionPane.ERROR_MESSAGE);
    }

    // ---------- samples ----------

    /** Looks for a "samples" folder next to where the app is run from. */
    static Path findSamplesFolder() {
        Path[] guesses = {Paths.get("samples"), Paths.get("..", "samples")};
        for (Path p : guesses) {
            if (Files.isDirectory(p)) return p.toAbsolutePath().normalize();
        }
        return Paths.get(".").toAbsolutePath().normalize();
    }

    private void fillSampleBox() {
        Path samples = findSamplesFolder();
        List<String> names = new ArrayList<>();
        try (Stream<Path> list = Files.list(samples)) {
            names = list.filter(Files::isDirectory).map(p -> p.getFileName().toString())
                    .filter(n -> n.startsWith("sample")).sorted().collect(Collectors.toList());
        } catch (IOException ignored) {
            // no samples folder: the box just stays empty
        }
        for (String n : names) sampleBox.addItem(n);
    }

    /** "  |  policy: 1 of 3 gates failed" (see the Insights tab), or nothing without a policy. */
    static String policySummary(RiskReport report) {
        java.util.List<Map<String, Object>> gates = report.getPolicyGates();
        if (gates.isEmpty()) return "";
        long failed = gates.stream().filter(g -> Boolean.FALSE.equals(g.get("passed"))).count();
        return failed == 0 ? "  |  policy: all " + gates.size() + " gates passed"
                : "  |  policy: " + failed + " of " + gates.size() + " gates FAILED";
    }

    // ---------- AI explanation (optional, uses the network only when the button is pressed) ----------

    private final javax.swing.JTextArea aiText = new javax.swing.JTextArea(
            "Select a problem in the table and press \"Explain\" for a plain-English explanation and a workaround.\n"
            + "It works without any setup. \"AI settings...\" lets you use a free AI model for more detailed answers.");
    private final javax.swing.JLabel aiSourceLabel = new javax.swing.JLabel();
    /** Destinations the user already agreed to send findings to (asked once per destination per session). */
    private final java.util.Set<String> aiConsent = new java.util.HashSet<>();
    private String aiChoice = "auto";
    private String sessionGeminiKey;   // typed in "AI settings", kept in memory only, never saved

    private JPanel risksTab() {
        JButton explain = new JButton("Explain");
        explain.setToolTipText("Explains the selected problem in plain English (built-in, or with an AI model if one is set up)");
        explain.addActionListener(e -> explainSelected());
        JButton settings = new JButton("AI settings...");
        settings.setToolTipText("Choose who writes explanations: built-in (offline), free Google Gemini, local Ollama, or Claude");
        settings.addActionListener(e -> aiSettings());
        aiText.setEditable(false);
        aiText.setLineWrap(true);
        aiText.setWrapStyleWord(true);
        aiText.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 13));
        aiSourceLabel.setFont(aiSourceLabel.getFont().deriveFont(Font.PLAIN, 11f));
        JPanel buttons = new JPanel(new java.awt.GridLayout(0, 1, 0, 6));
        buttons.add(explain);
        buttons.add(settings);
        JPanel left = new JPanel(new java.awt.BorderLayout());
        left.add(buttons, java.awt.BorderLayout.NORTH);
        JPanel bottom = new JPanel(new java.awt.BorderLayout(6, 6));
        bottom.add(left, java.awt.BorderLayout.WEST);
        bottom.add(new JScrollPane(aiText), java.awt.BorderLayout.CENTER);
        bottom.add(aiSourceLabel, java.awt.BorderLayout.SOUTH);
        bottom.setPreferredSize(new java.awt.Dimension(100, 210));
        updateAiSourceLabel();
        JPanel tab = new JPanel(new java.awt.BorderLayout());
        javax.swing.JSplitPane split = new javax.swing.JSplitPane(javax.swing.JSplitPane.VERTICAL_SPLIT,
                new JScrollPane(riskTable), bottom);
        split.setResizeWeight(0.7);
        tab.add(split, java.awt.BorderLayout.CENTER);
        return tab;
    }

    private void updateAiSourceLabel() {
        String text = switch (aiChoice) {
            case "builtin" -> "built-in explanation (offline)";
            case "gemini" -> "Google Gemini (free key)";
            case "ollama" -> "Ollama on this computer";
            case "claude" -> "Claude";
            default -> "automatic (first one that is set up; built-in if none)";
        };
        aiSourceLabel.setText("  Explanations by: " + text);
    }

    /** Lets the user pick the provider and paste a free Gemini key for this session (never saved to disk). */
    private void aiSettings() {
        String[] labels = {
                "Automatic (recommended): the first one that is set up, otherwise built-in",
                "Built-in explanation: no AI, offline, always works",
                "Google Gemini: free, online, needs a free key",
                "Ollama: free, runs on this computer, private (install from ollama.com)",
                "Claude: paid, best answers (ant auth login or ANTHROPIC_API_KEY)"};
        String[] ids = {"auto", "builtin", "gemini", "ollama", "claude"};
        javax.swing.JComboBox<String> box = new javax.swing.JComboBox<>(labels);
        box.setSelectedIndex(Math.max(0, java.util.Arrays.asList(ids).indexOf(aiChoice)));
        javax.swing.JPasswordField key = new javax.swing.JPasswordField(sessionGeminiKey == null ? "" : sessionGeminiKey, 32);
        javax.swing.JLabel help = new javax.swing.JLabel("<html>For a free Gemini key: open <b>aistudio.google.com/apikey</b>, sign in with "
                + "a Google account,<br>press \"Create API key\" and paste it here. It is kept only until you close the app.<br>"
                + "Before anything is sent, your project names are replaced by labels such as internal-module-1.</html>");
        JPanel p = new JPanel(new java.awt.GridLayout(0, 1, 4, 4));
        p.add(new javax.swing.JLabel("Who should write the explanations?"));
        p.add(box);
        p.add(new javax.swing.JLabel("Google Gemini key (optional):"));
        p.add(key);
        p.add(help);
        int ok = javax.swing.JOptionPane.showConfirmDialog(this, p, "AI settings", javax.swing.JOptionPane.OK_CANCEL_OPTION,
                javax.swing.JOptionPane.PLAIN_MESSAGE);
        if (ok != javax.swing.JOptionPane.OK_OPTION) return;
        aiChoice = ids[box.getSelectedIndex()];
        String typed = new String(key.getPassword()).trim();
        sessionGeminiKey = typed.isEmpty() ? null : typed;
        updateAiSourceLabel();
    }

    private void explainSelected() {
        int row = riskTable.getSelectedRow();
        RiskReport report = currentReport;
        com.cpdra.risk.RiskFinding f = row < 0 || report == null ? null
                : riskModel.getRow(riskTable.convertRowIndexToModel(row));
        if (f == null) {
            aiText.setText("Select a problem in the table first.");
            return;
        }
        aiText.setText("Working ...");
        Path cache = com.cpdra.config.AppSettings.getInstance().toAnalysisConfig().getCacheDir();
        String choice = aiChoice;
        String key = sessionGeminiKey;
        // Choosing may probe for a local Ollama, so it runs off the GUI thread too
        new SwingWorker<com.cpdra.ai.AiProvider, Void>() {
            @Override
            protected com.cpdra.ai.AiProvider doInBackground() {
                return com.cpdra.ai.AiProviders.choose(choice, new com.cpdra.util.JdkHttpTransport(), System::getenv, key);
            }

            @Override
            protected void done() {
                com.cpdra.ai.AiProvider provider;
                try {
                    provider = get();
                } catch (Exception e) {
                    aiText.setText("Could not start: " + (e.getCause() != null ? e.getCause() : e).getMessage());
                    return;
                }
                String dest = provider.destination();
                if (dest != null && !aiConsent.contains(dest)) {
                    int ok = javax.swing.JOptionPane.showConfirmDialog(MainWindow.this,
                            "This sends the following to " + provider.name() + " (" + dest + ").\n"
                                    + "Your project names are replaced by labels.\n\n"
                                    + com.cpdra.ai.FindingExplainer.prompt(f, report) + "\nContinue?",
                            "Explain with AI", javax.swing.JOptionPane.OK_CANCEL_OPTION);
                    if (ok != javax.swing.JOptionPane.OK_OPTION) {
                        aiText.setText("Cancelled. Choose \"Built-in explanation\" in AI settings to keep everything offline.");
                        return;
                    }
                    aiConsent.add(dest);   // asked once per destination per session
                }
                aiText.setText("Asking " + provider.name() + " ...");
                runExplanation(provider, f, report, cache);
            }
        }.execute();
    }

    private void runExplanation(com.cpdra.ai.AiProvider provider, com.cpdra.risk.RiskFinding f, RiskReport report, Path cache) {
        new SwingWorker<com.cpdra.ai.FindingExplainer.Explanation, Void>() {
            @Override
            protected com.cpdra.ai.FindingExplainer.Explanation doInBackground() throws Exception {
                return new com.cpdra.ai.FindingExplainer(provider, cache == null ? null : cache.resolve("ai")).explain(f, report);
            }

            @Override
            protected void done() {
                try {
                    com.cpdra.ai.FindingExplainer.Explanation e = get();
                    boolean builtIn = provider instanceof com.cpdra.ai.BuiltInExplainer;
                    aiText.setText(e.text() + (builtIn ? "" : "\n\n(" + e.source() + (e.cached() ? ", cached" : "")
                            + ". AI can be wrong: check important facts.)"));
                } catch (Exception e) {
                    Throwable c = e.getCause() != null ? e.getCause() : e;
                    aiText.setText("Could not get an AI explanation: " + c.getMessage()
                            + "\n\nHere is the built-in explanation instead:\n\n" + new com.cpdra.ai.BuiltInExplainer().explain(f));
                }
                aiText.setCaretPosition(0);
            }
        }.execute();
    }
}

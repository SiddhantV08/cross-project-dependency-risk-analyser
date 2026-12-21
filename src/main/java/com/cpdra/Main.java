package com.cpdra;

import com.cpdra.cli.CliRunner;
import com.cpdra.ui.MainWindow;

import javax.swing.SwingUtilities;
import javax.swing.UIManager;
import java.awt.GraphicsEnvironment;
import java.nio.file.Paths;

/**
 * Starts the app.
 *
 *   java -cp build/classes com.cpdra.Main                               opens the window
 *   java -cp build/classes com.cpdra.Main samples/sample3...            opens the window and analyses that folder
 *   java -cp build/classes com.cpdra.Main --cli samples/sample3         prints the report in the terminal
 *   java -cp build/classes com.cpdra.Main --cli samples/sample3 --html report.html --fail-on HIGH
 *   java -cp build/classes com.cpdra.Main --help
 */
public final class Main {

    private Main() {
    }

    public static void main(String[] args) {
        if (isCommandLine(args)) {
            int code = new CliRunner(System.out, System.err).run(args);
            System.exit(code); // CI pipelines read this: 0 ok, 1 findings, 2 error
            return;
        }
        if (GraphicsEnvironment.isHeadless()) {
            System.err.println("No screen available. Use --cli <folder> (see --help).");
            System.exit(CliRunner.ERROR);
        }
        SwingUtilities.invokeLater(() -> {
            try {
                UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName());
            } catch (Exception ignored) {
                // default look is fine
            }
            MainWindow window = new MainWindow();
            window.setVisible(true);
            if (args.length > 0) window.startAnalysis(Paths.get(args[0]));
        });
    }

    static boolean isCommandLine(String[] args) {
        for (String a : args) {
            if (a.equals("--cli") || a.equals("--help") || a.equals("-h")) return true;
        }
        return false;
    }
}

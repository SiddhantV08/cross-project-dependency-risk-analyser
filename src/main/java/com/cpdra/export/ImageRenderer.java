package com.cpdra.export;

import com.cpdra.analysis.RiskReport;
import com.cpdra.ui.graph.ForceLayout;
import com.cpdra.ui.graph.GraphModel;
import com.cpdra.ui.graph.GraphRenderer;
import com.cpdra.ui.graph.ViewState;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.geom.Point2D;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Draws the GUI views into PNG files without a screen (--render-png), with exactly the code the window uses.
 * Handy for reports, CI artefacts, and for checking layouts on a machine without a display.
 */
public final class ImageRenderer {

    private ImageRenderer() {
    }

    /** Writes the graph to {@code file} (and the libraries view to file-libraries.png). Returns the files written. */
    public static List<Path> render(RiskReport report, Path file) throws IOException {
        List<Path> written = new ArrayList<>();
        Path parent = file.toAbsolutePath().getParent();
        if (parent != null) Files.createDirectories(parent);
        write(graph(report, false, 1400, 900, null), file);
        written.add(file);
        Path libs = sibling(file, "-libraries");
        write(graph(report, true, 1600, 1000, null), libs);
        written.add(libs);
        return written;
    }

    /** The graph view as an image; {@code selected} highlights a node's blast radius like a click does. */
    public static BufferedImage graph(RiskReport report, boolean libraries, int w, int h, String selected) {
        GraphModel model = GraphModel.from(report, libraries);
        Map<String, Point2D.Double> pos = ForceLayout.layout(model, 42, () -> false);
        double[] fit = GraphRenderer.fit(pos, w, h - 40);
        ViewState v = ViewState.initial().withTransform(fit[0], fit[1], fit[2] + 40);
        if (selected != null && model.node(selected) != null) {
            v = v.withSelection(selected, model.dependentsOf(selected), model.dependenciesOf(selected));
        }
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        GraphRenderer.paint(g, model, pos, v, w, h);
        title(g, report.getSourceName() + "  |  overall " + report.getOverallScore() + "/100  |  "
                + (libraries ? "projects and libraries" : "projects"), w);
        g.dispose();
        return img;
    }

    static void title(Graphics2D g, String text, int w) {
        g.setColor(new Color(30, 41, 59));
        g.fillRect(0, 0, w, 32);
        g.setColor(Color.WHITE);
        g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 15));
        g.drawString(text, 12, 22);
    }

    static void write(BufferedImage img, Path file) throws IOException {
        if (!ImageIO.write(img, "png", file.toFile())) throw new IOException("no PNG writer available");
    }

    static Path sibling(Path file, String suffix) {
        String name = file.getFileName().toString();
        int dot = name.toLowerCase().endsWith(".png") ? name.length() - 4 : name.length();
        return file.resolveSibling(name.substring(0, dot) + suffix + ".png");
    }
}

package com.cpdra;

import com.cpdra.analysis.RiskAnalyzer;
import com.cpdra.analysis.RiskReport;
import com.cpdra.config.AnalysisConfig;
import com.cpdra.export.ImageRenderer;
import com.cpdra.ui.graph.ForceLayout;
import com.cpdra.ui.graph.GraphModel;
import org.junit.jupiter.api.Test;

import java.awt.geom.Point2D;
import java.awt.image.BufferedImage;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The graph view's model, layout and headless rendering (no window needed). */
class GraphViewTest {

    private static RiskReport sample(String name, AnalysisConfig.Builder b) {
        return RiskAnalyzer.withDefaultRules(b.monteCarloTrials(0).build()).analyzeFolder(Path.of("samples", name));
    }

    @Test
    void modelHasCycleEdgesAndBlastRadius() {
        GraphModel m = GraphModel.from(sample("sample2-circular-banking", AnalysisConfig.builder()), false);
        assertEquals(5, m.getNodes().size());
        assertEquals(5, m.getLinks().stream().filter(GraphModel.Link::cycle).count(), "3 edges in the 3-loop + 2 in the 2-loop");
        assertEquals(Set.of("com.bharatbank:payments", "com.bharatbank:notifications", "com.bharatbank:loans",
                "com.bharatbank:credit-score"), m.dependentsOf("com.bharatbank:accounts"));
        List<Set<String>> hops = m.dependentsByHop("com.bharatbank:loans");
        assertEquals(Set.of("com.bharatbank:loans"), hops.get(0));
        assertTrue(m.node("com.bharatbank:accounts").tooltip.contains("inherited"));
    }

    @Test
    void libraryColourOnlyCountsTheDeclaredVersion() {
        RiskReport r = sample("sample5-transitive-shop", AnalysisConfig.builder().addRepository(Path.of("samples", "mock-repo")));
        GraphModel m = GraphModel.from(r, true);
        // checkout declares log4j-core 2.17.2 (clean); storefront's vulnerable 2.14.1 is only transitive
        assertNull(m.node("org.apache.logging.log4j:log4j-core").worst);
        assertNotEquals(null, m.node("org.yaml:snakeyaml").worst);
    }

    @Test
    void layoutIsDeterministicAndSpreadsNodes() {
        GraphModel m = GraphModel.from(sample("sample4-college-erp", AnalysisConfig.builder()), true);
        Map<String, Point2D.Double> a = ForceLayout.layout(m, 42, () -> false);
        Map<String, Point2D.Double> b = ForceLayout.layout(m, 42, () -> false);
        assertEquals(a, b, "same seed, same picture");
        List<Point2D.Double> pts = new ArrayList<>(a.values());
        for (int i = 0; i < pts.size(); i++) {
            for (int j = i + 1; j < pts.size(); j++) {
                assertTrue(pts.get(i).distance(pts.get(j)) > 25, "nodes " + i + " and " + j + " overlap");
            }
        }
        // the unconnected parent pom stays near the rest instead of drifting away
        double maxSpan = 0;
        for (Point2D.Double p : pts) for (Point2D.Double q : pts) maxSpan = Math.max(maxSpan, p.distance(q));
        assertTrue(maxSpan < 2500, "span " + maxSpan);
    }

    @Test
    void layoutCanBeCancelled() {
        GraphModel m = GraphModel.from(sample("sample4-college-erp", AnalysisConfig.builder()), true);
        assertEquals(m.getNodes().size(), ForceLayout.layout(m, 1, () -> true).size(), "still returns positions");
    }

    @Test
    void rendersHeadless() {
        RiskReport r = sample("sample2-circular-banking", AnalysisConfig.builder());
        BufferedImage img = ImageRenderer.graph(r, false, 800, 600, "com.bharatbank:accounts");
        assertEquals(800, img.getWidth());
        int red = 0;
        for (int x = 0; x < img.getWidth(); x += 2) {
            for (int y = 40; y < img.getHeight(); y += 2) {
                int rgb = img.getRGB(x, y);
                int rr = (rgb >> 16) & 255, gg = (rgb >> 8) & 255, bb = rgb & 255;
                if (rr > 180 && gg < 90 && bb < 90) red++;
            }
        }
        assertTrue(red > 50, "high-risk nodes are drawn in red: " + red);
        assertFalse(java.awt.GraphicsEnvironment.isHeadless() && img.getHeight() != 600);
    }
}

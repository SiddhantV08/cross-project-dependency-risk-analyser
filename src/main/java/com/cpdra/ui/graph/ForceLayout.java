package com.cpdra.ui.graph;

import java.awt.geom.Point2D;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.function.BooleanSupplier;

/**
 * Fruchterman-Reingold force-directed layout (1991): every pair of nodes pushes apart (like charges),
 * every link pulls its two ends together (like a spring), and a "temperature" that cools down limits how far
 * a node may move per step, so the picture settles.
 *
 * Deterministic (seeded), capped in iterations (fewer for big graphs: the repulsion step is O(n²)),
 * and cancellable, because it runs on a background thread. Unconnected groups are laid out separately and
 * packed in rows (like Graphviz "pack"), so a lone project does not drift off and shrink the picture.
 * Pure computation: no Swing, so it can be unit-tested and used for PNG export.
 */
public final class ForceLayout {

    private ForceLayout() {
    }

    /**
     * Lays out every connected group separately (so unconnected projects don't fly apart), then packs the
     * groups in rows, biggest first.
     */
    public static Map<String, Point2D.Double> layout(GraphModel model, long seed, BooleanSupplier cancelled) {
        List<String> keys = new ArrayList<>(model.getNodes().keySet());
        Map<String, Point2D.Double> result = new LinkedHashMap<>();
        if (keys.isEmpty()) return result;

        // connected components (ignoring direction), union-find
        Map<String, String> parent = new HashMap<>();
        for (String k : keys) parent.put(k, k);
        for (GraphModel.Link l : model.getLinks()) {
            if (parent.containsKey(l.from()) && parent.containsKey(l.to())) parent.put(find(parent, l.from()), find(parent, l.to()));
        }
        Map<String, List<String>> groups = new LinkedHashMap<>();
        for (String k : keys) groups.computeIfAbsent(find(parent, k), r -> new ArrayList<>()).add(k);
        List<List<String>> comps = new ArrayList<>(groups.values());
        comps.sort((x, y) -> Integer.compare(y.size(), x.size()));

        // lay out each group, then shelf-pack: rows about as wide as the biggest group (or a square)
        List<Map<String, Point2D.Double>> placed = new ArrayList<>();
        double totalArea = 0;
        double widest = 0;
        for (List<String> c : comps) {
            Map<String, Point2D.Double> p = component(model, c, seed, cancelled);
            double[] box = bounds(p);
            totalArea += (box[2] - box[0] + GAP) * (box[3] - box[1] + GAP);
            widest = Math.max(widest, box[2] - box[0] + GAP);
            placed.add(p);
        }
        double rowWidth = Math.max(widest, Math.sqrt(totalArea) * 1.4);
        double x = 0;
        double y = 0;
        double rowHeight = 0;
        for (Map<String, Point2D.Double> p : placed) {
            double[] box = bounds(p);
            double w = box[2] - box[0];
            double h = box[3] - box[1];
            if (x > 0 && x + w > rowWidth) {
                x = 0;
                y += rowHeight + GAP;
                rowHeight = 0;
            }
            for (Map.Entry<String, Point2D.Double> e : p.entrySet()) {
                result.put(e.getKey(), new Point2D.Double(e.getValue().x - box[0] + x, e.getValue().y - box[1] + y));
            }
            x += w + GAP;
            rowHeight = Math.max(rowHeight, h);
        }
        return result;
    }

    private static final double GAP = 90;

    private static String find(Map<String, String> parent, String k) {
        String r = k;
        while (!parent.get(r).equals(r)) r = parent.get(r);
        parent.put(k, r);
        return r;
    }

    /** [minX, minY, maxX, maxY] */
    private static double[] bounds(Map<String, Point2D.Double> pos) {
        double[] b = {Double.MAX_VALUE, Double.MAX_VALUE, -Double.MAX_VALUE, -Double.MAX_VALUE};
        for (Point2D.Double p : pos.values()) {
            b[0] = Math.min(b[0], p.x);
            b[1] = Math.min(b[1], p.y);
            b[2] = Math.max(b[2], p.x);
            b[3] = Math.max(b[3], p.y);
        }
        return b;
    }

    /** Fruchterman-Reingold for one connected group. */
    private static Map<String, Point2D.Double> component(GraphModel model, List<String> keys, long seed,
                                                         BooleanSupplier cancelled) {
        int n = keys.size();
        Map<String, Point2D.Double> pos = new LinkedHashMap<>();
        if (n == 1) {
            pos.put(keys.get(0), new Point2D.Double(0, 0));
            return pos;
        }
        Random rnd = new Random(seed + n);
        // area grows with the number of nodes, so the spacing stays about the same for any size
        double size = Math.sqrt(n) * 130;
        // start on a circle (projects inside, libraries outside), plus a little noise
        double[] x = new double[n];
        double[] y = new double[n];
        for (int i = 0; i < n; i++) {
            double angle = 2 * Math.PI * i / n;
            double r = (model.node(keys.get(i)).library ? 0.45 : 0.3) * size;
            x[i] = r * Math.cos(angle) + rnd.nextDouble() * 10;
            y[i] = r * Math.sin(angle) + rnd.nextDouble() * 10;
        }
        Map<String, Integer> index = new HashMap<>();
        for (int i = 0; i < n; i++) index.put(keys.get(i), i);
        int[][] edges = model.getLinks().stream()
                .filter(l -> index.containsKey(l.from()) && index.containsKey(l.to()))
                .map(l -> new int[]{index.get(l.from()), index.get(l.to())})
                .filter(e -> e[0] != e[1]).toArray(int[][]::new);

        double k = 0.75 * size / Math.sqrt(n);            // ideal distance between nodes
        int iterations = (int) Math.max(60, Math.min(400, 400.0 * 150 / n));
        double temperature = size / 8;
        double[] dx = new double[n];
        double[] dy = new double[n];
        for (int it = 0; it < iterations; it++) {
            if (cancelled.getAsBoolean()) break;
            java.util.Arrays.fill(dx, 0);
            java.util.Arrays.fill(dy, 0);
            for (int i = 0; i < n; i++) {                 // repulsion: k² / d
                for (int j = i + 1; j < n; j++) {
                    double ddx = x[i] - x[j];
                    double ddy = y[i] - y[j];
                    double d2 = ddx * ddx + ddy * ddy;
                    if (d2 < 0.01) {
                        ddx = rnd.nextDouble() - 0.5;
                        ddy = rnd.nextDouble() - 0.5;
                        d2 = 0.01;
                    }
                    double f = k * k / d2;                // (k²/d) * (unit vector = delta/d) = delta * k²/d²
                    dx[i] += ddx * f;
                    dy[i] += ddy * f;
                    dx[j] -= ddx * f;
                    dy[j] -= ddy * f;
                }
            }
            for (int[] e : edges) {                       // attraction: d² / k
                double ddx = x[e[0]] - x[e[1]];
                double ddy = y[e[0]] - y[e[1]];
                double d = Math.sqrt(ddx * ddx + ddy * ddy) + 0.01;
                double f = d / k;                         // (d²/k) * (delta/d)
                dx[e[0]] -= ddx * f;
                dy[e[0]] -= ddy * f;
                dx[e[1]] += ddx * f;
                dy[e[1]] += ddy * f;
            }
            for (int i = 0; i < n; i++) {
                dx[i] -= x[i] * 0.03 * k / 50;            // mild pull to the centre keeps the group compact
                dy[i] -= y[i] * 0.03 * k / 50;
                double len = Math.sqrt(dx[i] * dx[i] + dy[i] * dy[i]);
                if (len > 0) {
                    double step = Math.min(len, temperature);
                    x[i] += dx[i] / len * step;
                    y[i] += dy[i] / len * step;
                }
            }
            temperature = Math.max(1.0, temperature * 0.97);
        }
        for (int i = 0; i < n; i++) pos.put(keys.get(i), new Point2D.Double(x[i], y[i]));
        return pos;
    }
}

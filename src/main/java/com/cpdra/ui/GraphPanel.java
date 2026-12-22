package com.cpdra.ui;

import com.cpdra.analysis.RiskReport;
import com.cpdra.risk.Severity;
import com.cpdra.ui.graph.ForceLayout;
import com.cpdra.ui.graph.GraphModel;
import com.cpdra.ui.graph.GraphRenderer;
import com.cpdra.ui.graph.ViewState;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JTextField;
import javax.swing.SwingWorker;
import javax.swing.Timer;
import javax.swing.ToolTipManager;
import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Point;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.MouseWheelEvent;
import java.awt.geom.Point2D;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

/**
 * The interactive dependency graph.
 * <ul>
 *   <li>force-directed layout computed on a background thread (the window never freezes), cached per report;</li>
 *   <li>mouse wheel = zoom at the pointer, drag the background = pan, drag a node = move it;</li>
 *   <li>click a node = highlight its blast radius (orange) and what it depends on (blue);
 *       double-click (or "Animate") = watch a failure ripple outward hop by hop;</li>
 *   <li>search box, severity filter, libraries on/off, hover tooltips with the score breakdown.</li>
 * </ul>
 * Drawing is done by {@link GraphRenderer}, which --render-png also uses.
 */
public class GraphPanel extends JPanel {

    private static final long serialVersionUID = 1L;

    private transient RiskReport report;
    private transient GraphModel model = new GraphModel(Map.of(), List.of());
    private transient Map<String, Point2D.Double> positions = new LinkedHashMap<>();
    private transient ViewState view = ViewState.initial();
    private transient SwingWorker<Map<String, Point2D.Double>, Void> layoutJob;
    private transient Consumer<String> selectionListener = k -> { };
    private final Canvas canvas = new Canvas();
    private final JCheckBox showLibraries = new JCheckBox("Libraries");
    private final JComboBox<String> severityFilter = new JComboBox<>(new String[]{"All projects", "Findings LOW+",
        "MEDIUM+", "HIGH+", "CRITICAL only"});
    private final JTextField search = new JTextField(14);
    private final JButton animate = new JButton("Animate blast radius");
    private final JLabel status = new JLabel(" ");
    private transient Timer ripple;
    private boolean fitPending = true;

    public GraphPanel() {
        super(new BorderLayout());
        JPanel bar = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 3));
        bar.add(new JLabel("Find:"));
        bar.add(search);
        bar.add(severityFilter);
        bar.add(showLibraries);
        JButton fit = new JButton("Fit");
        bar.add(fit);
        bar.add(animate);
        bar.add(status);
        add(bar, BorderLayout.NORTH);
        add(canvas, BorderLayout.CENTER);
        canvas.setBorder(BorderFactory.createEmptyBorder());
        ToolTipManager.sharedInstance().registerComponent(canvas);

        search.addActionListener(e -> doSearch());
        severityFilter.addActionListener(e -> {
            int i = severityFilter.getSelectedIndex();
            Severity min = i == 0 ? null : Severity.values()[i - 1];
            setView(view.withFilter(min));
        });
        showLibraries.addActionListener(e -> rebuild());
        fit.addActionListener(e -> fitToWindow());
        animate.setEnabled(false);
        animate.addActionListener(e -> {
            if (view.selected() != null) animateBlast(view.selected());
        });
    }

    /** Called (on the EDT) when the user clicks a node. */
    public void setSelectionListener(Consumer<String> listener) {
        this.selectionListener = listener == null ? k -> { } : listener;
    }

    public void setReport(RiskReport report) {
        this.report = report;
        rebuild();
    }

    /** Version-1 API. */
    public void setShowLibraries(boolean show) {
        showLibraries.setSelected(show);
        rebuild();
    }

    /** Selects a node (e.g. when the project table selection changes). */
    public void select(String key) {
        if (key == null || model.node(key) == null) {
            setView(view.withSelection(null, Set.of(), Set.of()));
            animate.setEnabled(false);
            return;
        }
        setView(view.withSelection(key, model.dependentsOf(key), model.dependenciesOf(key)));
        animate.setEnabled(true);
        GraphModel.Node n = model.node(key);
        status.setText(n.label + ": " + view.blast().size() + " would break if it broke, relies on "
                + view.dependencies().size());
    }

    /** Ripple animation: the failure spreads one hop every 600 ms (javax.swing.Timer runs on the EDT). */
    public void animateBlast(String key) {
        if (ripple != null) ripple.stop();
        List<Set<String>> hops = model.dependentsByHop(key);
        setView(view.withRipple(hops, 0));
        status.setText("Hop 0: " + model.node(key).label + " fails");
        ripple = new Timer(600, null);
        ripple.addActionListener(e -> {
            int next = view.rippleStep() + 1;
            if (next >= hops.size() + 2) { // hold the final picture briefly, then go back to normal
                ripple.stop();
                select(key);
                return;
            }
            if (next < hops.size()) {
                setView(view.withRipple(hops, next));
                status.setText("Hop " + next + ": +" + hops.get(next).size() + " project(s) affected");
            } else {
                int total = hops.stream().mapToInt(Set::size).sum() - 1;
                status.setText("Done: " + total + " project(s) affected in " + (hops.size() - 1) + " hop(s)");
            }
        });
        ripple.start();
    }

    // ------------------------------------------------------------------ internals

    private void rebuild() {
        if (layoutJob != null) layoutJob.cancel(true);
        if (ripple != null) ripple.stop();
        model = report == null ? new GraphModel(Map.of(), List.of()) : GraphModel.from(report, showLibraries.isSelected());
        String keep = view.selected();
        view = ViewState.initial().withFilter(view.minSeverity());
        positions = new LinkedHashMap<>();
        if (model.getNodes().isEmpty()) {
            canvas.repaint();
            return;
        }
        status.setText("Laying out " + model.getNodes().size() + " nodes ...");
        GraphModel m = model;
        layoutJob = new SwingWorker<>() {
            @Override
            protected Map<String, Point2D.Double> doInBackground() {
                return ForceLayout.layout(m, 42, this::isCancelled);
            }

            @Override
            protected void done() {
                if (isCancelled() || m != model) return;
                try {
                    positions = get();
                } catch (Exception e) {
                    status.setText("Layout failed: " + e.getMessage());
                    return;
                }
                status.setText(model.getNodes().size() + " nodes, " + model.getLinks().size()
                        + " links. Click a node; double-click to animate its blast radius.");
                fitPending = true;
                fitToWindow();
                if (keep != null) select(keep);
            }
        };
        layoutJob.execute();
    }

    private void fitToWindow() {
        if (canvas.getWidth() <= 0) {
            fitPending = true;
            return;
        }
        double[] f = GraphRenderer.fit(positions, canvas.getWidth(), canvas.getHeight());
        fitPending = false;
        setView(view.withTransform(f[0], f[1], f[2]));
    }

    private void doSearch() {
        String q = search.getText().trim().toLowerCase(Locale.ROOT);
        Set<String> hits = new LinkedHashSet<>();
        if (!q.isEmpty()) {
            for (GraphModel.Node n : model.getNodes().values()) {
                if (n.label.toLowerCase(Locale.ROOT).contains(q) || n.key.toLowerCase(Locale.ROOT).contains(q)) hits.add(n.key);
            }
        }
        setView(view.withSearch(hits));
        status.setText(q.isEmpty() ? " " : hits.size() + " match(es)");
        if (!hits.isEmpty()) {
            Point2D.Double p = positions.get(hits.iterator().next());
            if (p != null) { // centre the first hit
                setView(view.withTransform(view.scale(), canvas.getWidth() / 2.0 - p.x * view.scale(),
                        canvas.getHeight() / 2.0 - p.y * view.scale()));
            }
        }
    }

    private void setView(ViewState v) {
        view = v;
        canvas.repaint();
    }

    private Point2D.Double toWorld(Point p) {
        return new Point2D.Double((p.x - view.tx()) / view.scale(), (p.y - view.ty()) / view.scale());
    }

    private String nodeAt(Point p) {
        Point2D.Double w = toWorld(p);
        String best = null;
        double bestD = Double.MAX_VALUE;
        for (GraphModel.Node n : model.getNodes().values()) {
            Point2D.Double q = positions.get(n.key);
            if (q == null || !view.visible(n)) continue;
            double d = q.distance(w);
            if (d <= GraphRenderer.radius(n) + 4 && d < bestD) {
                best = n.key;
                bestD = d;
            }
        }
        return best;
    }

    /** The drawing surface. */
    private final class Canvas extends JComponent {
        private static final long serialVersionUID = 1L;
        private transient Point pressed;
        private transient String dragging;
        private boolean moved;

        Canvas() {
            setPreferredSize(new Dimension(900, 600));
            MouseAdapter mouse = new MouseAdapter() {
                @Override
                public void mousePressed(MouseEvent e) {
                    pressed = e.getPoint();
                    dragging = nodeAt(e.getPoint());
                    moved = false;
                }

                @Override
                public void mouseDragged(MouseEvent e) {
                    if (pressed == null) return;
                    moved = true;
                    if (dragging != null && positions.containsKey(dragging)) {
                        positions.put(dragging, toWorld(e.getPoint()));
                        repaint();
                    } else {
                        setView(view.withTransform(view.scale(), view.tx() + e.getX() - pressed.x,
                                view.ty() + e.getY() - pressed.y));
                        pressed = e.getPoint();
                    }
                }

                @Override
                public void mouseReleased(MouseEvent e) {
                    if (!moved) {
                        String key = nodeAt(e.getPoint());
                        if (e.getClickCount() >= 2 && key != null) {
                            select(key);
                            animateBlast(key);
                        } else {
                            if (ripple != null) ripple.stop();
                            select(key);
                            if (key != null) selectionListener.accept(key);
                        }
                    }
                    pressed = null;
                    dragging = null;
                }

                @Override
                public void mouseWheelMoved(MouseWheelEvent e) {
                    double factor = Math.pow(1.15, -e.getPreciseWheelRotation());
                    double s = Math.max(0.15, Math.min(5, view.scale() * factor));
                    double f = s / view.scale();
                    // keep the point under the mouse where it is
                    setView(view.withTransform(s, e.getX() - (e.getX() - view.tx()) * f, e.getY() - (e.getY() - view.ty()) * f));
                }

                @Override
                public void mouseMoved(MouseEvent e) {
                    String key = nodeAt(e.getPoint());
                    if (!java.util.Objects.equals(key, view.hover())) view = view.withHover(key);
                }
            };
            addMouseListener(mouse);
            addMouseMotionListener(mouse);
            addMouseWheelListener(mouse);
        }

        @Override
        public String getToolTipText(MouseEvent e) {
            String key = nodeAt(e.getPoint());
            return key == null ? null : model.node(key).tooltip;
        }

        @Override
        protected void paintComponent(Graphics g) {
            if (fitPending && !positions.isEmpty() && getWidth() > 0) fitToWindow();
            GraphRenderer.paint((Graphics2D) g.create(), model, positions, view, getWidth(), getHeight());
            if (view.scale() != 1) {   // only meaningful on screen, so not part of the shared renderer
                String zoom = String.format(java.util.Locale.ROOT, "zoom %.0f%%", view.scale() * 100);
                g.setColor(new java.awt.Color(100, 116, 139));
                g.drawString(zoom, getWidth() - g.getFontMetrics().stringWidth(zoom) - 12, getHeight() - 10);
            }
        }
    }
}

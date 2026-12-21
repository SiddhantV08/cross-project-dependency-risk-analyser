package com.cpdra.sim;

import com.cpdra.parser.PomModel;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Edits the TEXT of a pom.xml while keeping its layout (indentation, comments, line endings), so the generated
 * patch is small and reviewable. Only project-level elements are changed: dependencies inside &lt;build&gt;
 * (plugin dependencies), &lt;profiles&gt;, &lt;reporting&gt; or comments are never touched.
 *
 * It is a careful text search, not a full XML rewrite: a DOM round-trip would reformat the whole file.
 */
final class PomText {

    private PomText() {
    }

    private static final Pattern DEPENDENCY = Pattern.compile("<dependency>(.*?)</dependency>", Pattern.DOTALL);

    /** A &lt;dependency&gt; block found in the text. */
    private record Block(int start, int end, int innerStart, String inner, boolean managed) {
    }

    static String setDependencyVersion(String xml, PomModel model, String key, String version, boolean managed) {
        Block b = find(xml, model, key, managed);
        if (b == null) return xml;
        return setVersionInBlock(xml, b, version);
    }

    static String addManagedVersion(String xml, PomModel model, String key, String version) {
        Block existing = find(xml, model, key, true);
        if (existing != null) return setVersionInBlock(xml, existing, version);
        String nl = newline(xml);
        String unit = indentUnit(xml);
        int c = key.indexOf(':');
        int[] dm = projectLevel(xml, "dependencyManagement");
        if (dm != null) {
            int depsOpen = xml.indexOf("<dependencies>", dm[0]);
            if (depsOpen >= 0 && depsOpen < dm[1]) {
                int lineEnd = xml.indexOf('\n', depsOpen);
                String indent = indentOf(xml, depsOpen) + unit;
                String block = dependencyBlock(indent, unit, nl, key.substring(0, c), key.substring(c + 1), version);
                return xml.substring(0, lineEnd + 1) + block + xml.substring(lineEnd + 1);
            }
        }
        // no <dependencyManagement> yet: add one before the project's <dependencies> (or before </project>)
        int[] deps = projectLevel(xml, "dependencies");
        int at = deps != null ? lineStart(xml, deps[0]) : lineStart(xml, xml.lastIndexOf("</project>"));
        String base = unit;
        String block = base + "<dependencyManagement>" + nl
                + base + unit + "<dependencies>" + nl
                + dependencyBlock(base + unit + unit, unit, nl, key.substring(0, c), key.substring(c + 1), version)
                + base + unit + "</dependencies>" + nl
                + base + "</dependencyManagement>" + nl;
        return xml.substring(0, at) + block + xml.substring(at);
    }

    static String setProperty(String xml, String name, String value) {
        String nl = newline(xml);
        String unit = indentUnit(xml);
        int[] props = projectLevel(xml, "properties");
        if (props != null) {
            String inner = xml.substring(props[0], props[1]);
            Matcher m = Pattern.compile("<" + Pattern.quote(name) + ">(.*?)</" + Pattern.quote(name) + ">", Pattern.DOTALL)
                    .matcher(inner);
            if (m.find()) {
                int s = props[0] + m.start(1);
                int e = props[0] + m.end(1);
                return xml.substring(0, s) + value + xml.substring(e);
            }
            int close = xml.lastIndexOf("</properties>", props[1]);
            int at = lineStart(xml, close);
            String indent = indentOf(xml, close) + unit;
            return xml.substring(0, at) + indent + "<" + name + ">" + value + "</" + name + ">" + nl + xml.substring(at);
        }
        int[] anchor = projectLevel(xml, "dependencyManagement");
        if (anchor == null) anchor = projectLevel(xml, "dependencies");
        int at = anchor != null ? lineStart(xml, anchor[0]) : lineStart(xml, xml.lastIndexOf("</project>"));
        String block = unit + "<properties>" + nl + unit + unit + "<" + name + ">" + value + "</" + name + ">" + nl
                + unit + "</properties>" + nl;
        return xml.substring(0, at) + block + xml.substring(at);
    }

    static String removeDependency(String xml, PomModel model, String key, String reason) {
        Block b = find(xml, model, key, false);
        if (b == null) return xml;
        int from = lineStart(xml, b.start());
        boolean ownLine = xml.substring(from, b.start()).isBlank();
        int to = b.end();
        if (ownLine) {
            int eol = xml.indexOf('\n', to);
            if (eol >= 0 && xml.substring(to, eol).isBlank()) to = eol + 1;
        } else {
            from = b.start();
        }
        String indent = ownLine ? xml.substring(from, b.start()) : "";
        String comment = indent + "<!-- removed by cpdra: " + key + (reason == null ? "" : " (" + reason.replace("--", "-") + ")")
                + " -->" + (ownLine ? newline(xml) : "");
        return xml.substring(0, from) + comment + xml.substring(to);
    }

    static String setParentVersion(String xml, String version) {
        int[] parent = projectLevel(xml, "parent");
        if (parent == null) return xml;
        Matcher m = Pattern.compile("<version>(.*?)</version>", Pattern.DOTALL).matcher(xml.substring(parent[0], parent[1]));
        if (!m.find()) return xml;
        return xml.substring(0, parent[0] + m.start(1)) + version + xml.substring(parent[0] + m.end(1));
    }

    // ------------------------------------------------------------------ helpers

    private static String setVersionInBlock(String xml, Block b, String version) {
        Matcher v = Pattern.compile("<version>(.*?)</version>", Pattern.DOTALL).matcher(b.inner());
        if (v.find()) {
            int s = b.innerStart() + v.start(1);
            int e = b.innerStart() + v.end(1);
            return xml.substring(0, s) + version + xml.substring(e);
        }
        int artifactEnd = xml.indexOf("</artifactId>", b.innerStart());
        if (artifactEnd < 0 || artifactEnd > b.end()) return xml;
        int insertAt = artifactEnd + "</artifactId>".length();
        // <artifactId> on its own line: put <version> on the next line with the same indentation
        boolean ownLine = xml.substring(lineStart(xml, artifactEnd), artifactEnd).trim().startsWith("<artifactId>");
        String insert = ownLine ? newline(xml) + indentOf(xml, artifactEnd) + "<version>" + version + "</version>"
                : "<version>" + version + "</version>";
        return xml.substring(0, insertAt) + insert + xml.substring(insertAt);
    }

    /** The project-level (or managed) dependency block for this key, or null. */
    private static Block find(String xml, PomModel model, String key, boolean managed) {
        for (Block b : blocks(xml)) {
            if (b.managed() != managed) continue;
            String g = tag(b.inner(), "groupId");
            String a = tag(b.inner(), "artifactId");
            if (g == null || a == null) continue;
            String k = model == null ? g + ":" + a
                    : model.keyOf(new PomModel.RawDependency(g, a, null, null, null, false, List.of()));
            if (k.equals(key)) return b;
        }
        return null;
    }

    private static List<Block> blocks(String xml) {
        List<int[]> skip = new ArrayList<>(ranges(xml, "<!--", "-->"));
        int[] build = projectLevel(xml, "build");
        if (build != null) skip.add(build);
        int[] profiles = projectLevel(xml, "profiles");
        if (profiles != null) skip.add(profiles);
        int[] reporting = projectLevel(xml, "reporting");
        if (reporting != null) skip.add(reporting);
        int[] dm = projectLevel(xml, "dependencyManagement");
        List<Block> out = new ArrayList<>();
        Matcher m = DEPENDENCY.matcher(xml);
        while (m.find()) {
            if (inside(skip, m.start())) continue;
            boolean managed = dm != null && m.start() > dm[0] && m.start() < dm[1];
            out.add(new Block(m.start(), m.end(), m.start(1), m.group(1), managed));
        }
        return out;
    }

    /** [start, end) of the first &lt;tag&gt;...&lt;/tag&gt; that is not inside a comment, build, profile or another one. */
    static int[] projectLevel(String xml, String tag) {
        List<int[]> comments = ranges(xml, "<!--", "-->");
        String open = "<" + tag + ">";
        String close = "</" + tag + ">";
        int from = 0;
        while (true) {
            int s = xml.indexOf(open, from);
            if (s < 0) return null;
            if (inside(comments, s) || nestedInSkipped(xml, s, tag)) {
                from = s + open.length();
                continue;
            }
            int e = xml.indexOf(close, s);
            if (e < 0) return null;
            return new int[]{s, e + close.length()};
        }
    }

    /** Is position {@code pos} inside &lt;build&gt;, &lt;profiles&gt; or &lt;reporting&gt; (and, for
     *  &lt;dependencies&gt;, inside &lt;dependencyManagement&gt;)? */
    private static boolean nestedInSkipped(String xml, int pos, String tag) {
        List<String> containers = new ArrayList<>(List.of("build", "profiles", "reporting"));
        if (tag.equals("dependencies")) containers.add("dependencyManagement");
        containers.remove(tag);
        for (String outer : containers) {
            int lastOpen = xml.lastIndexOf("<" + outer + ">", pos - 1);
            if (lastOpen < 0) continue;
            int closeAfter = xml.indexOf("</" + outer + ">", lastOpen);
            if (closeAfter > pos) return true;
        }
        return false;
    }

    private static List<int[]> ranges(String xml, String open, String close) {
        List<int[]> out = new ArrayList<>();
        int from = 0;
        while (true) {
            int s = xml.indexOf(open, from);
            if (s < 0) return out;
            int e = xml.indexOf(close, s + open.length());
            if (e < 0) {
                out.add(new int[]{s, xml.length()});
                return out;
            }
            out.add(new int[]{s, e + close.length()});
            from = e + close.length();
        }
    }

    private static boolean inside(List<int[]> ranges, int pos) {
        for (int[] r : ranges) if (pos >= r[0] && pos < r[1]) return true;
        return false;
    }

    private static String tag(String inner, String name) {
        Matcher m = Pattern.compile("<" + name + ">\\s*(.*?)\\s*</" + name + ">", Pattern.DOTALL).matcher(inner);
        return m.find() ? m.group(1) : null;
    }

    private static String dependencyBlock(String indent, String unit, String nl, String g, String a, String v) {
        return indent + "<dependency>" + nl
                + indent + unit + "<groupId>" + g + "</groupId>" + nl
                + indent + unit + "<artifactId>" + a + "</artifactId>" + nl
                + indent + unit + "<version>" + v + "</version>" + nl
                + indent + "</dependency>" + nl;
    }

    static int lineStart(String xml, int pos) {
        int nl = xml.lastIndexOf('\n', Math.max(0, pos - 1));
        return nl < 0 ? 0 : nl + 1;
    }

    static String indentOf(String xml, int pos) {
        int s = lineStart(xml, pos);
        int e = s;
        while (e < xml.length() && (xml.charAt(e) == ' ' || xml.charAt(e) == '\t')) e++;
        return xml.substring(s, e);
    }

    /** The file's indentation step: a tab, or the smallest run of leading spaces. */
    static String indentUnit(String xml) {
        int best = Integer.MAX_VALUE;
        for (String line : xml.split("\n")) {
            if (line.startsWith("\t")) return "\t";
            int n = 0;
            while (n < line.length() && line.charAt(n) == ' ') n++;
            if (n > 0 && n < line.length() && line.charAt(n) == '<') best = Math.min(best, n);
        }
        return best == Integer.MAX_VALUE ? "    " : " ".repeat(best);
    }

    static String newline(String xml) {
        return xml.contains("\r\n") ? "\r\n" : "\n";
    }
}

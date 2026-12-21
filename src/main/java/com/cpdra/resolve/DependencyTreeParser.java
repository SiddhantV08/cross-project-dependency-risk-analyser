package com.cpdra.resolve;

import com.cpdra.model.Scope;
import com.cpdra.model.Version;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reads the output of {@code mvn dependency:tree} (with or without the "[INFO] " prefix), so a project can
 * be analysed with Maven's own resolution, fully offline:
 * <pre>
 * [INFO] com.acme:app:jar:1.0
 * [INFO] +- org.x:client:jar:2.1:compile
 * [INFO] |  \- org.apache.logging.log4j:log4j-core:jar:2.14.1:compile
 * [INFO] \- junit:junit:jar:4.12:test
 * </pre>
 * Multi-module builds print one tree per module; each becomes one {@link DependencyResolution}.
 */
public final class DependencyTreeParser {

    // root line:  groupId:artifactId:packaging[:classifier]:version
    // child line: groupId:artifactId:packaging[:classifier]:version:scope   (maybe followed by " (optional)" etc.)
    private static final Pattern PREFIX = Pattern.compile("^(?:\\[[A-Z]+\\]\\s?)?");
    private static final Pattern BRANCH = Pattern.compile("^([| ]*)(?:[+\\\\]-\\s)");
    private static final Pattern PART = Pattern.compile("[\\w.\\-+]+");

    /** [groupId, artifactId, version, scope-or-null], or null if this is not a coordinate. */
    static String[] coordinate(String text, boolean child) {
        String token = text.trim().split("\\s+")[0];
        String[] p = token.split(":");
        for (String part : p) if (!PART.matcher(part).matches()) return null;
        if (child) {
            if (p.length == 5) return new String[]{p[0], p[1], p[3], p[4]};
            if (p.length == 6) return new String[]{p[0], p[1], p[4], p[5]};
        } else {
            if (p.length == 4) return new String[]{p[0], p[1], p[3], null};
            if (p.length == 5) return new String[]{p[0], p[1], p[4], null};
        }
        return null;
    }

    private DependencyTreeParser() {
    }

    public static Map<String, DependencyResolution> parse(Path file, Predicate<String> isInternal) throws IOException {
        return parse(Files.readAllLines(file, StandardCharsets.UTF_8), isInternal);
    }

    /** Key "groupId:artifactId" of each root project → its resolution. */
    public static Map<String, DependencyResolution> parse(List<String> lines, Predicate<String> isInternal) {
        Map<String, DependencyResolution> result = new LinkedHashMap<>();
        String rootKey = null;
        String rootCoord = null;
        List<ResolvedDependency> deps = new ArrayList<>();
        Map<String, ResolvedDependency> seen = new LinkedHashMap<>();
        List<String> stack = new ArrayList<>();     // path of coordinates at each depth
        int skipBelow = Integer.MAX_VALUE;          // skipping the sub-tree of an internal project

        for (String raw : lines) {
            String line = PREFIX.matcher(raw).replaceFirst("");
            if (line.isBlank() || line.startsWith("---") || line.startsWith("BUILD") || line.startsWith("Total time")
                    || line.startsWith("Finished") || line.startsWith("Scanning") || line.startsWith("Building")) {
                continue;
            }
            Matcher b = BRANCH.matcher(line);
            if (!b.find()) {
                String[] root = line.startsWith(" ") ? null : coordinate(line, false);
                if (root != null) {
                    if (rootKey != null) result.put(rootKey, finish(rootKey, deps));
                    rootKey = root[0] + ":" + root[1];
                    rootCoord = rootKey + ":" + root[2];
                    deps = new ArrayList<>();
                    seen.clear();
                    stack.clear();
                    skipBelow = Integer.MAX_VALUE;
                }
                continue;
            }
            if (rootKey == null) continue;
            int depth = b.group(1).length() / 3 + 1;
            String rest = line.substring(b.end()).trim();
            if (rest.startsWith("(")) continue; // verbose mode: "(g:a:v - omitted for duplicate)"
            String[] c = coordinate(rest, true);
            if (c == null) continue;
            String key = c[0] + ":" + c[1];
            String version = c[2];
            Scope scope = Scope.parse(c[3]);

            while (stack.size() >= depth) stack.remove(stack.size() - 1);
            if (depth > skipBelow) continue;
            skipBelow = Integer.MAX_VALUE;
            String coordinate = key + ":" + version;
            stack.add(coordinate);
            if (isInternal.test(key)) {
                skipBelow = depth; // its own tree is analysed separately
                continue;
            }
            if (seen.containsKey(key)) continue;
            List<String> path = new ArrayList<>();
            path.add(rootCoord);
            path.addAll(stack);
            ResolvedDependency r = new ResolvedDependency(key, Version.parseOrNull(version), scope, depth, path);
            seen.put(key, r);
            deps.add(r);
        }
        if (rootKey != null) result.put(rootKey, finish(rootKey, deps));
        return result;
    }

    private static DependencyResolution finish(String key, List<ResolvedDependency> deps) {
        return new DependencyResolution(key, deps, new LinkedHashSet<>(), DependencyResolution.Source.DEPENDENCY_TREE);
    }
}

package com.cpdra.parser;

import com.cpdra.model.Dependency;
import com.cpdra.model.Library;
import com.cpdra.model.Project;
import com.cpdra.model.Scope;
import com.cpdra.model.Version;
import com.cpdra.model.VersionRange;
import com.cpdra.model.VersionSource;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Builds the "effective" project from a raw pom, the way Maven does it:
 * <ol>
 *   <li>walk up the &lt;parent&gt; chain (scanned poms first, then repositories);</li>
 *   <li>merge &lt;properties&gt; from the top-most parent down (a child overrides its parent),
 *       plus project.version, project.groupId, project.parent.version, ...;</li>
 *   <li>merge &lt;dependencyManagement&gt; (child first, then parents, then imported BOMs);</li>
 *   <li>inherit &lt;dependencies&gt; declared in parents;</li>
 *   <li>resolve every ${...} with the merged properties (fixes bug #2: inherited properties).</li>
 * </ol>
 *
 * It never touches the network itself: it only asks a {@link PomLookup} for other poms.
 *
 * OOM concepts: single responsibility, dependency injection (the lookup is passed in),
 * a nested interface used as a Strategy.
 */
public class EffectiveModelBuilder {

    /** Where parent poms and BOMs come from. Design pattern: Strategy. */
    public interface PomLookup {
        /** The parent of this pom, or null if it can't be found. */
        PomModel findParent(PomModel child);

        /** Any pom by coordinates (used for BOM imports), or null. */
        PomModel find(String groupId, String artifactId, String version);

        PomLookup NONE = new PomLookup() {
            @Override
            public PomModel findParent(PomModel child) {
                return null;
            }

            @Override
            public PomModel find(String groupId, String artifactId, String version) {
                return null;
            }
        };
    }

    private static final Pattern PROPERTY = Pattern.compile("\\$\\{([^}]+)}");
    private static final int MAX_PARENT_DEPTH = 20;
    private static final int MAX_BOM_DEPTH = 5;

    private final PomLookup lookup;
    /** Problems found while building (parent loops, ...); read and cleared by the loader. */
    private final List<String> warnings = new ArrayList<>();

    public EffectiveModelBuilder(PomLookup lookup) {
        this.lookup = lookup == null ? PomLookup.NONE : lookup;
    }

    /** Returns and clears the warnings collected so far. */
    public List<String> drainWarnings() {
        List<String> copy = new ArrayList<>(warnings);
        warnings.clear();
        return copy;
    }

    /** Builds a Project. Throws InvalidPomException if required data (groupId) is still missing. */
    public Project build(PomModel model) throws InvalidPomException {
        return build(model, 0);
    }

    private Project build(PomModel model, int bomDepth) throws InvalidPomException {
        // 1. The parent chain: [model, parent, grandparent, ...]
        List<PomModel> chain = new ArrayList<>();
        chain.add(model);
        boolean parentFound = true;
        String missingParent = null;
        Set<String> seen = new HashSet<>();
        seen.add(model.getKey());
        PomModel current = model;
        while (current.parent != null && chain.size() <= MAX_PARENT_DEPTH) {
            PomModel parent = lookup.findParent(current);
            if (parent == null) {
                parentFound = false; // a parent or grandparent is outside the scan and not in any repository
                missingParent = current.parent.groupId + ":" + current.parent.artifactId + ":" + current.parent.version;
                break;
            }
            if (!seen.add(parent.getKey())) { // parent loop: stop instead of spinning forever
                warnings.add("Parent loop: " + model.getKey() + " reaches " + parent.getKey()
                        + " twice through <parent>; the chain was cut there");
                break;
            }
            chain.add(parent);
            current = parent;
        }

        String groupId = model.getEffectiveGroupId();
        if (groupId == null) throw new InvalidPomException(model.file, "missing <groupId>");

        // 2. Properties: from the top-most parent down, so children win. Remember where each came from.
        Map<String, String> props = new LinkedHashMap<>();
        Map<String, String> propOrigin = new LinkedHashMap<>();
        Map<String, String> propPom = new LinkedHashMap<>();       // property -> key of the pom defining it
        for (int i = chain.size() - 1; i >= 0; i--) {
            PomModel m = chain.get(i);
            for (Map.Entry<String, String> e : m.properties.entrySet()) {
                props.put(e.getKey(), e.getValue());
                propOrigin.put(e.getKey(), describe(m));
                propPom.put(e.getKey(), m.getKey());
            }
        }
        String versionText = model.getEffectiveVersionText();
        putBuiltIns(props, model, groupId, versionText);

        String resolvedVersion = resolve(versionText, props);
        Version projectVersion = safeVersion(resolvedVersion);

        // 3. dependencyManagement: child first, then parents; BOM imports after explicit entries.
        Map<String, ManagedEntry> managed = new LinkedHashMap<>();
        List<PomModel.RawDependency> bomImports = new ArrayList<>();
        List<String> missingBoms = new ArrayList<>();
        for (int i = 0; i < chain.size(); i++) {
            PomModel m = chain.get(i);
            VersionSource source = i == 0 ? VersionSource.MANAGED : VersionSource.PARENT_MANAGED;
            for (PomModel.RawDependency d : m.managedDependencies) {
                if (d.isBomImport()) {
                    bomImports.add(d);
                    continue;
                }
                String key = resolve(d.groupId, props) + ":" + resolve(d.artifactId, props);
                Version v = safeVersion(resolve(d.version, props));
                String prop = d.version != null && d.version.contains("${") ? propertyName(d.version) : null;
                String where = prop != null && propPom.containsKey(prop) ? propPom.get(prop) : m.getKey();
                managed.putIfAbsent(key, new ManagedEntry(v, d.scope, source, "<dependencyManagement> in " + describe(m),
                        where, prop != null && propPom.containsKey(prop) ? prop : null));
            }
        }
        if (bomDepth < MAX_BOM_DEPTH) {
            for (PomModel.RawDependency bom : bomImports) {
                String g = resolve(bom.groupId, props);
                String a = resolve(bom.artifactId, props);
                String v = resolve(bom.version, props);
                PomModel bomModel = (g == null || a == null || v == null) ? null : lookup.find(g, a, v);
                if (bomModel == null) {
                    missingBoms.add((g == null ? bom.groupId : g) + ":" + (a == null ? bom.artifactId : a) + ":"
                            + (v == null ? bom.version : v));
                    continue;
                }
                try {
                    Project bomProject = build(bomModel, bomDepth + 1);
                    for (Map.Entry<String, Version> e : bomProject.getManagedVersions().entrySet()) {
                        managed.putIfAbsent(e.getKey(), new ManagedEntry(e.getValue(), null, VersionSource.BOM,
                                "BOM " + g + ":" + a + ":" + v, null, null));
                    }
                } catch (InvalidPomException ignored) {
                    // a broken BOM just contributes nothing
                }
            }
        }

        // <name>${project.artifactId}</name> is common: resolve it like any other value
        String name = model.name == null ? null : resolve(model.name, props);
        Project.Builder builder = new Project.Builder(groupId, model.artifactId)
                .version(projectVersion)
                .name(name)
                .sourceFile(model.file)
                .packaging(model.packaging)
                .ecosystem("maven")
                .licenses(firstNonEmpty(chain));
        if (model.parent != null) {
            builder.parent(model.parent.key(), resolve(model.parent.version, props), parentFound);
        }
        for (Map.Entry<String, ManagedEntry> e : managed.entrySet()) {
            builder.managedVersion(e.getKey(), e.getValue().version);
        }
        builder.unavailablePom(missingParent);
        for (String b : missingBoms) builder.unavailablePom(b);

        // 4. Dependencies: own first, then inherited from parents (a child's declaration wins).
        Set<String> declared = new LinkedHashSet<>();
        for (int i = 0; i < chain.size(); i++) {
            for (PomModel.RawDependency raw : chain.get(i).dependencies) {
                Dependency d = toDependency(raw, props, propOrigin, managed);
                if (d == null || !declared.add(d.getKey())) continue;
                builder.addDependency(locate(d, raw, chain.get(i), propPom, managed));
            }
        }
        return builder.build();
    }

    private Dependency toDependency(PomModel.RawDependency raw, Map<String, String> props,
                                    Map<String, String> propOrigin, Map<String, ManagedEntry> managed) {
        String g = resolve(raw.groupId, props);
        String a = resolve(raw.artifactId, props);
        if (g == null || a == null || g.isBlank() || a.isBlank()) return null;
        String key = g + ":" + a;
        ManagedEntry m = managed.get(key);

        Version version = null;
        VersionRange range = null;
        VersionSource source;
        String origin = null;
        if (raw.version != null) {
            String resolved = resolve(raw.version, props);
            if (resolved == null) {
                source = VersionSource.MISSING; // ${something} that nobody defines
            } else if (VersionRange.isRange(resolved)) {
                source = VersionSource.DECLARED;
                try {
                    range = VersionRange.parse(resolved);
                } catch (IllegalArgumentException bad) {
                    source = VersionSource.MISSING;
                }
            } else {
                version = safeVersion(resolved);
                boolean viaProperty = raw.version.contains("${");
                source = version == null ? VersionSource.MISSING
                        : viaProperty ? VersionSource.PROPERTY : VersionSource.DECLARED;
                if (viaProperty) origin = propertyOrigin(raw.version, propOrigin);
            }
        } else if (m != null && m.version != null) {
            version = m.version;
            source = m.source;
            origin = m.origin;
        } else {
            source = VersionSource.MISSING;
        }
        String scopeText = raw.scope != null ? raw.scope : (m == null ? null : m.scope);
        Set<String> exclusions = new LinkedHashSet<>();
        for (String ex : raw.exclusions) {
            String r = resolve(ex, props);
            if (r != null) exclusions.add(r);
        }
        return new Dependency(new Library(g, a), version, raw.version, Scope.parse(scopeText), raw.optional,
                exclusions, source, origin, range);
    }

    /** Records which pom (and property) holds the version text, so fixes can edit the right file. */
    private static Dependency locate(Dependency d, PomModel.RawDependency raw, PomModel declaredIn,
                                     Map<String, String> propPom, Map<String, ManagedEntry> managed) {
        switch (d.getVersionSource()) {
            case DECLARED:
                return d.withVersionLocation(declaredIn.getKey(), null);
            case PROPERTY: {
                String prop = propertyName(raw.version);
                return d.withVersionLocation(prop == null ? declaredIn.getKey() : propPom.getOrDefault(prop, declaredIn.getKey()), prop);
            }
            case MANAGED:
            case PARENT_MANAGED: {
                ManagedEntry m = managed.get(d.getKey());
                return m == null ? d : d.withVersionLocation(m.pomKey, m.property);
            }
            default:
                return d;
        }
    }

    /** "${a.b}" -> "a.b" (the first property in the text), else null. */
    static String propertyName(String text) {
        if (text == null) return null;
        Matcher m = PROPERTY.matcher(text);
        return m.find() ? m.group(1) : null;
    }

    private static void putBuiltIns(Map<String, String> props, PomModel model, String groupId, String versionText) {
        props.put("project.groupId", groupId);
        props.put("pom.groupId", groupId);
        props.put("groupId", groupId);
        props.put("project.artifactId", model.artifactId);
        props.put("pom.artifactId", model.artifactId);
        props.put("artifactId", model.artifactId);
        if (versionText != null) {
            props.put("project.version", versionText);
            props.put("pom.version", versionText);
            props.put("version", versionText);
        }
        if (model.name != null) props.put("project.name", model.name);
        if (model.parent != null) {
            props.put("project.parent.groupId", model.parent.groupId);
            props.put("project.parent.artifactId", model.parent.artifactId);
            if (model.parent.version != null) {
                props.put("project.parent.version", model.parent.version);
                props.put("parent.version", model.parent.version);
            }
        }
        props.putIfAbsent("project.build.sourceEncoding", "UTF-8");
    }

    /** Replace ${name} with its property value. Returns null if something can't be resolved. */
    public static String resolve(String value, Map<String, String> props) {
        if (value == null) return null;
        String current = value;
        for (int round = 0; round < 10 && current.contains("${"); round++) { // properties can point to properties
            Matcher m = PROPERTY.matcher(current);
            StringBuilder sb = new StringBuilder();
            while (m.find()) {
                String replacement = props.get(m.group(1));
                if (replacement == null) return null;
                m.appendReplacement(sb, Matcher.quoteReplacement(replacement));
            }
            m.appendTail(sb);
            current = sb.toString();
        }
        return current.contains("${") ? null : current.trim();
    }

    private static String propertyOrigin(String raw, Map<String, String> propOrigin) {
        Matcher m = PROPERTY.matcher(raw);
        if (m.find()) {
            String name = m.group(1);
            String where = propOrigin.get(name);
            return "property " + name + (where == null ? " (built-in)" : " in " + where);
        }
        return null;
    }

    /** "folder/pom.xml" for messages. */
    static String describe(PomModel m) {
        if (m.file == null) return m.getKey();
        java.nio.file.Path parent = m.file.getParent();
        return (parent == null || parent.getFileName() == null ? "" : parent.getFileName() + "/") + m.file.getFileName();
    }

    /** Never throws: bad version text simply gives null. */
    private static Version safeVersion(String text) {
        try {
            return Version.parseOrNull(text);
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static List<String> firstNonEmpty(List<PomModel> chain) {
        for (PomModel m : chain) {
            if (!m.licenses.isEmpty()) return m.licenses;
        }
        return Collections.emptyList();
    }

    private static final class ManagedEntry {
        final Version version;
        final String scope;
        final VersionSource source;
        final String origin;
        final String pomKey;      // pom whose text holds the version
        final String property;    // property name if the managed version is ${...}

        ManagedEntry(Version version, String scope, VersionSource source, String origin, String pomKey, String property) {
            this.pomKey = pomKey;
            this.property = property;
            this.version = version;
            this.scope = scope;
            this.source = source;
            this.origin = origin;
        }
    }
}

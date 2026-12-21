package com.cpdra.sim;

import com.cpdra.analysis.Workspace;
import com.cpdra.model.Dependency;
import com.cpdra.model.Project;
import com.cpdra.model.Version;
import com.cpdra.parser.PomModel;
import com.cpdra.resolve.DependencyResolution;
import com.cpdra.resolve.ResolvedDependency;

import java.util.ArrayList;
import java.util.List;

/**
 * The concrete what-if commands (Command pattern). Records: immutable, with equals/hashCode for free,
 * so the fix planner can de-duplicate them.
 */
public final class Commands {

    private Commands() {
    }

    /**
     * Upgrade (or downgrade) a library everywhere it is used. The edit goes where the version is WRITTEN:
     * the dependency's &lt;version&gt;, the property it uses (often in a parent pom), or the
     * &lt;dependencyManagement&gt; entry. A library that only arrives transitively is pinned in the project's
     * &lt;dependencyManagement&gt;, which is how Maven users override a transitive version.
     */
    public record BumpLibrary(String libraryKey, String version, boolean upgradeOnly) implements WhatIfCommand {

        /** An upgrade: projects already on a newer version are left alone. */
        public BumpLibrary(String libraryKey, String version) {
            this(libraryKey, version, true);
        }

        @Override
        public List<PomEdit> edits(Workspace ws) {
            List<PomEdit> out = new ArrayList<>();
            Version target = Version.parseOrNull(version);
            for (Project p : ws.getProjects()) {
                if (!ws.getRawModels().containsKey(p.getKey())) continue;
                Dependency direct = null;
                for (Dependency d : p.getDependencies()) if (d.getKey().equals(libraryKey)) direct = d;
                if (direct != null) {
                    if (!changes(direct.getVersion(), target)) continue;
                    PomEdit e = editFor(p, direct);
                    if (e != null) out.add(e);
                    continue;
                }
                if (usesTransitively(ws, p)) out.add(new PomEdit.AddManagedVersion(p.getKey(), libraryKey, version));
            }
            return Edits.distinct(out);
        }

        private PomEdit editFor(Project p, Dependency d) {
            String pom = d.getVersionPom() == null ? p.getKey() : d.getVersionPom();
            switch (d.getVersionSource()) {
                case PROPERTY:
                    return d.getVersionProperty() == null ? new PomEdit.SetDependencyVersion(pom, libraryKey, version, false)
                            : new PomEdit.SetProperty(pom, d.getVersionProperty(), version);
                case MANAGED:
                case PARENT_MANAGED:
                    return d.getVersionProperty() != null ? new PomEdit.SetProperty(pom, d.getVersionProperty(), version)
                            : new PomEdit.SetDependencyVersion(pom, libraryKey, version, true);
                case BOM:
                    // the version comes from an imported BOM: override it in the project itself
                    return new PomEdit.AddManagedVersion(p.getKey(), libraryKey, version);
                default:
                    // DECLARED or MISSING: write it on the dependency itself
                    return new PomEdit.SetDependencyVersion(pom, libraryKey, version, false);
            }
        }

        private boolean usesTransitively(Workspace ws, Project p) {
            DependencyResolution r = ws.getResolutions().get(p.getKey());
            if (r == null) return false;
            ResolvedDependency rd = r.find(libraryKey);
            return rd != null && changes(rd.version(), Version.parseOrNull(version));
        }

        /** Does moving from {@code current} to {@code target} count as a change for this command? */
        private boolean changes(Version current, Version target) {
            if (current == null || target == null) return true;
            if (current.equals(target)) return false;
            return !upgradeOnly || target.isNewerThan(current);
        }

        @Override
        public String describe() {
            return (upgradeOnly ? "Upgrade " : "Set ") + artifact(libraryKey) + " to " + version;
        }

        @Override
        public double effort(Workspace ws) {
            double files = WhatIfCommand.super.effort(ws);
            // a new major version usually needs code changes
            Version target = Version.parseOrNull(version);
            for (Project p : ws.getProjects()) {
                for (Dependency d : p.getDependencies()) {
                    if (d.getKey().equals(libraryKey) && d.getVersion() != null && target != null
                            && !major(d.getVersion()).equals(major(target))) {
                        return files + 2;
                    }
                }
            }
            return files;
        }
    }

    /** Stop using a dependency (library or internal project). */
    public record RemoveDependency(String projectKey, String libraryKey) implements WhatIfCommand {
        @Override
        public List<PomEdit> edits(Workspace ws) {
            Project p = ws.getProject(projectKey);
            if (p == null) return List.of();
            for (Dependency d : p.getDependencies()) {
                if (d.getKey().equals(libraryKey)) {
                    return List.of(new PomEdit.RemoveDependency(declaringPom(ws, projectKey, libraryKey), libraryKey,
                            "what-if: removed"));
                }
            }
            return List.of();
        }

        @Override
        public String describe() {
            return "Remove " + artifact(libraryKey) + " from " + artifact(projectKey);
        }

        @Override
        public double effort(Workspace ws) {
            return 3;   // the code that used it has to change
        }
    }

    /**
     * Cut a project-to-project edge (to break a loop). Same pom edit as {@link RemoveDependency}, but it is
     * named after the architecture change and the patch comment says why.
     */
    public record CutEdge(String fromKey, String toKey) implements WhatIfCommand {
        @Override
        public List<PomEdit> edits(Workspace ws) {
            Project p = ws.getProject(fromKey);
            if (p == null || p.getDependencies().stream().noneMatch(d -> d.getKey().equals(toKey))) return List.of();
            return List.of(new PomEdit.RemoveDependency(declaringPom(ws, fromKey, toKey), toKey,
                    "breaks a dependency loop; move the shared code into a module both can use"));
        }

        @Override
        public String describe() {
            return "Cut " + artifact(fromKey) + " -> " + artifact(toKey);
        }

        @Override
        public double effort(Workspace ws) {
            return 3;
        }
    }

    /** Point a project at another version of its parent pom. */
    public record ChangeParentVersion(String projectKey, String version) implements WhatIfCommand {
        @Override
        public List<PomEdit> edits(Workspace ws) {
            PomModel m = ws.getRawModels().get(projectKey);
            if (m == null || m.getParent() == null) return List.of();
            return List.of(new PomEdit.SetParentVersion(projectKey, version));
        }

        @Override
        public String describe() {
            return "Change the parent version of " + artifact(projectKey) + " to " + version;
        }
    }

    /**
     * Several commands as one (Composite pattern), e.g. "cut both suggested edges of this loop".
     */
    public record All(String label, List<WhatIfCommand> parts) implements WhatIfCommand {
        public All {
            parts = List.copyOf(parts);
        }

        @Override
        public List<PomEdit> edits(Workspace ws) {
            List<PomEdit> out = new ArrayList<>();
            for (WhatIfCommand c : parts) out.addAll(c.edits(ws));
            return Edits.distinct(out);
        }

        @Override
        public String describe() {
            return label;
        }

        @Override
        public double effort(Workspace ws) {
            double sum = 0;
            for (WhatIfCommand c : parts) sum += c.effort(ws);
            return sum;
        }
    }

    // ------------------------------------------------------------------ helpers

    /** The pom that declares the dependency: the project itself, or the parent it inherits it from. */
    static String declaringPom(Workspace ws, String projectKey, String libraryKey) {
        String key = projectKey;
        for (int i = 0; i < 20 && key != null; i++) {
            PomModel m = ws.getRawModels().get(key);
            if (m == null) break;
            for (PomModel.RawDependency d : m.getDependencies()) {
                if (m.keyOf(d).equals(libraryKey)) return key;
            }
            key = m.getParent() == null ? null : m.getParent().key();
        }
        return projectKey;
    }

    static String artifact(String key) {
        int c = key.indexOf(':');
        return c < 0 ? key : key.substring(c + 1);
    }

    private static String major(Version v) {
        String t = v.getText();
        int dot = t.indexOf('.');
        return dot < 0 ? t : t.substring(0, dot);
    }
}

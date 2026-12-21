package com.cpdra.sim;

import com.cpdra.parser.PomModel;

import java.util.ArrayList;
import java.util.List;

/**
 * One small change to one pom.xml: the building block of what-if commands, the fix plan and auto-fix patches.
 * Every edit can be applied two ways, which keeps the simulation and the patch consistent:
 * <ul>
 *   <li>{@link #apply(PomModel)}: to the parsed model, for the simulation (the pom on disk is never touched);</li>
 *   <li>{@link #applyToText(String, PomModel)}: to the pom's text, keeping its layout, for a .patch file.</li>
 * </ul>
 * Design pattern: a small "sealed" type hierarchy; each record knows how to apply itself.
 */
public sealed interface PomEdit permits PomEdit.SetDependencyVersion, PomEdit.SetProperty, PomEdit.RemoveDependency,
        PomEdit.AddManagedVersion, PomEdit.SetParentVersion {

    /** groupId:artifactId of the pom to change. */
    String pomKey();

    PomModel apply(PomModel model);

    String applyToText(String xml, PomModel model);

    String describe();

    /** Set the &lt;version&gt; of a dependency (in &lt;dependencyManagement&gt; when {@code managed}). */
    record SetDependencyVersion(String pomKey, String libraryKey, String version, boolean managed) implements PomEdit {
        @Override
        public PomModel apply(PomModel m) {
            List<PomModel.RawDependency> list = new ArrayList<>(managed ? m.getManagedDependencies() : m.getDependencies());
            boolean found = false;
            for (int i = 0; i < list.size(); i++) {
                if (m.keyOf(list.get(i)).equals(libraryKey)) {
                    list.set(i, list.get(i).withVersion(version));
                    found = true;
                }
            }
            if (!found) return m;
            return managed ? m.withManagedDependencies(list) : m.withDependencies(list);
        }

        @Override
        public String applyToText(String xml, PomModel model) {
            return PomText.setDependencyVersion(xml, model, libraryKey, version, managed);
        }

        @Override
        public String describe() {
            return (managed ? "manage " : "set ") + libraryKey + " to " + version + " in " + pomKey;
        }
    }

    /** Set a &lt;properties&gt; value (adds it if missing). */
    record SetProperty(String pomKey, String name, String value) implements PomEdit {
        @Override
        public PomModel apply(PomModel m) {
            return m.withProperty(name, value);
        }

        @Override
        public String applyToText(String xml, PomModel model) {
            return PomText.setProperty(xml, name, value);
        }

        @Override
        public String describe() {
            return "set property " + name + " = " + value + " in " + pomKey;
        }
    }

    /** Remove a dependency (e.g. to cut a loop). */
    record RemoveDependency(String pomKey, String libraryKey, String reason) implements PomEdit {
        @Override
        public PomModel apply(PomModel m) {
            List<PomModel.RawDependency> list = new ArrayList<>(m.getDependencies());
            list.removeIf(d -> m.keyOf(d).equals(libraryKey));
            return m.withDependencies(list);
        }

        @Override
        public String applyToText(String xml, PomModel model) {
            return PomText.removeDependency(xml, model, libraryKey, reason);
        }

        @Override
        public String describe() {
            return "remove dependency " + libraryKey + " from " + pomKey;
        }
    }

    /** Add (or change) a &lt;dependencyManagement&gt; entry: pins the version, also for transitive dependencies. */
    record AddManagedVersion(String pomKey, String libraryKey, String version) implements PomEdit {
        @Override
        public PomModel apply(PomModel m) {
            List<PomModel.RawDependency> list = new ArrayList<>(m.getManagedDependencies());
            boolean found = false;
            for (int i = 0; i < list.size(); i++) {
                if (!list.get(i).isBomImport() && m.keyOf(list.get(i)).equals(libraryKey)) {
                    list.set(i, list.get(i).withVersion(version));
                    found = true;
                }
            }
            if (!found) {
                int c = libraryKey.indexOf(':');
                // explicit entries win over BOM imports, so put it first
                list.add(0, new PomModel.RawDependency(libraryKey.substring(0, c), libraryKey.substring(c + 1), version,
                        null, null, false, List.of()));
            }
            return m.withManagedDependencies(list);
        }

        @Override
        public String applyToText(String xml, PomModel model) {
            return PomText.addManagedVersion(xml, model, libraryKey, version);
        }

        @Override
        public String describe() {
            return "pin " + libraryKey + " " + version + " in <dependencyManagement> of " + pomKey;
        }
    }

    /** Point &lt;parent&gt; at another version. */
    record SetParentVersion(String pomKey, String version) implements PomEdit {
        @Override
        public PomModel apply(PomModel m) {
            return m.withParentVersion(version);
        }

        @Override
        public String applyToText(String xml, PomModel model) {
            return PomText.setParentVersion(xml, version);
        }

        @Override
        public String describe() {
            return "set parent version " + version + " in " + pomKey;
        }
    }
}

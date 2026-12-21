package com.cpdra.parser;

import com.cpdra.model.Project;
import com.cpdra.util.Xml;
import org.w3c.dom.Element;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Reads a Maven pom.xml with Java's built-in XML (DOM) parser.
 *
 * Two steps:
 *  1. {@link #readModel(Path)}: the raw {@link PomModel}, exactly as written;
 *  2. {@link #parse(Path)}: a stand-alone {@link Project} (no parent poms available).
 *     The {@link ProjectLoader} instead builds projects with ALL scanned parents via {@link EffectiveModelBuilder}.
 *
 * OOM concepts: implements an interface, private helper methods (encapsulation).
 */
public class PomParser implements ProjectParser {

    /** Biggest pom we are willing to read. Real poms are a few KB; this stops a 2 GB "pom.xml" freezing the app. */
    private static final long MAX_BYTES = 8L * 1024 * 1024;

    @Override
    public boolean canParse(Path file) {
        if (file == null || file.getFileName() == null) return false;
        String name = file.getFileName().toString();
        return name.equalsIgnoreCase("pom.xml");
    }

    @Override
    public String ecosystem() {
        return "maven";
    }

    @Override
    public Project parse(Path file) throws InvalidPomException {
        return new EffectiveModelBuilder(EffectiveModelBuilder.PomLookup.NONE).build(readModel(file));
    }

    /** Reads the raw model. Every problem (I/O, bad XML, wrong root) becomes an InvalidPomException. */
    public PomModel readModel(Path file) throws InvalidPomException {
        byte[] bytes;
        try {
            if (Files.size(file) > MAX_BYTES) throw new InvalidPomException(file, "file is too big to be a pom.xml");
            bytes = Files.readAllBytes(file);
        } catch (IOException e) {
            throw new InvalidPomException(file, "could not be read (" + e.getMessage() + ")", e);
        }
        return readModel(file, bytes);
    }

    /** Reads a raw model from bytes (used for poms that come from a repository or a cache). */
    public PomModel readModel(Path file, byte[] bytes) throws InvalidPomException {
        Element root;
        try {
            root = Xml.parse(bytes);
        } catch (IllegalArgumentException e) {
            throw new InvalidPomException(file, e.getMessage(), e);
        }
        if (!"project".equals(Xml.localName(root))) {
            throw new InvalidPomException(file, "root element must be <project>");
        }
        String artifactId = Xml.text(root, "artifactId");
        if (artifactId == null) throw new InvalidPomException(file, "missing <artifactId>");

        List<String> warnings = new ArrayList<>();

        PomModel.ParentRef parent = null;
        Element p = Xml.child(root, "parent");
        if (p != null) {
            String pg = Xml.text(p, "groupId");
            String pa = Xml.text(p, "artifactId");
            if (pg != null && pa != null) {
                Element rel = Xml.child(p, "relativePath");
                // <relativePath/> (empty) means "don't look on disk" in Maven
                String relativePath = rel == null ? null : rel.getTextContent().trim();
                parent = new PomModel.ParentRef(pg, pa, Xml.text(p, "version"), relativePath);
            } else {
                warnings.add(file + ": <parent> without groupId/artifactId was ignored");
            }
        }

        Map<String, String> props = new LinkedHashMap<>();
        for (Element e : Xml.children(Xml.child(root, "properties"), null)) {
            props.put(Xml.localName(e), e.getTextContent().trim());
        }

        List<PomModel.RawDependency> deps = readDependencies(file, root, warnings);
        List<PomModel.RawDependency> managed = readDependencies(file, Xml.child(root, "dependencyManagement"), warnings);

        List<String> modules = new ArrayList<>();
        for (Element m : Xml.children(Xml.child(root, "modules"), "module")) {
            String t = m.getTextContent().trim();
            if (!t.isEmpty()) modules.add(t);
        }
        List<String> licenses = new ArrayList<>();
        for (Element l : Xml.children(Xml.child(root, "licenses"), "license")) {
            String n = Xml.text(l, "name");
            if (n != null) licenses.add(n);
        }

        return new PomModel(file, Xml.text(root, "groupId"), artifactId, Xml.text(root, "version"),
                Xml.text(root, "name"), Xml.text(root, "packaging"), parent, props, deps, managed,
                modules, licenses, warnings);
    }

    /** All &lt;dependency&gt; elements inside the &lt;dependencies&gt; child of the given element. */
    private List<PomModel.RawDependency> readDependencies(Path file, Element parent, List<String> warnings) {
        List<PomModel.RawDependency> result = new ArrayList<>();
        if (parent == null) return result;
        for (Element dep : Xml.children(Xml.child(parent, "dependencies"), "dependency")) {
            String g = Xml.text(dep, "groupId");
            String a = Xml.text(dep, "artifactId");
            if (g == null || a == null) {
                warnings.add(file + ": a <dependency> without groupId or artifactId was skipped");
                continue;
            }
            List<String> exclusions = new ArrayList<>();
            for (Element ex : Xml.children(Xml.child(dep, "exclusions"), "exclusion")) {
                String eg = Xml.text(ex, "groupId");
                String ea = Xml.text(ex, "artifactId");
                exclusions.add((eg == null ? "*" : eg) + ":" + (ea == null ? "*" : ea));
            }
            result.add(new PomModel.RawDependency(g, a, Xml.text(dep, "version"), Xml.text(dep, "scope"),
                    Xml.text(dep, "type"), "true".equalsIgnoreCase(Xml.text(dep, "optional")), exclusions));
        }
        return result;
    }
}

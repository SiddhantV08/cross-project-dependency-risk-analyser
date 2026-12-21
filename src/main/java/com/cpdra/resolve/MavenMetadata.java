package com.cpdra.resolve;

import com.cpdra.util.Xml;
import org.w3c.dom.Element;

import java.util.ArrayList;
import java.util.List;

/**
 * Reads a repository's maven-metadata.xml: the list of every published version of one library, e.g.
 * https://repo1.maven.org/maven2/org/apache/logging/log4j/log4j-core/maven-metadata.xml.
 * The staleness check uses it to find the newest release.
 */
public final class MavenMetadata {

    private MavenMetadata() {
    }

    /** groupId/artifactId folder + "maven-metadata.xml". */
    public static String layoutPath(String groupId, String artifactId) {
        return groupId.replace('.', '/') + "/" + artifactId + "/maven-metadata.xml";
    }

    /** Versions listed in the file (empty for anything unreadable). Never throws. */
    public static List<String> versions(byte[] xml) {
        List<String> out = new ArrayList<>();
        try {
            Element root = Xml.parse(xml);
            Element versioning = Xml.child(root, "versioning");
            for (Element v : Xml.children(Xml.child(versioning, "versions"), "version")) {
                String text = v.getTextContent() == null ? "" : v.getTextContent().trim();
                if (!text.isEmpty()) out.add(text);
            }
            // some files only have <latest>/<release>
            for (String tag : new String[]{"release", "latest"}) {
                String t = Xml.text(versioning, tag);
                if (t != null && !t.isBlank() && !out.contains(t.trim())) out.add(t.trim());
            }
        } catch (RuntimeException e) {
            return List.of();
        }
        return out;
    }
}

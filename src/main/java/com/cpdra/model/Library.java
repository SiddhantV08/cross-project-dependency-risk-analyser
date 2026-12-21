package com.cpdra.model;

/**
 * A third-party library that a project uses, e.g. org.apache.logging.log4j:log4j-core.
 *
 * OOM concepts: inheritance (extends Component), method overriding (getType).
 */
public class Library extends Component {

    public Library(String groupId, String artifactId) {
        super(groupId, artifactId);
    }

    /** Builds a Library from "groupId:artifactId". */
    public static Library fromKey(String key) {
        int colon = key.indexOf(':');
        if (colon <= 0) throw new IllegalArgumentException("expected groupId:artifactId but got " + key);
        return new Library(key.substring(0, colon), key.substring(colon + 1));
    }

    @Override
    public String getType() {
        return "LIBRARY";
    }
}

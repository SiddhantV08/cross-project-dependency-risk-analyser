package com.cpdra.sim;

import com.cpdra.analysis.Workspace;
import com.cpdra.parser.PomModel;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

/** Applies pom edits to a workspace's in-memory models (never to files). */
public final class Edits {

    private Edits() {
    }

    /** Duplicates removed, order kept (two projects sharing a parent property need ONE edit). */
    public static List<PomEdit> distinct(List<PomEdit> edits) {
        return new ArrayList<>(new LinkedHashSet<>(edits));
    }

    public static Workspace apply(Workspace ws, List<PomEdit> edits) {
        if (edits.isEmpty()) return ws;
        Map<String, PomModel> changed = new LinkedHashMap<>();
        for (PomEdit e : distinct(edits)) {
            PomModel m = changed.containsKey(e.pomKey()) ? changed.get(e.pomKey()) : ws.getRawModels().get(e.pomKey());
            if (m == null) continue;  // not a scanned Maven pom (e.g. package.json): cannot be simulated
            changed.put(e.pomKey(), e.apply(m));
        }
        return changed.isEmpty() ? ws : ws.withRawModels(changed);
    }
}

package com.cpdra.sim;

import com.cpdra.analysis.Workspace;
import com.cpdra.parser.PomModel;
import com.cpdra.util.UnifiedDiff;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Turns pom edits into unified-diff .patch files. It NEVER writes to the user's poms: it reads them, edits the
 * text in memory ({@link PomEdit#applyToText}) and writes only patch files into the output folder.
 * Apply them with {@code git apply <file>} or {@code patch -p1 < <file>} from the scanned folder.
 */
public final class PatchGenerator {

    /** One pom's patch. */
    public record PomPatch(String pomKey, String relativePath, String diff, List<String> edits) {
    }

    private PatchGenerator() {
    }

    /** Builds the patches in memory (one per changed pom, in edit order). */
    public static List<PomPatch> build(Workspace ws, List<PomEdit> edits) throws IOException {
        Map<String, List<PomEdit>> byPom = new LinkedHashMap<>();
        for (PomEdit e : Edits.distinct(edits)) byPom.computeIfAbsent(e.pomKey(), k -> new ArrayList<>()).add(e);
        List<PomPatch> out = new ArrayList<>();
        for (Map.Entry<String, List<PomEdit>> e : byPom.entrySet()) {
            PomModel model = ws.getRawModels().get(e.getKey());
            if (model == null || model.getFile() == null || !Files.isRegularFile(model.getFile())) continue;
            String before = Files.readString(model.getFile(), StandardCharsets.UTF_8);
            String after = before;
            List<String> done = new ArrayList<>();
            for (PomEdit edit : e.getValue()) {
                String next = edit.applyToText(after, model);
                if (!next.equals(after)) done.add(edit.describe());
                after = next;
            }
            String rel = relative(ws.getRoot(), model.getFile());
            String diff = UnifiedDiff.diff(rel, before, after);
            if (!diff.isEmpty()) out.add(new PomPatch(e.getKey(), rel, diff, done));
        }
        return out;
    }

    /**
     * Writes one .patch per pom plus "all-fixes.patch" into {@code outDir}. Returns the written files.
     * Refuses to write inside the scanned folder's pom files (it only ever creates *.patch files).
     */
    public static List<Path> write(Workspace ws, List<PomEdit> edits, Path outDir) throws IOException {
        List<PomPatch> patches = build(ws, edits);
        Files.createDirectories(outDir);
        List<Path> written = new ArrayList<>();
        StringBuilder all = new StringBuilder();
        for (PomPatch p : patches) {
            StringBuilder text = new StringBuilder();
            text.append("# cpdra auto-fix for ").append(p.pomKey()).append('\n');
            for (String d : p.edits()) text.append("#   - ").append(d).append('\n');
            text.append(p.diff());
            Path file = outDir.resolve(p.relativePath().replace('/', '_').replace(".xml", "") + ".patch");
            Files.writeString(file, text.toString(), StandardCharsets.UTF_8);
            written.add(file);
            all.append(text);
        }
        if (!patches.isEmpty()) {
            Path file = outDir.resolve("all-fixes.patch");
            Files.writeString(file, all.toString(), StandardCharsets.UTF_8);
            written.add(file);
        }
        return written;
    }

    static String relative(Path root, Path file) {
        Path f = file.toAbsolutePath().normalize();
        if (root != null) {
            Path r = root.toAbsolutePath().normalize();
            if (f.startsWith(r)) return r.relativize(f).toString().replace('\\', '/');
        }
        return f.getFileName().toString();
    }
}

package com.cpdra.util;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Lets a user analyse an uploaded .zip of projects (how code is usually shared) instead of a folder.
 * The archive is untrusted, so extraction is defensive:
 * <ul>
 *   <li>"zip slip": entries such as ../../evil or absolute paths are refused (each target must stay inside
 *       the temp folder);</li>
 *   <li>"zip bomb": total size and entry count are capped;</li>
 *   <li>only build files are written (pom.xml, *.gradle(.kts), package.json): the analysis needs nothing
 *       else, so source code, binaries and scripts are never unpacked.</li>
 * </ul>
 */
public final class ZipInput {

    public static final long MAX_TOTAL_BYTES = 200L * 1024 * 1024;
    public static final int MAX_ENTRIES = 200_000;

    private ZipInput() {
    }

    public static boolean isZip(Path p) {
        return p != null && Files.isRegularFile(p) && p.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".zip");
    }

    /** Extracts the build files of {@code zip} into a new temp folder and returns it. */
    public static Path extract(Path zip) throws IOException {
        // <temp>/cpdra-zip-123/<zip name>/... so reports are titled after the zip, not the temp folder
        Path target = Files.createTempDirectory("cpdra-zip-");
        String base = zip.getFileName().toString().replaceAll("(?i)\\.zip$", "").replaceAll("[^A-Za-z0-9._-]", "_");
        Path root = Files.createDirectory(target.resolve(base.isEmpty() || base.startsWith(".") ? "upload" : base))
                .toRealPath();
        long total = 0;
        int entries = 0;
        try (ZipInputStream in = new ZipInputStream(Files.newInputStream(zip))) {
            ZipEntry e;
            byte[] buffer = new byte[8192];
            while ((e = in.getNextEntry()) != null) {
                if (++entries > MAX_ENTRIES) throw new IOException("zip has too many entries (limit " + MAX_ENTRIES + ")");
                if (e.isDirectory() || !isBuildFile(e.getName())) continue;
                Path out = root.resolve(e.getName().replace('\\', '/')).normalize();
                if (!out.startsWith(root) || out.equals(root)) {
                    throw new IOException("unsafe path in zip: " + e.getName());
                }
                Files.createDirectories(out.getParent());
                try (OutputStream os = Files.newOutputStream(out)) {
                    int n;
                    while ((n = in.read(buffer)) > 0) {
                        total += n;
                        if (total > MAX_TOTAL_BYTES) throw new IOException("zip content too large (limit 200 MB of build files)");
                        os.write(buffer, 0, n);
                    }
                }
            }
            if (entries == 0) throw new IOException("not a zip file, or the zip is empty");
        } catch (IOException | RuntimeException ex) {
            deleteQuietly(target);
            throw ex instanceof IOException io ? io : new IOException("not a valid zip file: " + ex.getMessage(), ex);
        }
        return root;
    }

    static boolean isBuildFile(String entryName) {
        String n = entryName.replace('\\', '/');
        String file = n.substring(n.lastIndexOf('/') + 1).toLowerCase(Locale.ROOT);
        return file.equals("pom.xml") || file.equals("package.json") || file.equals("build.gradle")
                || file.equals("build.gradle.kts");
    }

    /** Removes a folder made by {@link #extract}. Never throws. */
    public static void deleteQuietly(Path dir) {
        if (dir == null || !Files.exists(dir)) return;
        Path parent = dir.getParent();
        if (parent != null && parent.getFileName() != null && parent.getFileName().toString().startsWith("cpdra-zip-")) {
            dir = parent;   // also remove the temp folder around it
        }
        try {
            Files.walkFileTree(dir, new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                    Files.deleteIfExists(file);
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult postVisitDirectory(Path d, IOException exc) throws IOException {
                    Files.deleteIfExists(d);
                    return FileVisitResult.CONTINUE;
                }
            });
        } catch (IOException ignored) {
            // temp folder: the OS cleans it up eventually
        }
    }
}

package com.cpdra;

import com.cpdra.cli.CliRunner;
import com.cpdra.util.ZipInput;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.*;

/** Uploaded .zip archives: same result as the folder, and hostile archives are refused. */
class ZipInputTest {

    private static Path zipFolder(Path folder, Path zip) throws IOException {
        try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(zip)); Stream<Path> files = Files.walk(folder)) {
            for (Path f : (Iterable<Path>) files::iterator) {
                if (!Files.isRegularFile(f)) continue;
                out.putNextEntry(new ZipEntry("upload/" + folder.relativize(f).toString().replace('\\', '/')));
                out.write(Files.readAllBytes(f));
                out.closeEntry();
            }
        }
        return zip;
    }

    private static String run(String... args) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        new CliRunner(new PrintStream(o, true), new PrintStream(new ByteArrayOutputStream(), true)).run(args);
        return o.toString();
    }

    @Test
    void zipGivesTheSameScoreAsTheFolder(@TempDir Path tmp) throws Exception {
        Path zip = zipFolder(Path.of("samples", "sample3-vulnerable-hospital"), tmp.resolve("hospital.zip"));
        String fromZip = run("--cli", zip.toString(), "--quiet", "--trials", "0", "--no-m2");
        String fromFolder = run("--cli", "samples/sample3-vulnerable-hospital", "--quiet", "--trials", "0", "--no-m2");
        assertTrue(fromFolder.contains("overall score 89/100"), fromFolder);
        assertEquals(fromFolder.lines().findFirst().get().replace("sample3-vulnerable-hospital", "hospital"),
                fromZip.lines().findFirst().get(), "same result, titled after the zip");
    }

    @Test
    void onlyBuildFilesAreExtracted(@TempDir Path tmp) throws Exception {
        Path zip = tmp.resolve("mixed.zip");
        try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(zip))) {
            for (String name : List.of("a/pom.xml", "a/src/Main.java", "a/run.sh", "b/package.json")) {
                out.putNextEntry(new ZipEntry(name));
                out.write("<project/>".getBytes());
                out.closeEntry();
            }
        }
        Path dir = ZipInput.extract(zip);
        try (Stream<Path> files = Files.walk(dir)) {
            assertEquals(2, files.filter(Files::isRegularFile).count());
        } finally {
            ZipInput.deleteQuietly(dir);
        }
        assertFalse(Files.exists(dir.getParent()), "the temp folder is removed too");
    }

    @Test
    void zipSlipIsRefused(@TempDir Path tmp) throws Exception {
        Path zip = tmp.resolve("evil.zip");
        try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(zip))) {
            out.putNextEntry(new ZipEntry("../../outside/pom.xml"));
            out.write("<project/>".getBytes());
            out.closeEntry();
        }
        IOException e = assertThrows(IOException.class, () -> ZipInput.extract(zip));
        assertTrue(e.getMessage().contains("unsafe path"), e.getMessage());
    }

    @Test
    void notAZipIsAUsageError(@TempDir Path tmp) throws Exception {
        Path fake = Files.writeString(tmp.resolve("broken.zip"), "this is not a zip");
        assertEquals(CliRunner.ERROR, new CliRunner(new PrintStream(new ByteArrayOutputStream()),
                new PrintStream(new ByteArrayOutputStream())).run(new String[]{"--cli", fake.toString()}));
    }
}

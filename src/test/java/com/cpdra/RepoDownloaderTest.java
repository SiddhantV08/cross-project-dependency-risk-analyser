package com.cpdra;

import com.cpdra.cli.CliRunner;
import com.cpdra.util.HttpTransport;
import com.cpdra.util.RepoDownloader;
import com.cpdra.util.ZipInput;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.*;

/** GitHub / .zip links. A fake transport plays GitHub: no network in tests. */
class RepoDownloaderTest {

    /** sample3 zipped the way GitHub does it: one top folder "owner-repo-<commit>". */
    private static byte[] githubZip() throws IOException {
        Path sample = Path.of("samples", "sample3-vulnerable-hospital");
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream out = new ZipOutputStream(bytes); Stream<Path> files = Files.walk(sample)) {
            for (Path f : (Iterable<Path>) files::iterator) {
                if (!Files.isRegularFile(f)) continue;
                out.putNextEntry(new ZipEntry("acme-hospital-1a2b3c/" + sample.relativize(f).toString().replace('\\', '/')));
                out.write(Files.readAllBytes(f));
                out.closeEntry();
            }
        }
        return bytes.toByteArray();
    }

    /** Serves one URL; records requests and headers. */
    static final class FakeGitHub implements HttpTransport {
        final Map<String, byte[]> files;
        final List<String> requests = new ArrayList<>();

        FakeGitHub(Map<String, byte[]> files) {
            this.files = files;
        }

        @Override
        public byte[] get(String url) {
            requests.add(url);
            return files.get(url);
        }

        @Override
        public byte[] postJson(String url, String json) throws IOException {
            throw new IOException("not expected");
        }
    }

    @Test
    void understandsLinkShapes() {
        RepoDownloader.Target t = RepoDownloader.parse("https://github.com/acme/hospital");
        assertEquals("acme/hospital", t.displayName());
        assertEquals("https://api.github.com/repos/acme/hospital/zipball", t.downloadUrl());
        assertEquals("", t.subPath());
        assertEquals(t.downloadUrl(), RepoDownloader.parse("github.com/acme/hospital.git").downloadUrl());
        assertEquals(t.downloadUrl(), RepoDownloader.parse("git@github.com:acme/hospital.git").downloadUrl());
        assertEquals(t.downloadUrl(), RepoDownloader.parse("https://github.com/acme/hospital/").downloadUrl());

        RepoDownloader.Target sub = RepoDownloader.parse("https://github.com/acme/hospital/tree/dev/services/lab");
        assertEquals("https://api.github.com/repos/acme/hospital/zipball/dev", sub.downloadUrl());
        assertEquals("services/lab", sub.subPath());
        assertEquals("services", RepoDownloader.parse("https://github.com/acme/hospital/blob/main/services/pom.xml").subPath());

        RepoDownloader.Target zip = RepoDownloader.parse("https://example.org/dl/shop.zip");
        assertFalse(zip.github());
        assertEquals("shop.zip", zip.displayName());

        for (String bad : List.of("http://example.org/shop.zip", "https://example.org/page", "https://github.com/acme",
                "https://github.com/acme/hospital/issues/3", "https://github.com/acme/hospital/tree/main/../../x",
                "https://user:pw@github.com/acme/hospital", "ftp://github.com/a/b", "https://github.com/a$/b")) {
            assertThrows(IllegalArgumentException.class, () -> RepoDownloader.parse(bad), bad);
        }
        assertTrue(RepoDownloader.isLink("github.com/a/b"));
        assertFalse(RepoDownloader.isLink("samples/sample1-healthy-shop"));
        assertFalse(RepoDownloader.isLink("C:\\projects\\shop"));
    }

    @Test
    void downloadsUnpacksAndCleansUp() throws Exception {
        FakeGitHub gh = new FakeGitHub(Map.of("https://api.github.com/repos/acme/hospital/zipball", githubZip()));
        RepoDownloader.Fetched f = RepoDownloader.fetch(RepoDownloader.parse("https://github.com/acme/hospital"), gh);
        try {
            assertEquals("hospital", f.folder().getFileName().toString(), "reports are titled after the repository");
            try (Stream<Path> poms = Files.walk(f.folder())) {
                assertEquals(4, poms.filter(p -> p.getFileName().toString().equals("pom.xml")).count());
            }
        } finally {
            ZipInput.deleteQuietly(f.cleanup());
        }
        assertFalse(Files.exists(f.cleanup()));
    }

    @Test
    void subFolderAndMissingThings() throws Exception {
        FakeGitHub gh = new FakeGitHub(Map.of("https://api.github.com/repos/acme/hospital/zipball/main", githubZip()));
        RepoDownloader.Fetched f = RepoDownloader.fetch(
                RepoDownloader.parse("https://github.com/acme/hospital/tree/main/lab-service"), gh);
        try {
            assertTrue(Files.isRegularFile(f.folder().resolve("pom.xml")));
        } finally {
            ZipInput.deleteQuietly(f.cleanup());
        }
        IOException noFolder = assertThrows(IOException.class, () -> RepoDownloader.fetch(
                RepoDownloader.parse("https://github.com/acme/hospital/tree/main/nope"), gh));
        assertTrue(noFolder.getMessage().contains("nope"));
        IOException noRepo = assertThrows(IOException.class, () -> RepoDownloader.fetch(
                RepoDownloader.parse("https://github.com/acme/other"), gh));
        assertTrue(noRepo.getMessage().contains("not found"), noRepo.getMessage());
    }

    @Test
    void cliAnalysesALink() throws Exception {
        FakeGitHub gh = new FakeGitHub(Map.of("https://api.github.com/repos/acme/hospital/zipball", githubZip()));
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        int code = new CliRunner(new PrintStream(out, true), new PrintStream(new ByteArrayOutputStream(), true))
                .withTransport(gh)
                .run(new String[]{"--cli", "https://github.com/acme/hospital", "--quiet", "--trials", "0", "--no-m2"});
        assertEquals(CliRunner.OK, code);
        assertTrue(out.toString().startsWith("=== hospital | 4 projects | overall score 89/100"), out.toString());
        assertEquals(1, gh.requests.size());
    }
}

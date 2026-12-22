package com.cpdra.util;

import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Stream;

/**
 * Analyse a project straight from a link: a GitHub repository (https://github.com/owner/repo, optionally
 * .../tree/branch/sub/folder) or any https link to a .zip.
 *
 * <p>GitHub repositories are downloaded as GitHub's own zip archive (no git needed), then unpacked with
 * {@link ZipInput}, so the same protections apply: only build files are written, zip slip is refused and
 * sizes are capped. Pasting a link is the user's explicit consent to that one download; the analysis itself
 * stays offline unless --online is also given. A GITHUB_TOKEN environment variable, if set, is sent to
 * api.github.com only (for private repositories and a higher rate limit).
 */
public final class RepoDownloader {

    /** Largest archive we download (GitHub's zip of a big monorepo can be hundreds of MB). */
    public static final long MAX_DOWNLOAD_BYTES = 500L * 1024 * 1024;

    private static final String NAME = "[A-Za-z0-9._-]+";

    /** What a link points to. {@code subPath} is a folder inside the repository ("" = everything). */
    public record Target(String displayName, String downloadUrl, String subPath, boolean github) {
    }

    /** The analysable folder, and the temp folder to delete afterwards. */
    public record Fetched(Path folder, Path cleanup, String displayName) {
    }

    private RepoDownloader() {
    }

    /** True if the text looks like a link rather than a local path. */
    public static boolean isLink(String text) {
        if (text == null) return false;
        String t = text.trim().toLowerCase(Locale.ROOT);
        return t.startsWith("https://") || t.startsWith("http://") || t.startsWith("github.com/")
                || t.startsWith("www.github.com/") || t.startsWith("git@github.com:");
    }

    /** Understands the link, or throws IllegalArgumentException with a message for the user. */
    public static Target parse(String link) {
        String t = link == null ? "" : link.trim();
        if (t.startsWith("git@github.com:")) t = "https://github.com/" + t.substring("git@github.com:".length());
        if (t.toLowerCase(Locale.ROOT).startsWith("github.com/") || t.toLowerCase(Locale.ROOT).startsWith("www.github.com/")) {
            t = "https://" + t;
        }
        URI uri;
        try {
            uri = new URI(t);
        } catch (URISyntaxException e) {
            throw new IllegalArgumentException("not a valid link: " + link);
        }
        String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if (uri.getUserInfo() != null) throw new IllegalArgumentException("links with a user name or password are not accepted");
        String path = uri.getPath() == null ? "" : uri.getPath();

        if (host.equals("github.com") || host.equals("www.github.com")) {
            if (!scheme.equals("https") && !scheme.equals("http")) throw new IllegalArgumentException("not a web link: " + link);
            List<String> parts = new ArrayList<>();
            for (String p : path.split("/")) if (!p.isEmpty()) parts.add(p);
            if (parts.size() < 2) throw new IllegalArgumentException("a GitHub link needs owner and repository: https://github.com/owner/repo");
            String owner = parts.get(0);
            String repo = parts.get(1).endsWith(".git") ? parts.get(1).substring(0, parts.get(1).length() - 4) : parts.get(1);
            if (!owner.matches(NAME) || !repo.matches(NAME)) throw new IllegalArgumentException("unexpected characters in " + link);
            String ref = null;
            String sub = "";
            if (parts.size() >= 4 && (parts.get(2).equals("tree") || parts.get(2).equals("blob"))) {
                ref = parts.get(3);
                sub = String.join("/", parts.subList(4, parts.size()));
                if (parts.get(2).equals("blob") && sub.contains("/")) sub = sub.substring(0, sub.lastIndexOf('/')); // a file: its folder
                else if (parts.get(2).equals("blob")) sub = "";
            } else if (parts.size() > 2) {
                throw new IllegalArgumentException("use the repository link, e.g. https://github.com/" + owner + "/" + repo
                        + " or .../tree/<branch>/<folder>");
            }
            for (String s : sub.split("/")) {
                if (s.equals("..") || s.equals(".")) throw new IllegalArgumentException("unsafe folder in link: " + sub);
            }
            String url = "https://api.github.com/repos/" + owner + "/" + repo + "/zipball"
                    + (ref == null ? "" : "/" + URLEncoder.encode(ref, StandardCharsets.UTF_8));
            return new Target(owner + "/" + repo, url, sub, true);
        }
        if (!scheme.equals("https")) throw new IllegalArgumentException("only https links are downloaded: " + link);
        if (host.isEmpty() || !path.toLowerCase(Locale.ROOT).endsWith(".zip")) {
            throw new IllegalArgumentException("supported links: a GitHub repository, or an https link to a .zip file");
        }
        String file = path.substring(path.lastIndexOf('/') + 1);
        return new Target(file, uri.toString(), "", false);
    }

    /** Downloads and unpacks the target. The caller must {@link ZipInput#deleteQuietly} {@code cleanup()}. */
    public static Fetched fetch(Target target, HttpTransport http) throws IOException {
        Path dir = Files.createTempDirectory("cpdra-dl-");
        String base = target.displayName().contains("/")
                ? target.displayName().substring(target.displayName().indexOf('/') + 1) : target.displayName();
        Path zip = dir.resolve(base.toLowerCase(Locale.ROOT).endsWith(".zip") ? base : base + ".zip");
        Map<String, String> headers = new LinkedHashMap<>();
        if (target.github()) {
            headers.put("Accept", "application/vnd.github+json");
            String token = System.getenv("GITHUB_TOKEN");
            if (token != null && !token.isBlank()) headers.put("Authorization", "Bearer " + token.trim());
        }
        Path root = null;
        try {
            boolean found;
            try {
                found = http.download(target.downloadUrl(), headers, zip, MAX_DOWNLOAD_BYTES);
            } catch (IOException e) {
                String m = String.valueOf(e.getMessage());
                if (target.github() && (m.contains("HTTP 403") || m.contains("HTTP 429"))) {
                    throw new IOException("GitHub refused the download (rate limit). Set a GITHUB_TOKEN environment "
                            + "variable and try again.", e);
                }
                throw e;
            }
            if (!found) {
                throw new IOException(target.github()
                        ? "GitHub repository or branch not found: " + target.displayName()
                          + " (private repositories need a GITHUB_TOKEN environment variable)"
                        : "nothing found at " + target.downloadUrl());
            }
            root = ZipInput.extract(zip);
            Path folder = root;
            if (!target.subPath().isEmpty()) {
                // GitHub archives have one top folder ("owner-repo-<commit>"); the sub-path is inside it
                Path top = singleChild(root);
                Path sub = (top == null ? root : top).resolve(target.subPath()).normalize();
                if (!sub.startsWith(root) || !Files.isDirectory(sub)) {
                    throw new IOException("folder \"" + target.subPath() + "\" has no build files in " + target.displayName());
                }
                folder = sub;
            }
            return new Fetched(folder, root, target.displayName());
        } catch (IOException | RuntimeException e) {
            ZipInput.deleteQuietly(root);
            throw e;
        } finally {
            Files.deleteIfExists(zip);
            Files.deleteIfExists(dir);
        }
    }

    private static Path singleChild(Path dir) throws IOException {
        try (Stream<Path> s = Files.list(dir)) {
            List<Path> children = s.toList();
            return children.size() == 1 && Files.isDirectory(children.get(0)) ? children.get(0) : null;
        }
    }
}

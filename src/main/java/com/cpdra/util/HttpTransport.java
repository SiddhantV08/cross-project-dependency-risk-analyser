package com.cpdra.util;

import java.io.IOException;

/**
 * The only door to the network. Online features (Maven Central, OSV.dev, CISA KEV, EPSS) go through it,
 * so tests can plug in a fake that serves recorded files and never touch the network.
 *
 * Design pattern: Strategy (swap the real HTTP client for a fake).
 */
public interface HttpTransport {

    /** GET. Returns the body, or null for 404 Not Found. Other failures throw IOException. */
    byte[] get(String url) throws IOException;

    /** POST a JSON body. Returns the response body. */
    byte[] postJson(String url, String json) throws IOException;

    /**
     * Downloads a (possibly large) file to {@code target}, sending extra headers. Returns false for 404.
     * Fails if the body is larger than {@code maxBytes}. The default reads it with {@link #get} (fine for fakes).
     */
    default boolean download(String url, java.util.Map<String, String> headers, java.nio.file.Path target,
                             long maxBytes) throws IOException {
        byte[] body = get(url);
        if (body == null) return false;
        if (body.length > maxBytes) throw new IOException("download larger than " + (maxBytes >> 20) + " MB");
        java.nio.file.Files.write(target, body);
        return true;
    }

    /** POST with extra headers; returns status code and body whatever the status (callers read API errors). */
    default Response post(String url, java.util.Map<String, String> headers, String json) throws IOException {
        return new Response(200, postJson(url, json));
    }

    record Response(int status, byte[] body) {
    }

    /** A transport that refuses every request (used when the app runs offline). */
    HttpTransport OFFLINE = new HttpTransport() {
        @Override
        public byte[] get(String url) throws IOException {
            throw new IOException("offline mode: no network access (use --online)");
        }

        @Override
        public byte[] postJson(String url, String json) throws IOException {
            throw new IOException("offline mode: no network access (use --online)");
        }

        @Override
        public Response post(String url, java.util.Map<String, String> headers, String json) throws IOException {
            throw new IOException("offline mode: no network access");
        }
    };
}

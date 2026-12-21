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
    };
}

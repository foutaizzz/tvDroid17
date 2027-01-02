package com.tvdroid17;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.concurrent.ScheduledFuture;

/**
 * Shared core for the bounded HTTPS fetches: one absolute deadline (including the header wait),
 * a watchdog that disconnects a stalled connection even while headers are arriving, an
 * interruptible read loop and a registry of live connections so callers can abort everything at
 * once. Each client keeps its own policy on top of this skeleton — redirect handling, status
 * mapping and payload limits — instead of duplicating the machinery.
 */
final class HttpSupport {
    private static final int BUFFER = 8_192;
    /** Maximum number of manual redirect hops, matching the previous Cinemeta allowance. */
    private static final int MAX_REDIRECTS = 3;

    private final Set<HttpURLConnection> live = Collections.synchronizedSet(new LinkedHashSet<>());

    /** Validation hook for manually followed redirects; called for every hop including the first. */
    interface Guard { boolean permit(String url); }

    /** Extra cooperative cancellation signal, checked in the read loop (e.g. WeatherClient's closed flag). */
    interface Probe { boolean cancelled(); }

    static final class Options {
        private final String label;
        private long deadlineMs;
        private long maxBytes;
        private String accept;
        private String authorization;
        private int connectMaxMs;
        private int readMaxMs;
        private boolean followRedirects = true;
        private Guard guard;
        private Probe probe;

        private Options(String label) { this.label = label; }

        static Options of(String label) { return new Options(label); }
        Options deadline(long millis) { deadlineMs = millis; return this; }
        Options maxBytes(long bytes) { maxBytes = bytes; return this; }
        Options accept(String value) { accept = value; return this; }
        Options authorization(String value) { authorization = value; return this; }
        Options connectMax(int millis) { connectMaxMs = millis; return this; }
        Options readMax(int millis) { readMaxMs = millis; return this; }
        /** False sets {@code setInstanceFollowRedirects(false)}; true keeps the platform default. */
        Options followRedirects(boolean value) { followRedirects = value; return this; }
        /** A guard validates every hop and switches redirect handling to the manual loop. */
        Options guard(Guard value) { guard = value; followRedirects = false; return this; }
        Options probe(Probe value) { probe = value; return this; }
    }

    static final class Response {
        final int status;
        final String contentType;
        final byte[] bytes;

        Response(int status, String contentType, byte[] bytes) {
            this.status = status;
            this.contentType = contentType;
            this.bytes = bytes;
        }
    }

    /** Disconnects every live connection owned by this support. */
    void cancel() {
        synchronized (live) {
            for (HttpURLConnection connection : live) connection.disconnect();
            live.clear();
        }
    }

    /**
     * Performs a GET and returns the status, content type and body. Manual redirect hops (when a
     * {@link Guard} is set) re-validate every intermediate Location, so a permitted first URL
     * cannot bounce the reader onto an arbitrary host. Exception messages use the options label.
     */
    Response execute(String address, Options options) throws IOException {
        // One absolute deadline for the whole request, redirects included: each hop's socket
        // timeout is clamped to the remaining budget and the watchdog fires at the same instant.
        long deadline = System.nanoTime() + options.deadlineMs * 1_000_000L;
        int hop = 0;
        while (true) {
            if (Thread.currentThread().isInterrupted()) throw new IOException("Cancelled");
            if (options.guard != null && !options.guard.permit(address)) throw new IOException("Unsupported artwork source");
            URL url = new URL(address);
            HttpURLConnection connection = (HttpURLConnection) url.openConnection();
            live.add(connection);
            long remainingMs = Math.max(1L, (deadline - System.nanoTime()) / 1_000_000L);
            ScheduledFuture<?> watchdog = HttpWatchdog.disconnectAfter(connection, remainingMs);
            try {
                connection.setUseCaches(false);
                if (options.guard != null || !options.followRedirects) connection.setInstanceFollowRedirects(false);
                connection.setConnectTimeout(remainingTimeout(deadline, options.connectMaxMs, options.label));
                connection.setReadTimeout(remainingTimeout(deadline, options.readMaxMs, options.label));
                if (options.accept != null) connection.setRequestProperty("Accept", options.accept);
                if (options.authorization != null) connection.setRequestProperty("Authorization", options.authorization);
                connection.setRequestProperty("Cache-Control", "no-store");
                int status = connection.getResponseCode();
                if (options.guard != null && status >= 300 && status < 400) {
                    String location = connection.getHeaderField("Location");
                    if (location == null) throw new IOException("Invalid redirect");
                    if (++hop > MAX_REDIRECTS) throw new IOException("Too many redirects");
                    address = new URL(url, location).toString();
                    continue;
                }
                if (status >= 400) {
                    // getInputStream() throws on >= 400, so error bodies are unreadable here;
                    // callers only need the status (retry policy, French/English fallback).
                    return new Response(status, connection.getContentType(), new byte[0]);
                }
                if (connection.getContentLengthLong() > options.maxBytes) throw new IOException("Response too large");
                return new Response(status, connection.getContentType(), readBody(connection, deadline, options));
            } finally {
                watchdog.cancel(false);
                connection.disconnect();
                live.remove(connection);
            }
        }
    }

    private byte[] readBody(HttpURLConnection connection, long deadline, Options options) throws IOException {
        try (InputStream input = connection.getInputStream();
                ByteArrayOutputStream bytes = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[BUFFER];
            int count;
            while (true) {
                connection.setReadTimeout(remainingTimeout(deadline, options.readMaxMs, options.label));
                count = input.read(buffer);
                if (count == -1) break;
                if (Thread.currentThread().isInterrupted()) throw new IOException("Cancelled");
                if (options.probe != null && options.probe.cancelled()) throw new IOException("Cancelled");
                if (System.nanoTime() >= deadline) throw new IOException(options.label + " response deadline exceeded");
                if (bytes.size() + count > options.maxBytes) throw new IOException("Response too large");
                bytes.write(buffer, 0, count);
            }
            return bytes.toByteArray();
        }
    }

    /** Clamps a socket timeout to what remains of the absolute budget; the label names the caller in errors. */
    static int remainingTimeout(long deadline, int maximum, String label) throws IOException {
        long remaining = deadline - System.nanoTime();
        if (remaining <= 0) throw new IOException(label + " response deadline exceeded");
        long millis = Math.max(1L, (remaining + 999_999L) / 1_000_000L);
        return (int) Math.min(maximum, millis);
    }
}

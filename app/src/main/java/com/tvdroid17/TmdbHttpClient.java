package com.tvdroid17;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.concurrent.ScheduledFuture;
import java.util.function.Supplier;
import org.json.JSONObject;

/** Bounded TMDB JSON requests with one fresh-connection retry and scoped cancellation. */
final class TmdbHttpClient {
    private static final int MAX_RESPONSE = 512 * 1024;
    private static final long DEFAULT_DEADLINE_MS = 12_000L;
    private final Supplier<String> token;
    private final long deadlineMs;
    private final Set<HttpURLConnection> connections = Collections.synchronizedSet(new LinkedHashSet<>());

    TmdbHttpClient(Supplier<String> token) {
        this(token, DEFAULT_DEADLINE_MS);
    }

    TmdbHttpClient(Supplier<String> token, long deadlineMs) {
        this.token = token;
        this.deadlineMs = deadlineMs;
    }

    /** HTTP error status; 4xx responses are definitive and are never retried. */
    static final class HttpStatusException extends IOException {
        final int status;
        HttpStatusException(int status) {
            super("TMDB HTTP " + status);
            this.status = status;
        }
    }

    JSONObject get(String address) throws IOException {
        if (Thread.currentThread().isInterrupted()) throw new IOException("Cancelled");
        try {
            return open(address);
        } catch (IOException failed) {
            // A client error (bad token, unknown title) would fail identically on retry.
            if (failed instanceof HttpStatusException
                    && ((HttpStatusException) failed).status >= 400
                    && ((HttpStatusException) failed).status < 500) throw failed;
            if (Thread.currentThread().isInterrupted()) throw failed;
            return open(address);
        }
    }

    void cancel() {
        synchronized (connections) {
            for (HttpURLConnection connection : connections) connection.disconnect();
            connections.clear();
        }
    }

    private JSONObject open(String address) throws IOException {
        HttpURLConnection connection = (HttpURLConnection) new URL(address).openConnection();
        connections.add(connection);
        long deadline = System.nanoTime() + deadlineMs * 1_000_000L;
        ScheduledFuture<?> watchdog = HttpWatchdog.disconnectAfter(connection, deadlineMs);
        try {
            connection.setRequestMethod("GET");
            connection.setUseCaches(false);
            connection.setConnectTimeout(remainingTimeout(deadline, 4_000));
            connection.setReadTimeout(remainingTimeout(deadline, 6_000));
            connection.setRequestProperty("Accept", "application/json");
            connection.setRequestProperty("Authorization", "Bearer " + token.get());
            connection.setRequestProperty("Cache-Control", "no-store");
            int status = connection.getResponseCode();
            if (status != HttpURLConnection.HTTP_OK) throw new HttpStatusException(status);
            if (connection.getContentLengthLong() > MAX_RESPONSE) throw new IOException("TMDB response too large");
            try (InputStream input = connection.getInputStream();
                    ByteArrayOutputStream bytes = new ByteArrayOutputStream()) {
                byte[] buffer = new byte[8_192];
                int count;
                while (true) {
                    connection.setReadTimeout(remainingTimeout(deadline, 6_000));
                    count = input.read(buffer);
                    if (count == -1) break;
                    if (Thread.currentThread().isInterrupted()) throw new IOException("Cancelled");
                    if (System.nanoTime() >= deadline) throw new IOException("TMDB response deadline exceeded");
                    if (bytes.size() + count > MAX_RESPONSE) throw new IOException("TMDB response too large");
                    bytes.write(buffer, 0, count);
                }
                return new JSONObject(new String(bytes.toByteArray(), StandardCharsets.UTF_8));
            } catch (Exception invalid) {
                if (invalid instanceof IOException) throw (IOException) invalid;
                throw new IOException("Invalid TMDB response", invalid);
            }
        } finally {
            watchdog.cancel(false);
            connection.disconnect();
            connections.remove(connection);
        }
    }

    private static int remainingTimeout(long deadline, int maximum) throws IOException {
        long remaining = deadline - System.nanoTime();
        if (remaining <= 0) throw new IOException("TMDB response deadline exceeded");
        long millis = Math.max(1L, (remaining + 999_999L) / 1_000_000L);
        return (int) Math.min(maximum, millis);
    }
}

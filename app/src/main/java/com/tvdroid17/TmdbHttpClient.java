package com.tvdroid17;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.function.Supplier;
import org.json.JSONObject;

/** Bounded TMDB JSON requests with one fresh-connection retry and scoped cancellation. */
final class TmdbHttpClient {
    private static final int MAX_RESPONSE = 512 * 1024;
    private static final long DEFAULT_DEADLINE_MS = 12_000L;
    private final Supplier<String> token;
    private final long deadlineMs;
    private final HttpSupport http = new HttpSupport();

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
        http.cancel();
    }

    private JSONObject open(String address) throws IOException {
        HttpSupport.Options options = HttpSupport.Options.of("TMDB")
                .deadline(deadlineMs)
                .maxBytes(MAX_RESPONSE)
                .accept("application/json")
                .authorization("Bearer " + token.get())
                .connectMax(4_000)
                .readMax(6_000)
                // Redirects keep the platform default handling, as before this refactor.
                .followRedirects(true);
        HttpSupport.Response response = http.execute(address, options);
        if (response.status != 200) throw new HttpStatusException(response.status);
        try {
            return new JSONObject(new String(response.bytes, StandardCharsets.UTF_8));
        } catch (Exception invalid) {
            throw new IOException("Invalid TMDB response", invalid);
        }
    }
}

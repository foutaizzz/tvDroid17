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
import java.util.function.Supplier;
import org.json.JSONObject;

/** Bounded TMDB JSON requests with one fresh-connection retry and scoped cancellation. */
final class TmdbHttpClient {
    private static final int MAX_RESPONSE = 512 * 1024;
    private final Supplier<String> token;
    private final Set<HttpURLConnection> connections = Collections.synchronizedSet(new LinkedHashSet<>());

    TmdbHttpClient(Supplier<String> token) {
        this.token = token;
    }

    JSONObject get(String address) throws IOException {
        if (Thread.currentThread().isInterrupted()) throw new IOException("Cancelled");
        try {
            return open(address);
        } catch (IOException failed) {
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
        try {
            connection.setRequestMethod("GET");
            connection.setUseCaches(false);
            connection.setConnectTimeout(4_000);
            connection.setReadTimeout(6_000);
            connection.setRequestProperty("Accept", "application/json");
            connection.setRequestProperty("Authorization", "Bearer " + token.get());
            connection.setRequestProperty("Cache-Control", "no-store");
            int status = connection.getResponseCode();
            if (status != HttpURLConnection.HTTP_OK) throw new IOException("TMDB HTTP " + status);
            if (connection.getContentLengthLong() > MAX_RESPONSE) throw new IOException("TMDB response too large");
            try (InputStream input = connection.getInputStream();
                    ByteArrayOutputStream bytes = new ByteArrayOutputStream()) {
                byte[] buffer = new byte[8_192];
                int count;
                while ((count = input.read(buffer)) != -1) {
                    if (Thread.currentThread().isInterrupted()) throw new IOException("Cancelled");
                    if (bytes.size() + count > MAX_RESPONSE) throw new IOException("TMDB response too large");
                    bytes.write(buffer, 0, count);
                }
                return new JSONObject(new String(bytes.toByteArray(), StandardCharsets.UTF_8));
            } catch (Exception invalid) {
                if (invalid instanceof IOException) throw (IOException) invalid;
                throw new IOException("Invalid TMDB response", invalid);
            }
        } finally {
            connection.disconnect();
            connections.remove(connection);
        }
    }
}

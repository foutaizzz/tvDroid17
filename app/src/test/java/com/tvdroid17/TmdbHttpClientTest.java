package com.tvdroid17;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.json.JSONObject;
import org.junit.Test;

public class TmdbHttpClientTest {
    @Test public void readsJsonAndSendsTheExpectedHeaders() throws Exception {
        AtomicReference<String> headers = new AtomicReference<>();
        try (Server server = new Server((request, call) -> {
            headers.set(request);
            return new Reply(200, "{\"id\":17}");
        })) {
            JSONObject result = new TmdbHttpClient(() -> "local-token").get(server.url());
            assertEquals(17, result.getInt("id"));
            assertTrue(headers.get().contains("Authorization: Bearer local-token"));
            assertTrue(headers.get().contains("Cache-Control: no-store"));
        }
    }

    @Test public void retriesOnceWithAFreshRequest() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        try (Server server = new Server((request, call) -> {
            calls.incrementAndGet();
            return call == 1 ? new Reply(503, "unavailable") : new Reply(200, "{\"ok\":true}");
        })) {
            JSONObject result = new TmdbHttpClient(() -> "token").get(server.url());
            assertTrue(result.getBoolean("ok"));
            assertEquals(2, calls.get());
        }
    }

    @Test public void invalidJsonBecomesAnIOException() throws Exception {
        try (Server server = new Server((request, call) -> new Reply(200, "not-json"))) {
            new TmdbHttpClient(() -> "token").get(server.url());
            fail("Invalid JSON must not be returned as a title");
        } catch (IOException expected) {
            assertTrue(expected.getMessage().contains("Invalid TMDB response"));
        }
    }

    private static final class Reply {
        final int status;
        final String body;
        Reply(int status, String body) { this.status = status; this.body = body; }
    }

    private interface Handler {
        Reply reply(String headers, int call);
    }

    /** Minimal local HTTP server: JVM tests need no Android device or external test library. */
    private static final class Server implements AutoCloseable {
        private final ServerSocket socket;
        private final Handler handler;
        private final AtomicInteger calls = new AtomicInteger();
        private volatile boolean closed;

        Server(Handler handler) throws IOException {
            this.handler = handler;
            socket = new ServerSocket(0, 10, InetAddress.getByName("127.0.0.1"));
            Thread thread = new Thread(this::serve);
            thread.setDaemon(true);
            thread.start();
        }

        String url() {
            return "http://127.0.0.1:" + socket.getLocalPort() + "/title";
        }

        private void serve() {
            while (!closed) {
                try (Socket client = socket.accept()) {
                    BufferedReader reader = new BufferedReader(new InputStreamReader(
                            client.getInputStream(), StandardCharsets.UTF_8));
                    StringBuilder headers = new StringBuilder();
                    String line;
                    while ((line = reader.readLine()) != null && !line.isEmpty()) {
                        headers.append(line).append('\n');
                    }
                    Reply reply = handler.reply(headers.toString(), calls.incrementAndGet());
                    byte[] body = reply.body.getBytes(StandardCharsets.UTF_8);
                    OutputStream output = client.getOutputStream();
                    output.write(("HTTP/1.1 " + reply.status + " Test\r\nContent-Length: " + body.length
                            + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.UTF_8));
                    output.write(body);
                    output.flush();
                } catch (IOException unavailable) {
                    if (!closed) throw new RuntimeException(unavailable);
                }
            }
        }

        @Override public void close() throws IOException {
            closed = true;
            socket.close();
        }
    }
}

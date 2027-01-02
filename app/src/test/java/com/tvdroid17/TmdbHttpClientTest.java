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
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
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
            JSONObject result = new TmdbHttpClient(() -> "local-token", 12_000, "http://127.0.0.1").get(server.url());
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
            JSONObject result = new TmdbHttpClient(() -> "token", 12_000, "http://127.0.0.1").get(server.url());
            assertTrue(result.getBoolean("ok"));
            assertEquals(2, calls.get());
        }
    }

    @Test public void serverErrorIsRetriedOnceThenSurfaces() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        try (Server server = new Server((request, call) -> {
            calls.incrementAndGet();
            return new Reply(503, "unavailable");
        })) {
            try {
                new TmdbHttpClient(() -> "token", 12_000, "http://127.0.0.1").get(server.url());
                fail("A persistent 503 must surface as HttpStatusException");
            } catch (TmdbHttpClient.HttpStatusException expected) {
                assertEquals(503, expected.status);
            }
            assertEquals("A server error is retried exactly once", 2, calls.get());
        }
    }

    @Test public void invalidJsonBecomesAnIOException() throws Exception {
        try (Server server = new Server((request, call) -> new Reply(200, "not-json"))) {
            new TmdbHttpClient(() -> "token", 12_000, "http://127.0.0.1").get(server.url());
            fail("Invalid JSON must not be returned as a title");
        } catch (IOException expected) {
            assertTrue(expected.getMessage().contains("Invalid TMDB response"));
        }
    }

    @Test public void rejects4xxWithoutRetrying() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        try (Server server = new Server((request, call) -> {
            calls.incrementAndGet();
            return new Reply(401, "bad token");
        })) {
            try {
                new TmdbHttpClient(() -> "bad-token", 12_000, "http://127.0.0.1").get(server.url());
                fail("A 401 must surface as HttpStatusException");
            } catch (TmdbHttpClient.HttpStatusException expected) {
                assertEquals(401, expected.status);
            }
            assertEquals("A client error must never be retried", 1, calls.get());
        }
    }

    @Test public void rejects404WithoutRetrying() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        try (Server server = new Server((request, call) -> {
            calls.incrementAndGet();
            return new Reply(404, "unknown title");
        })) {
            try {
                new TmdbHttpClient(() -> "token", 12_000, "http://127.0.0.1").get(server.url());
                fail("A 404 must surface as HttpStatusException");
            } catch (TmdbHttpClient.HttpStatusException expected) {
                assertEquals(404, expected.status);
            }
            assertEquals(1, calls.get());
        }
    }

    @Test public void slowResponseIsBoundedByAnAbsoluteDeadline() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        CountDownLatch secondCall = new CountDownLatch(1);
        try (Server server = new Server((request, call) -> {
            if (calls.incrementAndGet() == 2) secondCall.countDown();
            return new Reply(200, "{}", 150);
        })) {
            long started = System.nanoTime();
            try {
                new TmdbHttpClient(() -> "token", 100, "http://127.0.0.1").get(server.url());
                fail("A slow response must reach its deadline");
            } catch (IOException expected) {
                long elapsedMs = (System.nanoTime() - started) / 1_000_000L;
                assertTrue("Deadline must stop both attempts promptly", elapsedMs < 5_000);
                assertTrue("The retry must reach the server", secondCall.await(2, TimeUnit.SECONDS));
                assertEquals(2, calls.get());
            }
        }
    }

    @Test public void slowHeadersAreDisconnectedAtTheAbsoluteDeadline() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        CountDownLatch secondCall = new CountDownLatch(1);
        try (Server server = new Server((request, call) -> {
            if (calls.incrementAndGet() == 2) secondCall.countDown();
            return new Reply(200, "{}", 0, 50);
        })) {
            long started = System.nanoTime();
            try {
                new TmdbHttpClient(() -> "token", 120, "http://127.0.0.1").get(server.url());
                fail("Slow response headers must reach the watchdog deadline");
            } catch (IOException expected) {
                long elapsedMs = (System.nanoTime() - started) / 1_000_000L;
                assertTrue("The watchdog must abort both attempts", elapsedMs < 5_000);
                assertTrue("The retry must reach the server", secondCall.await(2, TimeUnit.SECONDS));
                assertEquals(2, calls.get());
            }
        }
    }

    private static final class Reply {
        final int status;
        final String body;
        final long byteDelayMs;
        final long headerDelayMs;
        Reply(int status, String body) { this(status, body, 0); }
        Reply(int status, String body, long byteDelayMs) { this(status, body, byteDelayMs, 0); }
        Reply(int status, String body, long byteDelayMs, long headerDelayMs) {
            this.status = status; this.body = body; this.byteDelayMs = byteDelayMs;
            this.headerDelayMs = headerDelayMs;
        }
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
                    byte[] responseHeaders = ("HTTP/1.1 " + reply.status + " Test\r\nContent-Length: " + body.length
                            + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.UTF_8);
                    for (byte value : responseHeaders) {
                        output.write(value);
                        output.flush();
                        if (!pause(reply.headerDelayMs)) return;
                    }
                    for (byte value : body) {
                        output.write(value);
                        output.flush();
                        if (!pause(reply.byteDelayMs)) return;
                    }
                } catch (IOException unavailable) {
                    // A deadline can disconnect the client before the test server finishes writing.
                }
            }
        }

        private boolean pause(long delayMs) {
            if (delayMs <= 0) return true;
            try { Thread.sleep(delayMs); return true; }
            catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                return false;
            }
        }

        @Override public void close() throws IOException {
            closed = true;
            socket.close();
        }
    }
}

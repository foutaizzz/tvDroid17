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
import org.junit.Test;

/** Behaviour of the shared fetch skeleton: redirects, hop allowlist and payload cap. */
public class HttpSupportTest {
    @Test public void followsManualRedirectsWithinTheGuard() throws Exception {
        try (Server server = new Server(path -> path.equals("/a") ? Reply.redirect("/b") : Reply.ok("payload"))) {
            HttpSupport support = new HttpSupport();
            HttpSupport.Options options = HttpSupport.Options.of("Test")
                    .deadline(5_000).maxBytes(1024).connectMax(2_000).readMax(2_000)
                    .guard(url -> url.contains("127.0.0.1"));
            HttpSupport.Response response = support.execute(server.url("/a"), options);
            assertEquals(200, response.status);
            assertEquals("payload", new String(response.bytes, StandardCharsets.UTF_8));
        }
    }

    @Test public void refusesRedirectsOutsideTheGuard() throws Exception {
        try (Server server = new Server(path -> Reply.redirect(path.equals("/a") ? "/evil" : "/b"))) {
            HttpSupport support = new HttpSupport();
            HttpSupport.Options options = HttpSupport.Options.of("Test")
                    .deadline(5_000).maxBytes(1024).connectMax(2_000).readMax(2_000)
                    // Only the first hop is permitted: the redirect must be rejected before connecting.
                    .guard(url -> url.endsWith("/a"));
            try {
                support.execute(server.url("/a"), options);
                fail("A redirect to a disallowed target must be refused");
            } catch (IOException expected) {
                assertTrue(expected.getMessage().contains("Unsupported artwork source"));
            }
        }
    }

    @Test public void refusesTooManyRedirects() throws Exception {
        try (Server server = new Server(path -> Reply.redirect("/" + (increment(path))))) {
            HttpSupport support = new HttpSupport();
            HttpSupport.Options options = HttpSupport.Options.of("Test")
                    .deadline(5_000).maxBytes(1024).connectMax(2_000).readMax(2_000)
                    .guard(url -> url.contains("127.0.0.1"));
            try {
                support.execute(server.url("/0"), options);
                fail("A redirect loop must be bounded");
            } catch (IOException expected) {
                assertTrue(expected.getMessage().contains("Too many redirects"));
            }
        }
    }

    @Test public void deadlineSpansRedirectHops() throws Exception {
        // First hop consumes most of the budget; the second hop must not get a fresh allowance.
        try (Server server = new Server(path -> path.equals("/a") ? Reply.redirect("/b", 800) : Reply.ok("payload", 800))) {
            HttpSupport support = new HttpSupport();
            HttpSupport.Options options = HttpSupport.Options.of("Test")
                    .deadline(1_200).maxBytes(1024).connectMax(2_000).readMax(2_000)
                    .guard(url -> url.contains("127.0.0.1"));
            try {
                support.execute(server.url("/a"), options);
                fail("The absolute deadline must span redirect hops");
            } catch (IOException expected) {
                // Expected: deadline exceeded while waiting for the second hop's headers.
            }
        }
    }

    @Test public void errorStatusIsReturnedNotThrown() throws Exception {
        try (Server server = new Server(path -> new Reply(404, "error-body"))) {
            HttpSupport support = new HttpSupport();
            HttpSupport.Options options = HttpSupport.Options.of("Test")
                    .deadline(5_000).maxBytes(1024).connectMax(2_000).readMax(2_000);
            HttpSupport.Response response = support.execute(server.url("/a"), options);
            assertEquals(404, response.status);
            assertEquals(0, response.bytes.length);
        }
    }

    @Test public void errorStatusFromRedirectTargetIsHonoured() throws Exception {
        try (Server server = new Server(path -> path.equals("/a") ? Reply.redirect("/missing")
                : new Reply(404, "gone"))) {
            HttpSupport support = new HttpSupport();
            HttpSupport.Options options = HttpSupport.Options.of("Test")
                    .deadline(5_000).maxBytes(1024).connectMax(2_000).readMax(2_000)
                    .guard(url -> url.contains("127.0.0.1"));
            HttpSupport.Response response = support.execute(server.url("/a"), options);
            assertEquals(404, response.status);
        }
    }

    @Test public void exactlyMaxBytesIsAccepted() throws Exception {
        String body = "x".repeat(1_024);
        try (Server server = new Server(path -> Reply.ok(body))) {
            HttpSupport support = new HttpSupport();
            HttpSupport.Options options = HttpSupport.Options.of("Test")
                    .deadline(5_000).maxBytes(1_024).connectMax(2_000).readMax(2_000);
            HttpSupport.Response response = support.execute(server.url("/a"), options);
            assertEquals(200, response.status);
            assertEquals(1_024, response.bytes.length);
        }
    }

    @Test public void chunkedBodyUnderTheCapIsReassembled() throws Exception {
        String body = "payload-chunked";
        try (Server server = new Server(path -> Reply.chunked(body))) {
            HttpSupport support = new HttpSupport();
            HttpSupport.Options options = HttpSupport.Options.of("Test")
                    .deadline(5_000).maxBytes(1_024).connectMax(2_000).readMax(2_000);
            HttpSupport.Response response = support.execute(server.url("/a"), options);
            assertEquals(200, response.status);
            assertEquals(body, new String(response.bytes, StandardCharsets.UTF_8));
        }
    }

    @Test public void chunkedBodyOverTheCapIsRefused() throws Exception {
        String body = "x".repeat(8_192);
        try (Server server = new Server(path -> Reply.chunked(body))) {
            HttpSupport support = new HttpSupport();
            HttpSupport.Options options = HttpSupport.Options.of("Test")
                    .deadline(5_000).maxBytes(1_024).connectMax(2_000).readMax(2_000);
            try {
                support.execute(server.url("/a"), options);
                fail("A chunked body over the cap must be refused");
            } catch (IOException expected) {
                assertTrue(expected.getMessage().contains("Response too large"));
            }
        }
    }

    @Test public void capsOversizedResponses() throws Exception {
        try (Server server = new Server(path -> Reply.ok("x".repeat(8_192)))) {
            HttpSupport support = new HttpSupport();
            HttpSupport.Options options = HttpSupport.Options.of("Test")
                    .deadline(5_000).maxBytes(1_024).connectMax(2_000).readMax(2_000);
            try {
                support.execute(server.url("/a"), options);
                fail("An oversized body must be refused");
            } catch (IOException expected) {
                assertTrue(expected.getMessage().contains("Response too large"));
            }
        }
    }

    private static int increment(String path) {
        return Integer.parseInt(path.substring(1)) + 1;
    }

    private static final class Reply {
        final int status;
        final String body;
        final String location;
        final long delayMs;
        final boolean chunked;

        private Reply(int status, String body, String location) {
            this(status, body, location, 0);
        }

        private Reply(int status, String body) {
            this(status, body, null);
        }

        private Reply(int status, String body, String location, long delayMs) {
            this(status, body, location, delayMs, false);
        }

        private Reply(int status, String body, String location, long delayMs, boolean chunked) {
            this.status = status; this.body = body; this.location = location;
            this.delayMs = delayMs; this.chunked = chunked;
        }

        static Reply ok(String body) { return new Reply(200, body, null); }
        static Reply ok(String body, long delayMs) { return new Reply(200, body, null, delayMs); }
        static Reply redirect(String location) { return new Reply(302, "", location); }
        static Reply redirect(String location, long delayMs) { return new Reply(302, "", location, delayMs); }
        static Reply chunked(String body) { return new Reply(200, body, null, 0, true); }
    }

    private interface Handler { Reply reply(String path); }

    /** Minimal local HTTP server: JVM tests need no Android device or external test library. */
    private static final class Server implements AutoCloseable {
        private final ServerSocket socket;
        private final Handler handler;
        private volatile boolean closed;

        Server(Handler handler) throws IOException {
            this.handler = handler;
            socket = new ServerSocket(0, 10, InetAddress.getByName("127.0.0.1"));
            Thread thread = new Thread(this::serve);
            thread.setDaemon(true);
            thread.start();
        }

        String url(String path) { return "http://127.0.0.1:" + socket.getLocalPort() + path; }

        private void serve() {
            while (!closed) {
                try (Socket client = socket.accept()) {
                    BufferedReader reader = new BufferedReader(new InputStreamReader(
                            client.getInputStream(), StandardCharsets.UTF_8));
                    String requestLine = reader.readLine();
                    if (requestLine == null) continue;
                    String path = requestLine.split(" ")[1];
                    String line;
                    while ((line = reader.readLine()) != null && !line.isEmpty()) { /* drain headers */ }
                    Reply reply = handler.reply(path);
                    if (reply.delayMs > 0) {
                        try { Thread.sleep(reply.delayMs); }
                        catch (InterruptedException interrupted) { continue; }
                    }
                    byte[] body = reply.body.getBytes(StandardCharsets.UTF_8);
                    OutputStream output = client.getOutputStream();
                    StringBuilder headers = new StringBuilder("HTTP/1.1 " + reply.status + " Test\r\n")
                            .append("Connection: close\r\n");
                    if (reply.location != null) headers.append("Location: ").append(reply.location).append("\r\n");
                    if (!reply.chunked) {
                        headers.append("Content-Length: ").append(body.length).append("\r\n");
                    } else {
                        headers.append("Transfer-Encoding: chunked\r\n");
                    }
                    output.write(headers.toString().getBytes(StandardCharsets.UTF_8));
                    output.write("\r\n".getBytes(StandardCharsets.UTF_8));
                    if (!reply.chunked) {
                        output.write(body);
                    } else {
                        // Two data chunks plus the terminating chunk; exercises the de-chunking path.
                        int split = Math.max(1, body.length / 2);
                        writeChunk(output, body, 0, split);
                        writeChunk(output, body, split, body.length - split);
                        output.write("0\r\n\r\n".getBytes(StandardCharsets.UTF_8));
                    }
                    output.flush();
                } catch (IOException unavailable) {
                    // A deadline can disconnect the client before the test server finishes writing.
                }
            }
        }

        private static void writeChunk(OutputStream output, byte[] body, int offset, int length) throws IOException {
            output.write(Integer.toHexString(length).getBytes(StandardCharsets.UTF_8));
            output.write("\r\n".getBytes(StandardCharsets.UTF_8));
            output.write(body, offset, length);
            output.write("\r\n".getBytes(StandardCharsets.UTF_8));
        }

        @Override public void close() throws IOException {
            closed = true;
            socket.close();
        }
    }
}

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

        private Reply(int status, String body, String location) {
            this.status = status; this.body = body; this.location = location;
        }

        static Reply ok(String body) { return new Reply(200, body, null); }
        static Reply redirect(String location) { return new Reply(302, "", location); }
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
                    byte[] body = reply.body.getBytes(StandardCharsets.UTF_8);
                    StringBuilder headers = new StringBuilder("HTTP/1.1 " + reply.status + " Test\r\n")
                            .append("Content-Length: ").append(body.length).append("\r\nConnection: close\r\n");
                    if (reply.location != null) headers.append("Location: ").append(reply.location).append("\r\n");
                    OutputStream output = client.getOutputStream();
                    output.write(headers.toString().getBytes(StandardCharsets.UTF_8));
                    output.write("\r\n".getBytes(StandardCharsets.UTF_8));
                    output.write(body);
                    output.flush();
                } catch (IOException unavailable) {
                    // A deadline can disconnect the client before the test server finishes writing.
                }
            }
        }

        @Override public void close() throws IOException {
            closed = true;
            socket.close();
        }
    }
}

package com.tvdroid17;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.net.HttpURLConnection;
import java.net.URL;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import org.junit.Test;

public class HttpWatchdogTest {
    @Test public void disconnectsAfterTheDeadline() throws Exception {
        FakeConnection connection = new FakeConnection();
        HttpWatchdog.disconnectAfter(connection, 10L);
        assertTrue("The watchdog must disconnect a stalled connection",
                connection.disconnected.await(2, TimeUnit.SECONDS));
    }

    @Test public void cancelledWatchdogNeverDisconnects() throws Exception {
        FakeConnection connection = new FakeConnection();
        ScheduledFuture<?> watchdog = HttpWatchdog.disconnectAfter(connection, 10_000L);
        watchdog.cancel(false);
        assertTrue(watchdog.isCancelled());
        assertEquals(1, connection.disconnected.getCount());
    }

    private static final class FakeConnection extends HttpURLConnection {
        final CountDownLatch disconnected = new CountDownLatch(1);
        FakeConnection() throws Exception { super(new URL("https://example.invalid/")); }
        @Override public void disconnect() { disconnected.countDown(); }
        @Override public boolean usingProxy() { return false; }
        @Override public void connect() { }
    }
}

package com.tvdroid17;

import java.net.HttpURLConnection;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * Process-wide daemon watchdog shared by the HTTP clients: disconnects a connection once its
 * deadline passes, even while response headers are still arriving, where read timeouts alone
 * cannot always interrupt a stalled socket. Cancellation removes the task from the queue so a
 * long session does not accumulate finished requests.
 */
final class HttpWatchdog {
    private static final ScheduledThreadPoolExecutor EXECUTOR = new ScheduledThreadPoolExecutor(1, runnable -> {
        Thread thread = new Thread(runnable, "http-deadline");
        thread.setDaemon(true);
        return thread;
    });
    static {
        EXECUTOR.setRemoveOnCancelPolicy(true);
    }

    private HttpWatchdog() { }

    /** Disconnects the connection after {@code delayMs}; cancel the returned future when done. */
    static ScheduledFuture<?> disconnectAfter(HttpURLConnection connection, long delayMs) {
        return EXECUTOR.schedule(connection::disconnect, delayMs, TimeUnit.MILLISECONDS);
    }
}

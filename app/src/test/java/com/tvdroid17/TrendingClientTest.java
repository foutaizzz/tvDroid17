package com.tvdroid17;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.io.IOException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import org.json.JSONObject;
import org.junit.Test;

public class TrendingClientTest {
    @Test public void onlyMoviesAndTvSeriesAreAccepted() {
        assertEquals("movie", TrendingClient.supportedType("movie"));
        assertEquals("series", TrendingClient.supportedType("tv"));
        assertNull(TrendingClient.supportedType("person"));
        assertNull(TrendingClient.supportedType("unknown"));
        assertNull(TrendingClient.supportedType(""));
    }

    @Test public void seriesUsesNameAndItsOriginalFallbacks() throws Exception {
        assertEquals("Ring of Power", TrendingClient.displayTitle("series",
                new JSONObject().put("name", "Ring of Power").put("title", "")));
        assertEquals("Original series", TrendingClient.displayTitle("series",
                new JSONObject().put("original_name", "Original series")));
        assertEquals("Movie title", TrendingClient.displayTitle("movie",
                new JSONObject().put("title", "Movie title").put("name", "Wrong series field")));
    }

    @Test public void interruptedIdentifierWaitStopsTheWholeLoad() throws Exception {
        Future<String> interrupted = new FailingFuture(new InterruptedException());
        try {
            TrendingClient.awaitIdentifier(interrupted);
            fail("Interruption must abort the load");
        } catch (IOException expected) {
            assertTrue(Thread.currentThread().isInterrupted());
            Thread.interrupted();
        }
    }

    @Test(expected = IOException.class)
    public void cancelledIdentifierWaitStopsTheWholeLoad() throws Exception {
        FutureTask<String> cancelled = new FutureTask<>(() -> "tt1234567");
        cancelled.cancel(true);
        TrendingClient.awaitIdentifier(cancelled);
    }

    private static final class FailingFuture implements Future<String> {
        private final Exception failure;
        FailingFuture(Exception failure) { this.failure = failure; }
        @Override public boolean cancel(boolean mayInterruptIfRunning) { return false; }
        @Override public boolean isCancelled() { return false; }
        @Override public boolean isDone() { return true; }
        @Override public String get() throws InterruptedException, ExecutionException {
            if (failure instanceof InterruptedException) throw (InterruptedException) failure;
            throw new ExecutionException(failure);
        }
        @Override public String get(long timeout, TimeUnit unit) throws InterruptedException, ExecutionException {
            return get();
        }
    }
}

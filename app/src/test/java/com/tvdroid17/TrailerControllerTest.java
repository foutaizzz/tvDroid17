package com.tvdroid17;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import org.junit.Test;

public class TrailerControllerTest {
    private final Map<String, String> cache = new HashMap<>();
    private final Set<String> completed = new HashSet<>();

    @Test public void failedLookupIsNotCached() {
        TrailerController.cacheResult(cache, completed, "movie:tt1", null, false);
        assertTrue(cache.isEmpty());
        assertTrue(completed.isEmpty());
    }

    @Test public void confirmedMissingTrailerIsCacheable() {
        TrailerController.cacheResult(cache, completed, "movie:tt1", null, true);
        assertTrue(cache.containsKey("movie:tt1"));
        assertNull(cache.get("movie:tt1"));
        assertTrue(completed.contains("movie:tt1"));
    }

    @Test public void successfulTrailerIsCacheable() {
        TrailerController.cacheResult(cache, completed, "movie:tt1", "video1", true);
        assertEquals("video1", cache.get("movie:tt1"));
        assertTrue(completed.contains("movie:tt1"));
    }

    @Test public void failedRetryDoesNotEraseAnEarlierSuccess() {
        TrailerController.cacheResult(cache, completed, "movie:tt1", "video1", true);
        TrailerController.cacheResult(cache, completed, "movie:tt1", null, false);
        assertEquals("video1", cache.get("movie:tt1"));
        assertFalse(cache.isEmpty());
    }
}

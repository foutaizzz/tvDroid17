package com.tvdroid17;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class AutoAdvanceTest {
    private static final long INTERVAL = 10_000L;

    @Test public void freshTimerHoldsAFullIntervalWithoutSchedule() {
        AutoAdvance timer = new AutoAdvance(INTERVAL);
        assertEquals(INTERVAL, timer.remainingMs());
        assertFalse(timer.scheduled());
    }

    @Test public void holdKeepsOnlyTheUnsleptPartOfTheInterval() {
        AutoAdvance timer = new AutoAdvance(INTERVAL);
        timer.schedule(INTERVAL, 1_000L);
        assertTrue(timer.scheduled());
        timer.hold(4_000L);
        assertEquals(7_000L, timer.remainingMs());
        assertFalse(timer.scheduled());
    }

    @Test public void holdAfterTheDeadlineClampsToZero() {
        AutoAdvance timer = new AutoAdvance(INTERVAL);
        timer.schedule(INTERVAL, 0L);
        timer.hold(25_000L);
        assertEquals(0L, timer.remainingMs());
    }

    @Test public void holdWithoutScheduleKeepsTheRecordedDelay() {
        AutoAdvance timer = new AutoAdvance(INTERVAL);
        timer.unschedule(3_000L);
        timer.hold(9_999L);
        assertEquals(3_000L, timer.remainingMs());
    }

    @Test public void resetRestoresAFullInterval() {
        AutoAdvance timer = new AutoAdvance(INTERVAL);
        timer.schedule(1_000L, 500L);
        timer.reset();
        assertEquals(INTERVAL, timer.remainingMs());
        assertFalse(timer.scheduled());
    }

    @Test public void unscheduleRecordsTheDelayWithoutADeadline() {
        AutoAdvance timer = new AutoAdvance(INTERVAL);
        timer.schedule(INTERVAL, 0L);
        timer.unschedule(1_000L);
        assertFalse(timer.scheduled());
        assertEquals(1_000L, timer.remainingMs());
    }

    @Test public void failedSlideBacksOffExponentially() {
        assertEquals(1_000L, ArtworkSlideshow.retryDelayMs(1));
        assertEquals(2_000L, ArtworkSlideshow.retryDelayMs(2));
        assertEquals(4_000L, ArtworkSlideshow.retryDelayMs(3));
        assertEquals(8_000L, ArtworkSlideshow.retryDelayMs(4));
        assertEquals(16_000L, ArtworkSlideshow.retryDelayMs(5));
        assertEquals(32_000L, ArtworkSlideshow.retryDelayMs(6));
        assertEquals(60_000L, ArtworkSlideshow.retryDelayMs(7));
        assertEquals(60_000L, ArtworkSlideshow.retryDelayMs(20));
    }

    @Test public void failedSlideGivesUpAfterMaxConsecutiveFailures() {
        assertTrue(ArtworkSlideshow.canAutoRetry(ArtworkSlideshow.MAX_CONSECUTIVE_FAILURES));
        assertFalse(ArtworkSlideshow.canAutoRetry(ArtworkSlideshow.MAX_CONSECUTIVE_FAILURES + 1));
    }
}

package com.tvdroid17;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class StartupPolicyTest {
    @Test public void offlineFallbackIsShortAndAlwaysBounded() {
        assertTrue(StartupPolicy.fallbackDelayMs(false) > 0);
        assertTrue(StartupPolicy.fallbackDelayMs(false) <= 1_500L);
        assertTrue(StartupPolicy.fallbackDelayMs(true) <= 10_000L);
    }

    @Test public void completeFrameRevealsImmediatelyAndFallbackOnlyWithoutIt() {
        assertTrue(StartupPolicy.canReveal(true, false));
        assertFalse(StartupPolicy.canReveal(false, false));
        assertTrue(StartupPolicy.canReveal(false, true));
    }
}

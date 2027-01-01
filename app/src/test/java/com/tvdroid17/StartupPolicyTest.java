package com.tvdroid17;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class StartupPolicyTest {
    @Test public void offlineFallbackIsShortAndAlwaysBounded() {
        // The offline bound is load-bearing (Home must reveal chrome without artwork): lock the
        // exact values instead of only upper bounds.
        org.junit.Assert.assertEquals(1_500L, StartupPolicy.fallbackDelayMs(false));
        org.junit.Assert.assertEquals(10_000L, StartupPolicy.fallbackDelayMs(true));
    }

    @Test public void completeFrameRevealsImmediatelyAndFallbackOnlyWithoutIt() {
        assertTrue(StartupPolicy.canReveal(true, false));
        assertFalse(StartupPolicy.canReveal(false, false));
        assertTrue(StartupPolicy.canReveal(false, true));
    }
}

package com.tvdroid17;

/**
 * Countdown state of the slideshow's automatic advance, without any Android type so the
 * pause/resume arithmetic is covered by JVM tests. The handler and the lifecycle decisions
 * stay in ArtworkSlideshow; this class only remembers the remaining interval and the deadline.
 * All times are on the same monotonic clock (SystemClock.elapsedRealtime on the device).
 */
final class AutoAdvance {
    private final long intervalMs;
    private long remainingMs;
    private long deadlineMs;   // 0 means nothing is scheduled

    AutoAdvance(long intervalMs) {
        this.intervalMs = intervalMs;
        remainingMs = intervalMs;
    }

    long remainingMs() { return remainingMs; }

    boolean scheduled() { return deadlineMs > 0L; }

    /** Back to a fresh full interval, with nothing scheduled. */
    void reset() {
        remainingMs = intervalMs;
        deadlineMs = 0L;
    }

    /** Records a delay without scheduling it (held, paused or offline). */
    void unschedule(long delayMs) {
        remainingMs = delayMs;
        deadlineMs = 0L;
    }

    void schedule(long delayMs, long nowMs) {
        remainingMs = delayMs;
        deadlineMs = nowMs + delayMs;
    }

    /** Freezes the countdown on selection: only the unslept part of the interval is kept. */
    void hold(long nowMs) {
        if (deadlineMs > 0L) remainingMs = Math.max(0L, deadlineMs - nowMs);
        deadlineMs = 0L;
    }
}

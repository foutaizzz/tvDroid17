package com.tvdroid17;

/** Bounded startup reveal: offline Home must never remain trapped behind its black cover. */
final class StartupPolicy {
    private StartupPolicy() { }

    static long fallbackDelayMs(boolean online) {
        return online ? 10_000L : 1_500L;
    }

    static boolean canReveal(boolean hasCompleteFrame, boolean fallback) {
        return hasCompleteFrame || fallback;
    }
}

package dev.observatory.core;

import java.util.Objects;

/**
 * Monotonic clock. All durations and ordering use {@link System#nanoTime()};
 * wall clock is never used for durations (prompt §3.3).
 */
public final class Clock {
    private Clock() {}

    /** Monotonic timestamp in nanoseconds. */
    public static long nowNs() {
        return System.nanoTime();
    }

    /** Wall-clock epoch millis — only for display / file naming, never durations. */
    public static long wallMillis() {
        return System.currentTimeMillis();
    }

    /** Duration in ns between two monotonic timestamps; validates ordering. */
    public static long durationNs(long startNs, long endNs) {
        if (endNs < startNs) {
            throw new IllegalArgumentException(
                    "endNs (" + endNs + ") < startNs (" + startNs + "): nanoTime went backwards or spans mis-ordered");
        }
        return endNs - startNs;
    }

    public static double nsToMs(long ns) { return ns / 1_000_000.0; }
    public static double nsToUs(long ns) { return ns / 1_000.0; }
    public static long msToNs(double ms) { return (long) (ms * 1_000_000.0); }

    /** Overflow-safe addition for timestamp arithmetic. */
    public static long addSaturating(long a, long b) {
        long r = a + b;
        if (((a ^ r) & (b ^ r)) < 0) return b > 0 ? Long.MAX_VALUE : Long.MIN_VALUE;
        return r;
    }
}

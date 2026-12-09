package dev.observatory.core;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Random;

/**
 * Streaming percentiles over a bounded reservoir (uniform reservoir sampling,
 * fixed memory). Frametimes are recorded in milliseconds.
 *
 * 1% low / 0.1% low definition (prompt §4.1): take the slowest 1% (resp. 0.1%)
 * of frametimes, average them, and invert: {@code 1000 / meanMs}. This is NOT
 * {@code 1000 / p99}; the doc comment on {@link #onePercentLowFps()} states it.
 *
 * Jank thresholds (ms): 4.17, 6.94, 8.33, 11.11, 16.67, 33.33, 50, 100, 250.
 */
public final class Percentiles {
    public static final double[] JANK_THRESHOLDS_MS =
            {4.17, 6.94, 8.33, 11.11, 16.67, 33.33, 50.0, 100.0, 250.0};

    private final int capacity;
    private final double[] reservoir;
    private final Random random;
    private long count;
    private double sum;
    private double max = Double.NEGATIVE_INFINITY;
    private final long[] jankCounts = new long[JANK_THRESHOLDS_MS.length];

    public Percentiles(int capacity) { this(capacity, 42L); }

    public Percentiles(int capacity, long seed) {
        if (capacity <= 0) throw new IllegalArgumentException("capacity must be > 0");
        this.capacity = capacity;
        this.reservoir = new double[capacity];
        this.random = new Random(seed);
    }

    public synchronized void add(double frametimeMs) {
        if (!(frametimeMs > 0) || Double.isNaN(frametimeMs) || Double.isInfinite(frametimeMs)) {
            throw new IllegalArgumentException("frametimeMs must be a finite positive number, got " + frametimeMs);
        }
        count++;
        sum += frametimeMs;
        if (frametimeMs > max) max = frametimeMs;
        for (int i = 0; i < JANK_THRESHOLDS_MS.length; i++) {
            if (frametimeMs > JANK_THRESHOLDS_MS[i]) jankCounts[i]++;
        }
        if (count <= capacity) {
            reservoir[(int) count - 1] = frametimeMs;
        } else {
            long r = (long) (random.nextDouble() * count);
            if (r < capacity) reservoir[(int) r] = frametimeMs;
        }
    }

    public synchronized long count() { return count; }
    public synchronized double meanMs() { return count == 0 ? Double.NaN : sum / count; }
    public synchronized double maxMs() { return count == 0 ? Double.NaN : max; }
    public synchronized long[] jankCounts() { return Arrays.copyOf(jankCounts, jankCounts.length); }

    /** Sorted snapshot of the reservoir (copy; caller may sort freely). */
    public synchronized double[] sortedSnapshot() {
        int n = (int) Math.min(count, capacity);
        double[] copy = Arrays.copyOf(reservoir, n);
        Arrays.sort(copy);
        return copy;
    }

    /** Nearest-rank percentile (0..100) over the reservoir snapshot. NaN when empty. */
    public double percentile(double p) {
        if (p < 0 || p > 100) throw new IllegalArgumentException("p must be in [0,100]");
        double[] s = sortedSnapshot();
        if (s.length == 0) return Double.NaN;
        int idx = (int) Math.ceil(p / 100.0 * s.length) - 1;
        if (idx < 0) idx = 0;
        if (idx >= s.length) idx = s.length - 1;
        return s[idx];
    }

    public double p50() { return percentile(50); }
    public double p95() { return percentile(95); }
    public double p99() { return percentile(99); }
    public double p999() { return percentile(99.9); }

    /**
     * 1% low FPS: mean of the slowest 1% of frametimes, inverted (1000/meanMs).
     * At least one sample is used. NaN when empty.
     */
    public double onePercentLowFps() { return tailLowFps(0.01); }

    /** 0.1% low FPS: mean of the slowest 0.1% of frametimes, inverted. */
    public double tenthPercentLowFps() { return tailLowFps(0.001); }

    private double tailLowFps(double fraction) {
        double[] s = sortedSnapshot();
        if (s.length == 0) return Double.NaN;
        int tail = Math.max(1, (int) Math.ceil(s.length * fraction));
        double sumTail = 0;
        for (int i = s.length - tail; i < s.length; i++) sumTail += s[i];
        double meanTail = sumTail / tail;
        return 1000.0 / meanTail;
    }

    /** Average FPS over the whole window (frames / elapsed time), from mean frametime. */
    public double meanFps() {
        double m = meanMs();
        return Double.isNaN(m) || m <= 0 ? Double.NaN : 1000.0 / m;
    }
}

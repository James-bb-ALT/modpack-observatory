package dev.observatory.forge;

import java.util.Arrays;

/**
 * Small fixed-capacity ring buffer of double samples with percentile
 * statistics. Pure Java, no Minecraft dependency, unit-tested.
 *
 * <p>Percentiles use the nearest-rank method on a sorted copy, so the
 * buffer itself is never sorted in place. "1% low" is defined here as the
 * mean of the worst 1% of samples (for frametimes, the slowest 1%), which
 * is the definition used by the HUD; it is NOT {@code 1000 / p99}.
 */
public final class Stats {
    private final double[] ring;
    private int head;
    private int count;

    public Stats(int capacity) {
        if (capacity <= 0) {
            throw new IllegalArgumentException("capacity must be > 0");
        }
        this.ring = new double[capacity];
    }

    public synchronized void add(double value) {
        ring[head] = value;
        head = (head + 1) % ring.length;
        if (count < ring.length) {
            count++;
        }
    }

    public synchronized int size() {
        return count;
    }

    public synchronized void clear() {
        head = 0;
        count = 0;
        Arrays.fill(ring, 0.0);
    }

    /** Returns a sorted copy of the samples currently in the buffer. */
    public synchronized double[] sortedSnapshot() {
        double[] out = new double[count];
        for (int i = 0; i < count; i++) {
            out[i] = ring[(head - count + i + ring.length) % ring.length];
        }
        Arrays.sort(out);
        return out;
    }

    /** Nearest-rank percentile in [0, 100]; returns NaN when empty. */
    public synchronized double percentile(double p) {
        if (count == 0) {
            return Double.NaN;
        }
        double[] sorted = sortedSnapshot();
        int rank = (int) Math.ceil(p / 100.0 * sorted.length);
        rank = Math.max(1, Math.min(rank, sorted.length));
        return sorted[rank - 1];
    }

    public synchronized double mean() {
        if (count == 0) {
            return Double.NaN;
        }
        double sum = 0.0;
        for (int i = 0; i < count; i++) {
            sum += ring[i];
        }
        return sum / count;
    }

    public synchronized double max() {
        if (count == 0) {
            return Double.NaN;
        }
        double m = Double.NEGATIVE_INFINITY;
        for (int i = 0; i < count; i++) {
            m = Math.max(m, ring[i]);
        }
        return m;
    }

    /**
     * Mean of the worst {@code fraction} of samples (highest values).
     * For frametimes this is the "1% low" tail (pass {@code 0.01}).
     * Returns NaN when empty.
     */
    public synchronized double worstTailMean(double fraction) {
        if (count == 0) {
            return Double.NaN;
        }
        double[] sorted = sortedSnapshot();
        int n = Math.max(1, (int) Math.ceil(fraction * sorted.length));
        double sum = 0.0;
        for (int i = sorted.length - n; i < sorted.length; i++) {
            sum += sorted[i];
        }
        return sum / n;
    }
}

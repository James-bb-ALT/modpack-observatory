package dev.observatory.forge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * Unit tests for {@link Stats} — the pure-Java percentile/ring-buffer math
 * used by the frame and tick trackers. No Minecraft classes involved, so
 * these run on plain JUnit 5 (see §8.1 of the master prompt).
 */
class StatsTest {

    @Test
    void emptyStatsAreNaN() {
        Stats s = new Stats(10);
        assertTrue(Double.isNaN(s.percentile(50)));
        assertTrue(Double.isNaN(s.mean()));
        assertTrue(Double.isNaN(s.max()));
        assertTrue(Double.isNaN(s.worstTailMean(0.01)));
        assertEquals(0, s.size());
    }

    @Test
    void percentilesUseNearestRank() {
        Stats s = new Stats(100);
        for (int i = 1; i <= 100; i++) {
            s.add(i);
        }
        assertEquals(50.0, s.percentile(50), 1e-9);
        assertEquals(95.0, s.percentile(95), 1e-9);
        assertEquals(99.0, s.percentile(99), 1e-9);
        assertEquals(100.0, s.max(), 1e-9);
        assertEquals(50.5, s.mean(), 1e-9);
    }

    @Test
    void onePercentLowIsMeanOfSlowestTail() {
        Stats s = new Stats(100);
        for (int i = 1; i <= 100; i++) {
            s.add(i);
        }
        // Slowest 1% of 100 samples is just {100}.
        assertEquals(100.0, s.worstTailMean(0.01), 1e-9);
        // Slowest 10% is {91..100}, mean 95.5.
        assertEquals(95.5, s.worstTailMean(0.10), 1e-9);
    }

    @Test
    void ringBufferOverwritesOldest() {
        Stats s = new Stats(4);
        s.add(1);
        s.add(2);
        s.add(3);
        s.add(4);
        s.add(5); // evicts 1
        assertEquals(4, s.size());
        assertEquals(2.0, s.percentile(0), 1e-9);
        assertEquals(5.0, s.max(), 1e-9);
        assertEquals(3.5, s.mean(), 1e-9);
    }

    @Test
    void clearResets() {
        Stats s = new Stats(4);
        s.add(10);
        s.clear();
        assertEquals(0, s.size());
        assertTrue(Double.isNaN(s.mean()));
    }
}

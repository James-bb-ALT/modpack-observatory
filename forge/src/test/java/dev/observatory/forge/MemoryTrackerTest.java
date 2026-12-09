package dev.observatory.forge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * Unit tests for {@link MemoryTracker} against the live JVM (this VM runs
 * HotSpot 17, G1). Assertions are about invariants (non-negative, sane,
 * never zero-filled when unavailable), not about exact values.
 */
class MemoryTrackerTest {

    @Test
    void sampleTwiceProducesSaneSnapshot() throws Exception {
        MemoryTracker tracker = new MemoryTracker();
        tracker.sample();
        Thread.sleep(50);
        tracker.sample();
        MemoryTracker.Snapshot s = tracker.snapshot();
        assertTrue(s.heapUsedMB() >= 0);
        assertTrue(s.heapCommittedMB() >= s.heapUsedMB());
        assertTrue(s.heapMaxMB() > 0);
        assertTrue(s.nonHeapUsedMB() >= 0);
        assertTrue(s.directUsedMB() >= 0 || Double.isNaN(s.directUsedMB()));
        assertTrue(s.gcCollections() >= 0);
        assertTrue(s.gcTimeMs() >= 0);
        assertNotNull(s.gcCollectors());
        assertFalse(s.gcCollectors().isEmpty());
    }

    @Test
    void m5FieldsArePresentAndSane() {
        MemoryTracker tracker = new MemoryTracker();
        tracker.sample();
        MemoryTracker.Snapshot s = tracker.snapshot();
        // Metaspace / code cache / classes are always present on HotSpot.
        assertTrue(s.metaspaceUsedMB() > 0, "metaspace used should be > 0");
        assertTrue(s.codeCacheUsedMB() > 0, "code cache used should be > 0");
        assertTrue(s.loadedClassCount() > 0, "loaded classes should be > 0");
        assertTrue(s.unloadedClassCount() >= 0);
        assertTrue(s.mappedUsedMB() >= 0 || Double.isNaN(s.mappedUsedMB()));
        assertNotNull(s.nmtStatus(), "NMT status must never be null");
        assertFalse(s.nmtStatus().isBlank());
        assertNotNull(s.gcCauses());
        // RSS on Linux (/proc) must be positive; elsewhere it is NaN, never 0.
        assertTrue(s.rssMB() > 0 || Double.isNaN(s.rssMB()), "RSS must be > 0 on Linux or NaN");
        assertTrue(s.systemTotalMB() > 0 || Double.isNaN(s.systemTotalMB()));
    }

    @Test
    void gcOverheadIsZeroOrPositiveWhenComputable() throws Exception {
        MemoryTracker tracker = new MemoryTracker();
        tracker.sample();
        Thread.sleep(120);
        tracker.sample();
        double overhead = tracker.snapshot().gcOverheadPct();
        assertTrue(Double.isNaN(overhead) || overhead >= 0, "GC overhead must be >= 0 or NaN");
    }

    @Test
    void capabilityGapNamesTheMissingPieces() {
        String gap = MemoryTracker.capabilityGap();
        assertTrue(gap.contains("heap histogram"));
        assertTrue(gap.contains("retained size"));
        assertTrue(gap.contains("safepoint"));
        assertTrue(gap.contains("NMT"));
    }
}

package dev.observatory.forge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** Unit tests for {@link HeapDumpGate} — every denial names its reason. */
class HeapDumpGateTest {

    private static final long MB = 1024L * 1024L;
    private static final long HEAP_MAX = 4096 * MB;

    @Test
    void allowWhenEverythingPasses() {
        HeapDumpGate.Verdict v = HeapDumpGate.check(true, HEAP_MAX, 8192 * MB, 100_000 * MB, 10_000, -1, 3_600_000);
        assertTrue(v.allowed(), v.reason());
    }

    @Test
    void denyWhenOptInOff() {
        HeapDumpGate.Verdict v = HeapDumpGate.check(false, HEAP_MAX, 0, 100_000 * MB, 10_000, -1, 3_600_000);
        assertEquals(HeapDumpGate.Decision.DENY_OPT_IN_OFF, v.decision());
        assertTrue(v.reason().contains("opt-in"));
    }

    @Test
    void denyDuringCooldown() {
        HeapDumpGate.Verdict v = HeapDumpGate.check(true, HEAP_MAX, 0, 100_000 * MB, 10_000, 9_000, 3_600_000);
        assertEquals(HeapDumpGate.Decision.DENY_COOLDOWN, v.decision());
    }

    @Test
    void allowAfterCooldownExpires() {
        HeapDumpGate.Verdict v = HeapDumpGate.check(true, HEAP_MAX, 0, 100_000 * MB, 3_700_000, 0, 3_600_000);
        assertTrue(v.allowed(), v.reason());
    }

    @Test
    void denyWhenDiskTooSmall() {
        // Needs heapMax x 1.5 = 6144 MB free; only 6000 MB available.
        HeapDumpGate.Verdict v = HeapDumpGate.check(true, HEAP_MAX, 0, 6000 * MB, 10_000, -1, 3_600_000);
        assertEquals(HeapDumpGate.Decision.DENY_DISK_SPACE, v.decision());
        assertTrue(v.reason().contains("free disk"));
    }

    @Test
    void denyWhenQuotaExceeded() {
        HeapDumpGate.Verdict v = HeapDumpGate.check(true, HEAP_MAX, 2048 * MB, 100_000 * MB, 10_000, -1, 3_600_000);
        assertEquals(HeapDumpGate.Decision.DENY_QUOTA, v.decision());
        assertFalse(v.allowed());
    }
}

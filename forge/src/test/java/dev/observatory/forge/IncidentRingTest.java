package dev.observatory.forge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * Unit tests for {@link IncidentRing} — pure-Java M6 incident ring
 * (bounded frame/tick samples, T-minus context, incident cap,
 * freeze classification, thread-dump rate limit). No threads involved.
 */
public class IncidentRingTest {

    @Test
    void ringIsBoundedAndOldestSamplesEvicted() {
        // Minimum capacity is 16 (constructor clamps), so test above it.
        IncidentRing ring = new IncidentRing(20);
        for (int i = 0; i < 25; i++) {
            ring.recordFrame(i * 16_000_000L, 16_000_000L);
        }
        assertEquals(20, ring.ringSize());
    }

    @Test
    void tMinusContextCountsRecentFramesAndTicks() {
        IncidentRing ring = new IncidentRing(1000);
        long base = 1_000_000_000_000L;
        for (int i = 0; i < 5; i++) {
            ring.recordFrame(base - (5 - i) * 1_000_000_000L, 20_000_000L);
            ring.recordTick(base - (5 - i) * 1_000_000_000L, 60_000_000L);
        }
        String ctx = ring.tMinusContext(base);
        assertTrue(ctx.contains("frames=5"), ctx);
        assertTrue(ctx.contains("ticks=5"), ctx);
        assertTrue(ctx.contains("worst_frame_ms=20.0"), ctx);
        assertTrue(ctx.contains("worst_tick_ms=60.0"), ctx);
    }

    @Test
    void incidentsAreCappedAt64AndDroppedAreCounted() {
        IncidentRing ring = new IncidentRing(100);
        for (int i = 0; i < 70; i++) {
            ring.addIncident(IncidentRing.Kind.SLOW_FRAME, 1_000_000L + i,
                    "observed", "info", "slow frame", "evidence");
        }
        assertEquals(64, ring.incidents().size());
        assertEquals(6, ring.droppedIncidents());
        assertEquals(7, ring.incidents().get(0).id(), "oldest kept incident is #7 (1-6 dropped)");
    }

    @Test
    void incidentCarriesItsOwnTMinusContext() {
        IncidentRing ring = new IncidentRing(100);
        long base = 1_000_000_000_000L;
        ring.recordFrame(base - 1_000_000_000L, 33_000_000L);
        IncidentRing.Incident in = ring.addIncident(IncidentRing.Kind.FREEZE, base,
                "probable", "attention", "render stall 6000ms", "expected_state=PLAYING");
        assertTrue(in.tMinus().contains("frames=1"), in.tMinus());
        assertEquals(in, ring.incidentById(in.id()));
        assertNull(ring.incidentById(9999L));
    }

    @Test
    void stallClassificationDependsOnExpectedStateNotGapAlone() {
        assertEquals("STALL", IncidentRing.classifyStall(6000, IncidentRing.ExpectedState.PLAYING));
        assertEquals("EXPECTED", IncidentRing.classifyStall(6000, IncidentRing.ExpectedState.MENU));
        assertEquals("EXPECTED", IncidentRing.classifyStall(6000, IncidentRing.ExpectedState.LOADING));
        assertEquals("EXPECTED", IncidentRing.classifyStall(6000, IncidentRing.ExpectedState.PAUSED));
        assertEquals("EXPECTED", IncidentRing.classifyStall(6000, IncidentRing.ExpectedState.SUSPENDED));
        assertEquals("STALL", IncidentRing.classifyStall(6000, IncidentRing.ExpectedState.UNKNOWN));
    }

    @Test
    void threadDumpRateLimitCooldownAndHourlyCap() {
        IncidentRing ring = new IncidentRing(100);
        assertTrue(ring.allowThreadDump(1_000_000L, 300_000L, 2));
        assertFalse(ring.allowThreadDump(1_100_000L, 300_000L, 2), "cooldown blocks the second dump");
        assertTrue(ring.allowThreadDump(1_400_000L, 300_000L, 2), "after the cooldown a second dump is allowed");
        assertFalse(ring.allowThreadDump(1_800_000L, 300_000L, 2), "hourly cap of 2 blocks the third dump");
        assertTrue(ring.allowThreadDump(1_800_000L + 3_600_000L, 300_000L, 2),
                "a new rolling hour resets the cap");
    }
}

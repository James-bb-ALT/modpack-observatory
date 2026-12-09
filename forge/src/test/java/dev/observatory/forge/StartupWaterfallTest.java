package dev.observatory.forge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * Unit tests for {@link StartupWaterfall} — pure-Java M6 startup phase
 * ordering, unobserved phases, markers and the waterfall summary.
 * No Minecraft/Forge classes involved.
 */
public class StartupWaterfallTest {

    @Test
    void unobservedPhasesArePresentFromConstruction() {
        StartupWaterfall w = new StartupWaterfall(0L);
        for (String name : StartupWaterfall.UNOBSERVED_PHASES) {
            StartupWaterfall.Phase p = w.phase(name);
            assertTrue(p != null && p.unobserved(), name + " must be unobserved");
        }
        assertEquals(4, StartupWaterfall.UNOBSERVED_PHASES.size());
    }

    @Test
    void phaseOrderingIsPreservedAndDurationsMeasured() {
        StartupWaterfall w = new StartupWaterfall(1_000_000L);
        w.startPhase("construct", 2_000_000L, "observatory");
        w.endPhase("construct", 5_000_000L, "ok");
        w.startPhase("common-setup", 5_000_000L, "observatory");
        w.endPhase("common-setup", 9_000_000L, "ok");
        StartupWaterfall.Phase c = w.phase("construct");
        assertEquals(3.0, c.durationMs(), 1e-9);
        assertEquals(8.0, w.totalObservedMs(9_000_000L), 1e-9);
        assertTrue(w.orderingViolations().isEmpty());
    }

    @Test
    void endBeforeStartIsAnOrderingViolation() {
        StartupWaterfall w = new StartupWaterfall(0L);
        // endPhase on an unknown phase records it with equal start/end;
        // a phase ended earlier than started can only arise via a bad start,
        // so simulate it by ending a phase that was started later.
        w.startPhase("common-setup", 10_000_000L, "observatory");
        w.endPhase("common-setup", 5_000_000L, "ok");
        assertEquals(1, w.orderingViolations().size());
        assertEquals("common-setup", w.orderingViolations().get(0));
    }

    @Test
    void secondStartIsIgnoredFirstWins() {
        StartupWaterfall w = new StartupWaterfall(0L);
        w.startPhase("construct", 1_000_000L, "observatory");
        w.startPhase("construct", 2_000_000L, "other");
        assertEquals(1_000_000L, w.phase("construct").startNs());
        assertEquals("observatory", w.phase("construct").modId());
    }

    @Test
    void markersRecordInstantPhases() {
        StartupWaterfall w = new StartupWaterfall(0L);
        w.mark("menu-ready", 42_000_000L);
        StartupWaterfall.Phase p = w.phase("menu-ready");
        assertFalse(p.unobserved());
        assertEquals(0.0, p.durationMs(), 1e-9);
        assertEquals("marker", p.note());
    }

    @Test
    void coldWarmFlagAndSummary() {
        StartupWaterfall w = new StartupWaterfall(0L);
        assertFalse(w.isWarm());
        w.setWarm(true, "warm-cache marker file present");
        assertTrue(w.isWarm());
        assertEquals("warm", w.summaryAttributes().get("cold_warm"));
        assertEquals("warm-cache marker file present", w.summaryAttributes().get("warm_basis"));
        assertTrue(w.summaryAttributes().get("phases").toString().contains("mod-discovery=unobserved"));
    }
}

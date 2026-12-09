package dev.observatory.forge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Unit tests for {@link EventBusProfiler} — pure-Java M6 self-reported
 * listener profiling (timings, exceptions, heaviest ranking, profiling
 * windows, reflective probe). No Forge EventBus classes involved.
 */
public class EventBusProfilerTest {

    @Test
    void recordAggregatesCallsTimeAndExceptions() {
        EventBusProfiler p = new EventBusProfiler();
        p.record("observatory", "TickEvent.ServerTickEvent", 2_000_000L, false);
        p.record("observatory", "TickEvent.ServerTickEvent", 4_000_000L, true);
        p.record("observatory", "TickEvent.ClientTickEvent", 1_000_000L, false);
        List<EventBusProfiler.ListenerStats> snap = p.snapshot();
        assertEquals(2, snap.size());
        EventBusProfiler.ListenerStats server = snap.stream()
                .filter(s -> s.eventType().equals("TickEvent.ServerTickEvent"))
                .findFirst().orElseThrow();
        assertEquals(2, server.calls());
        assertEquals(6.0, server.totalMs(), 1e-9);
        assertEquals(3.0, server.meanMs(), 1e-9);
        assertEquals(1, server.exceptions());
    }

    @Test
    void heaviestRanksByTotalTime() {
        EventBusProfiler p = new EventBusProfiler();
        p.record("observatory", "Fast", 1_000_000L, false);
        p.record("observatory", "Slow", 9_000_000L, false);
        p.record("observatory", "Slow", 1_000_000L, false);
        List<EventBusProfiler.ListenerStats> heavy = p.heaviest(1);
        assertEquals(1, heavy.size());
        assertEquals("Slow", heavy.get(0).eventType());
        assertEquals(10.0, heavy.get(0).totalMs(), 1e-9);
    }

    @Test
    void stopWindowStopsRecordingStartWindowReopensIt() {
        EventBusProfiler p = new EventBusProfiler();
        assertTrue(p.windowActive());
        p.stopWindow();
        assertFalse(p.windowActive());
        p.record("observatory", "TickEvent.ServerTickEvent", 1_000_000L, false);
        assertTrue(p.snapshot().isEmpty(), "records while stopped must be dropped");
        p.startWindow(0);
        assertTrue(p.windowActive());
        p.record("observatory", "TickEvent.ServerTickEvent", 1_000_000L, false);
        assertEquals(1, p.snapshot().size());
    }

    @Test
    void timeHelperRecordsRunnableAndException() {
        EventBusProfiler p = new EventBusProfiler();
        p.time("observatory", "TickEvent.ServerTickEvent", () -> {
        });
        assertEquals(1, p.snapshot().get(0).calls());
        assertEquals(0, p.snapshot().get(0).exceptions());
        try {
            p.time("observatory", "TickEvent.ServerTickEvent", () -> {
                throw new RuntimeException("boom");
            });
        } catch (RuntimeException ignored) {
            // expected: the exception propagates, the timing is still recorded
        }
        assertEquals(2, p.snapshot().get(0).calls());
        assertEquals(1, p.snapshot().get(0).exceptions());
    }

    @Test
    void probeReportsUnsupportedWithoutARealBus() {
        EventBusProfiler p = new EventBusProfiler();
        p.probe(null);
        assertEquals("unsupported", p.probeStatus());
        p.probe(new Object());
        assertEquals("unsupported", p.probeStatus());
        assertTrue(p.probeDetail().contains("getListeners"), p.probeDetail());
    }
}

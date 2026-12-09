package dev.observatory.forge.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

/**
 * Unit tests for the {@link GpuTimerQueries.TimerPool} state machine with
 * a fake GL implementation — no GL context needed. Verifies delayed
 * non-blocking reads, pool exhaustion drops, backlog accounting and
 * teardown deletion.
 */
class GpuTimerPoolTest {

    /** Fake GL: queries become available one poll after they end. */
    static final class FakeGl implements GpuTimerQueries.GlOps {
        private int nextId = 1;
        private final Map<Integer, Long> results = new HashMap<>();
        private final Map<Integer, Boolean> available = new HashMap<>();
        private final List<Integer> deleted = new ArrayList<>();
        private int begun = 0;

        @Override
        public int[] genQueries(int n) {
            int[] ids = new int[n];
            for (int i = 0; i < n; i++) {
                ids[i] = nextId++;
            }
            return ids;
        }

        @Override
        public void deleteQueries(int[] ids) {
            for (int id : ids) {
                deleted.add(id);
            }
        }

        @Override
        public void beginQuery(int target, int id) {
            begun++;
            available.put(id, false);
        }

        @Override
        public void endQuery(int target) {
            // Result becomes available on the next poll.
        }

        void makeAvailable(int id, long ns) {
            results.put(id, ns);
            available.put(id, true);
        }

        @Override
        public boolean queryAvailable(int id) {
            return available.getOrDefault(id, false);
        }

        @Override
        public long queryResult(int id) {
            return results.getOrDefault(id, 0L);
        }

        @Override
        public void pushDebugGroup(String label) {
        }

        @Override
        public void popDebugGroup() {
        }
    }

    @Test
    void delayedResultIsPolledOnceAvailable() {
        FakeGl gl = new FakeGl();
        GpuTimerQueries.TimerPool pool = new GpuTimerQueries.TimerPool(gl, 4);
        assertTrue(pool.begin("level_render", 0));
        pool.end();
        // Same frame: not polled yet (needs a frame to pass).
        assertTrue(pool.poll(0).isEmpty());
        // Still unavailable: no sample, no loss.
        assertTrue(pool.poll(1).isEmpty());
        assertEquals(1, pool.backlog());
        gl.makeAvailable(1, 8_000_000L);
        List<GpuTimerQueries.GpuSample> out = pool.poll(2);
        assertEquals(1, out.size());
        assertEquals(8_000_000L, out.get(0).gpuNs());
        assertEquals(0, pool.backlog());
    }

    @Test
    void poolExhaustionDropsAndCounts() {
        FakeGl gl = new FakeGl();
        GpuTimerQueries.TimerPool pool = new GpuTimerQueries.TimerPool(gl, 2);
        assertTrue(pool.begin("a", 0));
        pool.end();
        assertTrue(pool.begin("b", 1));
        pool.end();
        // Both slots in flight and unpolled: third begin must drop, not block.
        assertFalse(pool.begin("c", 2));
        assertEquals(1, pool.dropped());
        // A nested begin while one is active also drops.
        assertFalse(pool.begin("d", 3));
        assertEquals(2, pool.dropped());
    }

    @Test
    void cleanupDeletesAllQueryIds() {
        FakeGl gl = new FakeGl();
        GpuTimerQueries.TimerPool pool = new GpuTimerQueries.TimerPool(gl, 3);
        assertTrue(pool.begin("a", 0));
        pool.cleanup();
        assertEquals(3, gl.deleted.size(), "all pool ids must be deleted on teardown");
        assertEquals(0, pool.backlog());
    }

    @Test
    void invalidCapacityRejected() {
        try {
            new GpuTimerQueries.TimerPool(new FakeGl(), 0);
            assertFalse(true, "capacity 0 must be rejected");
        } catch (IllegalArgumentException expected) {
            assertTrue(true);
        }
    }
}

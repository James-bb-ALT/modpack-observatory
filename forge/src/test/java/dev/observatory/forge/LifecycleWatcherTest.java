package dev.observatory.forge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * Unit tests for {@link LifecycleWatcher} pure logic. The liveness probe
 * is injected so the tests are deterministic (no reliance on the GC
 * actually collecting in time); one best-effort test also exercises the
 * real {@link java.lang.ref.WeakReference} path.
 */
class LifecycleWatcherTest {

    private static final long GRACE_MS = 1_000;
    private static final long GC_THRESHOLD = 3;

    @Test
    void alivePastGraceAndGcThresholdIsSuspect() {
        LifecycleWatcher w = new LifecycleWatcher(GRACE_MS, GC_THRESHOLD, ref -> true);
        Object referent = new Object();
        w.watch(LifecycleWatcher.Category.LEVEL, "level:overworld", "minecraft:overworld", referent, 0, 10);
        List<LifecycleWatcher.Suspect> suspects = w.sample(13, 1_000);
        assertEquals(1, suspects.size());
        assertEquals(LifecycleWatcher.Category.LEVEL, suspects.get(0).category());
        assertTrue(suspects.get(0).evidence().contains("suspect only"));
    }

    @Test
    void withinGracePeriodIsNotSuspect() {
        LifecycleWatcher w = new LifecycleWatcher(GRACE_MS, GC_THRESHOLD, ref -> true);
        w.watch(LifecycleWatcher.Category.CHUNK, "chunk(0,0)", "minecraft:overworld", new Object(), 0, 10);
        assertTrue(w.sample(13, 999).isEmpty(), "1 ms before the grace period must not be a suspect");
    }

    @Test
    void belowGcThresholdIsNotSuspect() {
        LifecycleWatcher w = new LifecycleWatcher(GRACE_MS, GC_THRESHOLD, ref -> true);
        w.watch(LifecycleWatcher.Category.ENTITY, "entity:zombie#1", "minecraft:overworld", new Object(), 0, 10);
        assertTrue(w.sample(12, 5_000).isEmpty(), "only 2 GCs since watch (threshold 3) must not be a suspect");
    }

    @Test
    void deadReferentIsNeverSuspect() {
        LifecycleWatcher w = new LifecycleWatcher(GRACE_MS, GC_THRESHOLD, ref -> false);
        w.watch(LifecycleWatcher.Category.LEVEL, "level:overworld", "minecraft:overworld", new Object(), 0, 10);
        assertTrue(w.sample(99, 60_000).isEmpty());
        assertEquals(0, w.snapshot().suspects());
    }

    @Test
    void nullReferentIsIgnored() {
        LifecycleWatcher w = new LifecycleWatcher(GRACE_MS, GC_THRESHOLD, ref -> true);
        w.watch(LifecycleWatcher.Category.CHUNK, "chunk(0,0)", "minecraft:overworld", null, 0, 0);
        assertEquals(0, w.snapshot().watched());
    }

    @Test
    void reloadsAreCounted() {
        LifecycleWatcher w = new LifecycleWatcher(GRACE_MS, GC_THRESHOLD, ref -> true);
        w.noteReload();
        w.onClientReload();
        assertEquals(2, w.snapshot().reloads());
    }

    @Test
    void invalidConfigRejected() {
        try {
            new LifecycleWatcher(-1, 0, ref -> true);
            assertFalse(true, "negative grace period must be rejected");
        } catch (IllegalArgumentException expected) {
            assertTrue(true);
        }
    }

    @Test
    void collectedReferentIsRetired() throws Exception {
        LifecycleWatcher w = new LifecycleWatcher(GRACE_MS, GC_THRESHOLD, ref -> ref.get() != null);
        Object referent = new Object();
        w.watch(LifecycleWatcher.Category.CHUNK, "chunk(1,2)", "minecraft:overworld", referent, 0, 0);
        referent = null;
        boolean collected = false;
        for (int i = 0; i < 50 && !collected; i++) {
            System.gc();
            Thread.sleep(100);
            collected = w.snapshot().collected() >= 1;
        }
        assertTrue(collected, "unreferenced sentinel should be collected and retired");
    }
}

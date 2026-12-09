package dev.observatory.core;

import java.lang.ref.ReferenceQueue;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * M5 lifecycle leak detector (prompt §4.4): {@link WeakReference} +
 * {@link ReferenceQueue} sentinels for objects that should become
 * collectable after a lifecycle event.
 *
 * <p>Rules of the detector:
 * <ul>
 *   <li>It NEVER holds a strong reference to the watched object — only a
 *       {@code WeakReference} plus metadata (kind, id, owner). A test
 *       proves a sentinel does not keep its referent alive.</li>
 *   <li>A live reference alone is SUSPECTED, never confirmed: suspicion
 *       requires the lifecycle event (unload / removal / reload / swap)
 *       PLUS a grace period PLUS a minimum number of GC cycles since the
 *       event (default 2). Warmup and legitimate long-lived caches are
 *       not flagged.</li>
 *   <li>Categories follow the prompt: world, level, chunk, entity, block
 *       entity, dimension swap, resource reload, shader reload, listener,
 *       pool/executor, cache, pending task/future, classloader.</li>
 * </ul>
 *
 * <p>This class is a model: the Forge side registers sentinels when it
 * observes the lifecycle events and calls {@link #noteGcCycle()} after a
 * GC (or the caller passes GC counts in). It does not force GCs — forcing
 * full GCs continuously to "prove" a leak is forbidden by the prompt.
 */
public final class LifecycleTracker {
    public enum Category {
        WORLD, LEVEL, CHUNK, ENTITY, BLOCK_ENTITY, DIMENSION_SWAP,
        RESOURCE_RELOAD, SHADER_RELOAD, LISTENER, POOL, CACHE,
        PENDING_TASK, CLASSLOADER
    }

    public enum State { WATCHED, COLLECTED, SUSPECT }

    public record Suspect(String id, Category category, String ownerMod,
                          long ageSinceEventMs, long gcCyclesSinceEvent,
                          String evidence) {}

    private static final class Watched<T> extends WeakReference<T> {
        final String id;
        final Category category;
        final String ownerMod;
        long eventAtMs = -1;       // lifecycle event time, -1 = event not yet observed
        long eventGcCount = -1;
        boolean collected;

        Watched(T referent, ReferenceQueue<? super T> q, String id, Category category, String ownerMod) {
            super(referent, q);
            this.id = id;
            this.category = category;
            this.ownerMod = ownerMod;
        }
    }

    private final ReferenceQueue<Object> queue = new ReferenceQueue<>();
    private final Map<String, Watched<?>> watched = new LinkedHashMap<>();
    private final long gracePeriodMs;
    private final long minGcCycles;
    private long gcCycles = 0;

    public LifecycleTracker(long gracePeriodMs, long minGcCycles) {
        if (gracePeriodMs < 0) throw new IllegalArgumentException("gracePeriodMs must be >= 0");
        if (minGcCycles < 0) throw new IllegalArgumentException("minGcCycles must be >= 0");
        this.gracePeriodMs = gracePeriodMs;
        this.minGcCycles = minGcCycles;
    }

    public LifecycleTracker() { this(60_000L, 2); }

    public long gracePeriodMs() { return gracePeriodMs; }
    public long minGcCycles() { return minGcCycles; }
    public long gcCycles() { return gcCycles; }

    /** Register a sentinel. The tracker keeps only a weak reference. */
    public synchronized <T> void watch(T referent, String id, Category category, String ownerMod) {
        if (referent == null) throw new IllegalArgumentException("referent must not be null");
        if (id == null || id.isBlank()) throw new IllegalArgumentException("id required");
        watched.put(id, new Watched<>(referent, queue, id, category, ownerMod));
    }

    /** The lifecycle event that should release the object happened (unload, removal, reload, ...). */
    public synchronized void lifecycleEvent(String id, long nowMs) {
        Watched<?> w = watched.get(id);
        if (w != null) {
            w.eventAtMs = nowMs;
            w.eventGcCount = gcCycles;
        }
    }

    /** Call when a GC cycle is observed (from MemoryStats samples). */
    public synchronized void noteGcCycle() { gcCycles++; }

    /** Drain the reference queue: returns ids collected since the last drain. */
    public synchronized List<String> drainCollected() {
        List<String> collected = new ArrayList<>();
        Watched<?> w;
        while ((w = (Watched<?>) queue.poll()) != null) {
            w.collected = true;
            collected.add(w.id);
        }
        return collected;
    }

    /**
     * Suspects at {@code nowMs}: watched, event observed, grace period
     * elapsed, enough GC cycles since the event, and still alive
     * (not collected, referent still reachable). Released objects are
     * never suspects — they are COLLECTED once drained.
     */
    public synchronized List<Suspect> suspects(long nowMs) {
        drainCollected();
        List<Suspect> out = new ArrayList<>();
        for (Watched<?> w : watched.values()) {
            if (w.collected || w.get() == null) continue;
            if (w.eventAtMs < 0) continue; // no lifecycle event yet: legitimately alive
            long age = nowMs - w.eventAtMs;
            long gcs = gcCycles - w.eventGcCount;
            if (age >= gracePeriodMs && gcs >= minGcCycles) {
                out.add(new Suspect(w.id, w.category, w.ownerMod, age, gcs,
                        "still reachable " + age + " ms and " + gcs
                                + " GC cycle(s) after lifecycle event; category=" + w.category));
            }
        }
        return out;
    }

    /** Current state of a watched id (absent id -> null). */
    public synchronized State state(String id) {
        Watched<?> w = watched.get(id);
        if (w == null) return null;
        drainCollected();
        if (w.collected || w.get() == null) return State.COLLECTED;
        return State.WATCHED;
    }

    public synchronized int watchedCount() { return watched.size(); }

    /** Forget a watch (e.g. the owner re-registered the object legitimately). */
    public synchronized void forget(String id) { watched.remove(id); }
}

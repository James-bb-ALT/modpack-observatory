package dev.observatory.forge;

import java.lang.ref.ReferenceQueue;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.entity.Entity;
import net.minecraftforge.event.AddReloadListenerEvent;
import net.minecraftforge.event.entity.EntityLeaveLevelEvent;
import net.minecraftforge.event.level.ChunkEvent;
import net.minecraftforge.event.level.LevelEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;

/**
 * Weak-reference lifecycle monitoring (M5, prompt §4.4).
 *
 * <p>Objects that should become collectable — a level after
 * {@code LevelEvent.Unload}, a chunk after {@code ChunkEvent.Unload}, an
 * entity after {@code EntityLeaveLevelEvent} — are watched with a
 * {@link WeakReference} plus a {@link ReferenceQueue}. A sentinel is a
 * <b>suspect</b>, never a confirmed leak, only when it is still alive
 * after BOTH the configured grace period AND the configured number of GC
 * cycles since it was watched. A live reference on its own is suspicious,
 * not confirmation: legitimate lifecycles (an integrated server keeping a
 * level, a chunk cache with a TTL, an entity held by a pending task) are
 * exactly why the grace period and GC threshold exist.
 *
 * <p>Structural guarantee against self-retention: this class stores
 * <b>only</b> {@code WeakReference}s to the watched objects plus plain
 * strings/numbers (category, label, dimension, timestamps, GC counts).
 * The watcher never holds a strong reference to a watched object, never
 * stores its stack trace, and never stores the referent in a map key.
 * Labels are bounded (truncated to 128 chars) and the sentinel list is
 * capped — past the cap the oldest sentinels are dropped and counted, so
 * the watcher itself cannot grow unboundedly in a long session.
 *
 * <p>What this does NOT do: retained size, dominator trees and paths to GC
 * roots need MAT/Jifa on a heap dump (see {@link MemoryTracker#capabilityGap()}).
 * A suspect lists what should have died, when, and how many GCs have passed
 * since — the evidence a heap dump then has to confirm.
 */
public final class LifecycleWatcher {
    private static final Logger LOGGER = LogManager.getLogger();
    private static final int MAX_SENTINELS = 4096;
    private static final int MAX_LABEL_CHARS = 128;

    /** Test seam: how "still alive" is decided. Production uses the weak reference itself. */
    @FunctionalInterface
    public interface LivenessProbe {
        boolean isAlive(WeakReference<Object> ref);
    }

    public enum Category {
        LEVEL,
        CHUNK,
        ENTITY,
        RESOURCE_RELOAD
    }

    /** One watched object. Only weak references to the referent are kept. */
    public record Sentinel(
            Category category,
            String label,
            String dimension,
            long watchedAtMs,
            long gcCountAtWatch,
            WeakReference<Object> ref) {
    }

    /** A retention suspect: alive past grace period AND GC threshold. Suspect only. */
    public record Suspect(
            Category category,
            String label,
            String dimension,
            long ageMs,
            long gcsSinceWatch,
            String evidence) {
    }

    public record Snapshot(
            int watched,
            int collected,
            int suspects,
            int dropped,
            long reloads) {
    }

    private final ReferenceQueue<Object> queue = new ReferenceQueue<>();
    private final Map<WeakReference<Object>, Sentinel> sentinels = new LinkedHashMap<>();
    private final LivenessProbe probe;
    private volatile long gracePeriodMs;
    private volatile long gcThreshold;

    private long collected = 0;
    private long dropped = 0;
    private long reloads = 0;
    private long lastSuspectCount = 0;

    /** Production constructor: grace period + GC threshold from config. */
    public LifecycleWatcher(long gracePeriodMs, long gcThreshold) {
        this(gracePeriodMs, gcThreshold, ref -> ref.get() != null);
    }

    LifecycleWatcher(long gracePeriodMs, long gcThreshold, LivenessProbe probe) {
        if (gracePeriodMs < 0 || gcThreshold < 0) {
            throw new IllegalArgumentException("grace period and GC threshold must be >= 0");
        }
        this.gracePeriodMs = gracePeriodMs;
        this.gcThreshold = gcThreshold;
        this.probe = probe;
    }

    /** Reconfigure from the loaded config (called from common setup). */
    public static LifecycleWatcher fromConfig() {
        return new LifecycleWatcher(
                ObservatoryConfig.commonOrDefault(ObservatoryConfig.LIFECYCLE_GRACE_PERIOD_SECONDS) * 1000L,
                ObservatoryConfig.commonOrDefault(ObservatoryConfig.LIFECYCLE_GC_THRESHOLD));
    }

    /** Reconfigure from the loaded config (called from common setup — Forge only loads the config file after mod construction). */
    public void reconfigure(long gracePeriodMs, long gcThreshold) {
        if (gracePeriodMs < 0 || gcThreshold < 0) {
            throw new IllegalArgumentException("grace period and GC threshold must be >= 0");
        }
        this.gracePeriodMs = gracePeriodMs;
        this.gcThreshold = gcThreshold;
    }

    // ---- Event handlers (registered on the Forge event bus) ----

    @SubscribeEvent
    public void onLevelUnload(LevelEvent.Unload event) {
        String dimension = "unknown";
        try {
            if (event.getLevel() instanceof Level level) {
                dimension = String.valueOf(level.dimension().location());
            }
        } catch (RuntimeException e) {
            LOGGER.debug("[observatory] Could not read unloaded level dimension", e);
        }
        watch(Category.LEVEL, "level:" + dimension, dimension, event.getLevel(),
                System.currentTimeMillis(), currentGcCount());
    }

    @SubscribeEvent
    public void onChunkUnload(ChunkEvent.Unload event) {
        ChunkAccess chunk = event.getChunk();
        String label = "chunk";
        String dimension = "unknown";
        try {
            label = "chunk(" + chunk.getPos().x + "," + chunk.getPos().z + ")";
            // ChunkEvent extends LevelEvent, so the level comes from the event, not the chunk.
            if (event.getLevel() instanceof Level level) {
                dimension = String.valueOf(level.dimension().location());
            }
        } catch (RuntimeException e) {
            LOGGER.debug("[observatory] Could not read unloaded chunk position", e);
        }
        watch(Category.CHUNK, label, dimension, chunk,
                System.currentTimeMillis(), currentGcCount());
    }

    @SubscribeEvent
    public void onEntityLeave(EntityLeaveLevelEvent event) {
        Entity entity = event.getEntity();
        String label = "entity";
        String dimension = "unknown";
        try {
            label = "entity:" + entity.getType().getDescriptionId() + "#" + entity.getUUID();
            // EntityLeaveLevelEvent.getLevel() already returns Level (verified via javap on Forge 47.2.0).
            dimension = String.valueOf(event.getLevel().dimension().location());
        } catch (RuntimeException e) {
            LOGGER.debug("[observatory] Could not read removed entity identity", e);
        }
        watch(Category.ENTITY, label, dimension, entity,
                System.currentTimeMillis(), currentGcCount());
    }

    /** Server resource/datapack reload: counts the reload and bumps the epoch. */
    @SubscribeEvent
    public void onReload(AddReloadListenerEvent event) {
        noteReload();
    }

    /** Count one reload (server or client). */
    public void noteReload() {
        reloads++;
        LOGGER.info("[observatory] Resource reload observed (#{}) — GL/texture resources should be re-created; "
                + "stale pre-reload objects still alive past grace are suspects, not leaks", reloads);
    }

    /** Client-side reload notification (called from the client bootstrap when a reload completes). */
    public void onClientReload() {
        noteReload();
    }

    // ---- Core logic (pure, unit-tested) ----

    /** Watch an object that should become collectable. Never keeps a strong reference to it. */
    public synchronized void watch(Category category, String label, String dimension,
            Object referent, long nowMs, long gcCount) {
        if (referent == null) {
            return;
        }
        drainQueue();
        if (sentinels.size() >= MAX_SENTINELS) {
            // Drop the oldest sentinel rather than growing unboundedly.
            Iterator<WeakReference<Object>> it = sentinels.keySet().iterator();
            if (it.hasNext()) {
                it.next();
                it.remove();
                dropped++;
            }
        }
        WeakReference<Object> ref = new WeakReference<>(referent, queue);
        String safeLabel = label == null ? "" : label.substring(0, Math.min(label.length(), MAX_LABEL_CHARS));
        sentinels.put(ref, new Sentinel(category, safeLabel,
                dimension == null ? "unknown" : dimension, nowMs, gcCount, ref));
    }

    /**
     * One evaluation pass (call at ~1 Hz with the current GC collection count).
     * Retires collected sentinels and returns the current suspects — alive
     * past BOTH the grace period and the GC threshold. Suspects are
     * re-reported on every pass while they remain alive; callers should
     * de-duplicate by label if they emit events.
     */
    public synchronized List<Suspect> sample(long gcCount, long nowMs) {
        drainQueue();
        List<Suspect> suspects = new ArrayList<>();
        for (Sentinel s : sentinels.values()) {
            long ageMs = nowMs - s.watchedAtMs();
            long gcs = gcCount - s.gcCountAtWatch();
            if (!probe.isAlive(s.ref())) {
                continue;
            }
            if (ageMs >= gracePeriodMs && gcs >= gcThreshold) {
                suspects.add(new Suspect(s.category(), s.label(), s.dimension(), ageMs, gcs,
                        "still reachable " + ageMs + " ms / " + gcs
                                + " GCs after " + s.category().name().toLowerCase()
                                + " unload; grace=" + gracePeriodMs + " ms, gcThreshold=" + gcThreshold
                                + "; suspect only — confirm with a heap dump / MAT path to GC roots"));
            }
        }
        lastSuspectCount = suspects.size();
        return suspects;
    }

    public synchronized Snapshot snapshot() {
        drainQueue();
        return new Snapshot(sentinels.size(), (int) collected, (int) lastSuspectCount, (int) dropped, reloads);
    }

    /** GC collections observed so far (via the memory tracker would be cleaner; kept local to stay dependency-free). */
    private static long currentGcCount() {
        long total = 0;
        for (java.lang.management.GarbageCollectorMXBean gc
                : java.lang.management.ManagementFactory.getGarbageCollectorMXBeans()) {
            long c = gc.getCollectionCount();
            if (c > 0) {
                total += c;
            }
        }
        return total;
    }

    private void drainQueue() {
        WeakReference<?> ref;
        while ((ref = (WeakReference<?>) queue.poll()) != null) {
            if (sentinels.remove(ref) != null) {
                collected++;
            }
        }
    }
}

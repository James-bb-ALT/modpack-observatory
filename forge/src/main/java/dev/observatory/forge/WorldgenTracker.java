package dev.observatory.forge;

import java.util.LinkedHashMap;
import java.util.Map;

import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraftforge.event.level.ChunkDataEvent;
import net.minecraftforge.event.level.ChunkEvent;
import net.minecraftforge.event.level.ChunkWatchEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;

/**
 * Worldgen / chunk lifecycle tracker (M4, prompt §4.6).
 *
 * <p>Event-based only, zero mixins. It subscribes to the Forge 1.20.1
 * events whose symbols were verified against the real Forge 47.2.0 jar
 * (see {@code forge/README.md} "M4 — symbols verified"):
 * {@code ChunkEvent.Load} ({@code getChunk()}, {@code isNewChunk()}),
 * {@code ChunkEvent.Unload}, {@code ChunkDataEvent.Load}
 * ({@code getStatus()} → {@code ChunkType} PROTOCHUNK/LEVELCHUNK),
 * {@code ChunkDataEvent.Save}, {@code ChunkWatchEvent.Watch/UnWatch}
 * (player identity is never recorded — counts only).
 *
 * <p>What it can and cannot see, honestly:
 * <ul>
 *   <li>Chunk load/unload, new-chunk generation, data load/save,
 *       watch/unwatch — measured, per chunk, per dimension, per
 *       {@code ChunkStatus}.</li>
 *   <li>Duplicate loads — measured by identity
 *       {@code (dimension, chunk, status)} via {@link FeatureTracker}:
 *       a load of a chunk already tracked as loaded, without an unload
 *       in between. Coalesced/cancelled requests are not visible at
 *       this layer, so a duplicate here means "loaded twice", and a
 *       human must check whether it was a retry or real rework.</li>
 *   <li>Per-stage generation timing and per-feature timing —
 *       <b>not measured</b>: no Forge event reports how long a
 *       {@code ChunkStatus} stage or a {@code PlacedFeature} took.
 *       {@link FeatureTracker#capabilityGap()} names the missing hook.</li>
 *   <li>Chunk task queue depth / worker pool state — <b>not
 *       measured</b>: the chunk task executor is not exposed by any
 *       Forge event; queue depth would need a mixin or an
 *       access-transformer into {@code ServerChunkCache}.</li>
 *   <li>Generation source / requester / executor — the load event does
 *       not carry them, so they are recorded as {@code unknown} rather
 *       than guessed from the caller.</li>
 * </ul>
 *
 * <p>Cost control: in {@code PASSIVE} mode only 1 Hz aggregates are
 * emitted. Per-chunk lifecycle events are emitted only in
 * {@code STANDARD} or above with deep trace enabled, and are capped by
 * {@code worldgenMaxEventsPerSecond} (default 100/s); beyond the cap
 * events are dropped and counted. {@code ChunkDataEvent} handlers run
 * on the I/O thread — they only read the chunk position/status and the
 * tag's presence, never touch the world, and never block.
 */
public final class WorldgenTracker {
    private final SessionRecorder recorder;
    private final FeatureTracker features;
    private final TicketTracker tickets;
    /** Volatile: swapped once in onCommonSetup when the config is loaded (see ObservatoryMod). */
    private volatile WorldgenStats stats;

    private long eventWindowStartMs = -1;
    private long eventWindowCount;

    public WorldgenTracker(SessionRecorder recorder, FeatureTracker features,
            TicketTracker tickets, WorldgenStats stats) {
        this.recorder = recorder;
        this.features = features;
        this.tickets = tickets;
        this.stats = stats;
    }

    /**
     * Rebuilds the stats with the loaded config values. Called once from
     * common setup, before any world is loaded, so no events are lost.
     */
    public void reconfigure(int maxTrackedChunks, int tileSizeChunks) {
        this.stats = new WorldgenStats(maxTrackedChunks, tileSizeChunks);
    }

    @SubscribeEvent
    public void onChunkLoad(ChunkEvent.Load event) {
        if (!ObservatoryConfig.isEnabled()) {
            return;
        }
        ChunkAccess chunk = event.getChunk();
        String dimension = dimensionOf(event);
        int x = chunk.getPos().x;
        int z = chunk.getPos().z;
        String status = statusName(chunk);
        long nowMs = System.currentTimeMillis();
        boolean duplicate = stats.noteLoad(dimension, x, z, status, event.isNewChunk(), nowMs);
        tickets.noteLoaded(dimension, x, z, nowMs);
        features.noteRequest("vanilla", dimension, x, z, status, 0L, false);
        if (duplicate && recorder.isRecording()) {
            recorder.recordEvent("worldgen.chunk", "worldgen", Map.of(
                    "lifecycle", "duplicate_load",
                    "dimension", dimension,
                    "chunk_x", x,
                    "chunk_z", z,
                    "status", status));
        } else if (shouldEmitPerChunkEvent()) {
            recorder.recordEvent("worldgen.chunk", "worldgen", Map.of(
                    "lifecycle", event.isNewChunk() ? "generate" : "load",
                    "dimension", dimension,
                    "chunk_x", x,
                    "chunk_z", z,
                    "status", status,
                    "new_chunk", event.isNewChunk()));
        }
    }

    @SubscribeEvent
    public void onChunkUnload(ChunkEvent.Unload event) {
        if (!ObservatoryConfig.isEnabled()) {
            return;
        }
        ChunkAccess chunk = event.getChunk();
        String dimension = dimensionOf(event);
        int x = chunk.getPos().x;
        int z = chunk.getPos().z;
        stats.noteUnload(dimension, x, z);
        tickets.noteUnloaded(dimension, x, z);
        if (shouldEmitPerChunkEvent()) {
            recorder.recordEvent("worldgen.chunk", "worldgen", Map.of(
                    "lifecycle", "unload",
                    "dimension", dimension,
                    "chunk_x", x,
                    "chunk_z", z,
                    "status", statusName(chunk)));
        }
    }

    @SubscribeEvent
    public void onChunkDataLoad(ChunkDataEvent.Load event) {
        if (!ObservatoryConfig.isEnabled()) {
            return;
        }
        stats.noteDataLoad();
        if (shouldEmitPerChunkEvent()) {
            ChunkAccess chunk = event.getChunk();
            recorder.recordEvent("worldgen.chunk", "worldgen", Map.of(
                    "lifecycle", "data_load",
                    "dimension", dimensionOf(event),
                    "chunk_x", chunk.getPos().x,
                    "chunk_z", chunk.getPos().z,
                    "chunk_type", String.valueOf(event.getStatus()),
                    "data_present", event.getData() != null));
        }
    }

    @SubscribeEvent
    public void onChunkDataSave(ChunkDataEvent.Save event) {
        if (!ObservatoryConfig.isEnabled()) {
            return;
        }
        stats.noteDataSave();
        if (shouldEmitPerChunkEvent()) {
            ChunkAccess chunk = event.getChunk();
            recorder.recordEvent("worldgen.chunk", "worldgen", Map.of(
                    "lifecycle", "data_save",
                    "dimension", dimensionOf(event),
                    "chunk_x", chunk.getPos().x,
                    "chunk_z", chunk.getPos().z,
                    "data_present", event.getData() != null));
        }
    }

    @SubscribeEvent
    public void onChunkWatch(ChunkWatchEvent.Watch event) {
        if (!ObservatoryConfig.isEnabled()) {
            return;
        }
        stats.noteWatch();
    }

    @SubscribeEvent
    public void onChunkUnwatch(ChunkWatchEvent.UnWatch event) {
        if (!ObservatoryConfig.isEnabled()) {
            return;
        }
        stats.noteUnwatch();
    }

    /**
     * 1 Hz aggregate, called from {@link ObservatoryMod}'s server-tick
     * hook. Emits {@code worldgen.aggregate} plus the duplicate and
     * completeness inputs the core diagnostic rules consume.
     */
    public void recordAggregate() {
        if (!recorder.isRecording()) {
            return;
        }
        WorldgenStats.Snapshot s = stats.snapshot();
        FeatureTracker.Snapshot f = features.snapshot();
        Map<String, Object> attrs = new LinkedHashMap<>();
        attrs.put("loaded_now", s.loadedNow());
        attrs.put("loaded_total", s.loadedTotal());
        attrs.put("unloaded_total", s.unloadedTotal());
        attrs.put("generated_total", s.generatedTotal());
        attrs.put("chunks_per_second", s.chunksPerSecond());
        attrs.put("duplicate_loads", s.duplicateLoads());
        attrs.put("duplicate_executions", f.duplicateExecutions());
        attrs.put("duplicate_requests", f.totalRequests());
        attrs.put("chunks_at_full", s.chunksAtFull());
        attrs.put("stages_expected", WorldgenStats.EXPECTED_STAGES.size());
        attrs.put("data_loads", s.dataLoads());
        attrs.put("data_saves", s.dataSaves());
        attrs.put("watched", s.watchedTotal());
        attrs.put("unwatched", s.unwatchedTotal());
        attrs.put("evicted_chunks", s.evictedChunks());
        attrs.put("dropped_tiles", s.droppedTiles());
        attrs.put("per_feature_timing", "not measured");
        attrs.put("per_stage_timing", "not measured");
        attrs.put("queue_depth", "not measured");
        recorder.recordEvent("worldgen.aggregate", "worldgen", attrs);
    }

    public WorldgenStats.Snapshot snapshot() {
        return stats.snapshot();
    }

    /** Highest ChunkStatus reached per tracked chunk (for the completeness command). */
    public Map<String, Integer> statusDistribution() {
        return stats.statusDistribution();
    }

    public FeatureTracker.Snapshot featureSnapshot() {
        return features.snapshot();
    }

    /** Dimension as a resource location string, or "unknown" when the level is not a Level. */
    static String dimensionOf(ChunkEvent event) {
        Object level = event.getLevel();
        if (level instanceof Level lvl) {
            return lvl.dimension().location().toString();
        }
        return "unknown";
    }

    /**
     * Canonical {@code ChunkStatus} name for a chunk. {@code ChunkStatus}
     * is <b>not</b> an enum in 1.20.1 and has no {@code name()} method
     * (verified against mojmap: only {@code getIndex()},
     * {@code isOrAfter()} and {@code toString()} exist), so the name is
     * resolved from the verified index via
     * {@link WorldgenStats#EXPECTED_STAGES} — the 12 statuses in
     * registration order. A custom status registered by another mod
     * (index outside the list) falls back to {@code toString()}.
     */
    static String statusName(ChunkAccess chunk) {
        int index = chunk.getStatus().getIndex();
        if (index >= 0 && index < WorldgenStats.EXPECTED_STAGES.size()) {
            return WorldgenStats.EXPECTED_STAGES.get(index);
        }
        return String.valueOf(chunk.getStatus());
    }

    /** Per-chunk events only in STANDARD+ with deep trace, rate-limited. */
    private boolean shouldEmitPerChunkEvent() {
        if (!recorder.isRecording() || !ObservatoryConfig.WORLDGEN_DEEP_TRACE.get()
                || !ObservatoryConfig.atLeast(ObservatoryConfig.Mode.STANDARD)) {
            return false;
        }
        long nowMs = System.currentTimeMillis();
        if (eventWindowStartMs < 0 || nowMs - eventWindowStartMs >= 1000) {
            eventWindowStartMs = nowMs;
            eventWindowCount = 0;
        }
        if (eventWindowCount >= ObservatoryConfig.WORLDGEN_MAX_EVENTS_PER_SECOND.get()) {
            return false;
        }
        eventWindowCount++;
        return true;
    }
}

package dev.observatory.forge;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Pure-Java worldgen aggregation (M4, prompt §4.6): chunk lifecycle
 * counters, per-{@code ChunkStatus} counts, per-dimension counts, heatmap
 * tiles, duplicate-load detection, chunks/s, and completeness against
 * the 1.20.1 {@code ChunkStatus} chain.
 *
 * <p>No Minecraft/Forge dependency — unit-tested. {@link WorldgenTracker}
 * feeds it from real Forge events; this class owns the bounded buffers
 * and the arithmetic only.
 *
 * <p>Completeness: the 1.20.1 {@code ChunkStatus} chain (verified against
 * mojmap 1.20.1) is {@code EMPTY, STRUCTURE_STARTS, STRUCTURE_REFERENCES,
 * BIOMES, NOISE, SURFACE, CARVERS, FEATURES, INITIALIZE_LIGHT, LIGHT,
 * SPAWN, FULL} — 12 stages. A chunk is "complete" when its highest
 * observed status is {@code FULL}. Chunks that only ever reach an earlier
 * status are counted as incomplete; whether that is an error depends on
 * the completeness policy (a declared LOD approximation is not an error —
 * see {@link ObservatoryConfig.CompletenessPolicy}).
 */
public final class WorldgenStats {
    /** The 1.20.1 ChunkStatus chain, in generation order (verified against mojmap). */
    public static final List<String> EXPECTED_STAGES = List.of(
            "EMPTY", "STRUCTURE_STARTS", "STRUCTURE_REFERENCES", "BIOMES", "NOISE",
            "SURFACE", "CARVERS", "FEATURES", "INITIALIZE_LIGHT", "LIGHT", "SPAWN", "FULL");

    public static final int MAX_TILES = 1024;

    private final int maxTrackedChunks;
    private final int tileSizeChunks;

    /** key "dimension|x,z" -> record, insertion-ordered for oldest-eviction. */
    private final Map<String, ChunkRecord> loaded = new LinkedHashMap<>();
    private final Map<String, Long> perStatus = new LinkedHashMap<>();
    private final Map<String, long[]> perDimension = new LinkedHashMap<>();
    private final Map<Long, long[]> tiles = new LinkedHashMap<>();

    private long loadedTotal;
    private long unloadedTotal;
    private long generatedTotal;
    private long dataLoads;
    private long dataSaves;
    private long duplicateLoads;
    private long chunksAtFull;
    private long evictedChunks;
    private long droppedTiles;
    private long watchedTotal;
    private long unwatchedTotal;

    /** Keys of chunks currently tracked at status FULL (distinct chunks, not events). */
    private final java.util.Set<String> fullKeys = new java.util.HashSet<>();

    private long windowStartMs = -1;
    private long windowLoads;
    private long lastWindowLoads;
    private double chunksPerSecond;

    public WorldgenStats(int maxTrackedChunks, int tileSizeChunks) {
        if (maxTrackedChunks <= 0 || tileSizeChunks <= 0) {
            throw new IllegalArgumentException("capacities must be > 0");
        }
        this.maxTrackedChunks = maxTrackedChunks;
        this.tileSizeChunks = tileSizeChunks;
    }

    /**
     * Notes a chunk load. Returns true when the same chunk was already
     * tracked as loaded (a duplicate load without an unload in between).
     * {@code status} is the chunk's current {@code ChunkStatus} name.
     */
    public synchronized boolean noteLoad(String dimension, int chunkX, int chunkZ,
            String status, boolean newChunk, long nowMs) {
        loadedTotal++;
        if (newChunk) {
            generatedTotal++;
        }
        perStatus.merge(status, 1L, Long::sum);
        long[] dim = perDimension.computeIfAbsent(dimension, k -> new long[3]);
        dim[0]++;
        if (newChunk) {
            dim[1]++;
        }
        noteTile(dimension, chunkX, chunkZ, true);
        if (windowStartMs < 0) {
            windowStartMs = nowMs;
            windowLoads = 0;
        } else if (nowMs - windowStartMs >= 1000) {
            lastWindowLoads = windowLoads;
            chunksPerSecond = lastWindowLoads * 1000.0 / Math.max(1, nowMs - windowStartMs);
            windowStartMs = nowMs;
            windowLoads = 0;
        }
        windowLoads++;
        String key = dimension + "|" + chunkX + "," + chunkZ;
        ChunkRecord existing = loaded.get(key);
        if (existing != null) {
            duplicateLoads++;
            existing.updateStatus(status);
            if ("FULL".equals(status) && fullKeys.add(key)) {
                chunksAtFull++;
            }
            return true;
        }
        if (loaded.size() >= maxTrackedChunks) {
            String oldest = loaded.keySet().iterator().next();
            loaded.remove(oldest);
            if (fullKeys.remove(oldest)) {
                chunksAtFull--;
            }
            evictedChunks++;
        }
        loaded.put(key, new ChunkRecord(dimension, chunkX, chunkZ, status));
        if ("FULL".equals(status) && fullKeys.add(key)) {
            chunksAtFull++;
        }
        return false;
    }

    public synchronized void noteUnload(String dimension, int chunkX, int chunkZ) {
        unloadedTotal++;
        long[] dim = perDimension.get(dimension);
        if (dim != null) {
            dim[2]++;
        }
        String key = dimension + "|" + chunkX + "," + chunkZ;
        loaded.remove(key);
        if (fullKeys.remove(key)) {
            chunksAtFull--;
        }
    }

    public synchronized void noteDataLoad() {
        dataLoads++;
    }

    public synchronized void noteDataSave() {
        dataSaves++;
    }

    public synchronized void noteWatch() {
        watchedTotal++;
    }

    public synchronized void noteUnwatch() {
        unwatchedTotal++;
    }

    private void noteTile(String dimension, int chunkX, int chunkZ, boolean loaded) {
        int tileX = Math.floorDiv(chunkX, tileSizeChunks);
        int tileZ = Math.floorDiv(chunkZ, tileSizeChunks);
        long key = ((long) tileX << 32) | (tileZ & 0xffffffffL);
        long[] tile = tiles.get(key);
        if (tile == null) {
            if (tiles.size() >= MAX_TILES) {
                droppedTiles++;
                return;
            }
            tile = new long[3]; // loads, generations, dimension hash (not stored; see snapshot)
            tiles.put(key, tile);
        }
        tile[0]++;
    }

    /** Highest status reached per tracked chunk, for the completeness check. */
    public synchronized Map<String, Integer> statusDistribution() {
        Map<String, Integer> out = new LinkedHashMap<>();
        for (ChunkRecord r : loaded.values()) {
            out.merge(r.highestStatus(), 1, Integer::sum);
        }
        return out;
    }

    public synchronized Snapshot snapshot() {
        List<TileSummary> topTiles = new ArrayList<>();
        for (Map.Entry<Long, long[]> e : tiles.entrySet()) {
            long key = e.getKey();
            int tileX = (int) (key >> 32);
            int tileZ = (int) key;
            topTiles.add(new TileSummary(tileX, tileZ, e.getValue()[0]));
        }
        topTiles.sort((a, b) -> Long.compare(b.loads(), a.loads()));
        if (topTiles.size() > 10) {
            topTiles = topTiles.subList(0, 10);
        }
        Map<String, long[]> dims = new LinkedHashMap<>();
        for (Map.Entry<String, long[]> e : perDimension.entrySet()) {
            dims.put(e.getKey(), e.getValue().clone());
        }
        return new Snapshot(
                loaded.size(),
                loadedTotal,
                unloadedTotal,
                generatedTotal,
                dataLoads,
                dataSaves,
                duplicateLoads,
                chunksAtFull,
                chunksPerSecond,
                Map.copyOf(perStatus),
                Map.copyOf(dims),
                List.copyOf(topTiles),
                evictedChunks,
                droppedTiles,
                watchedTotal,
                unwatchedTotal);
    }

    private static final class ChunkRecord {
        private final String dimension;
        private final int chunkX;
        private final int chunkZ;
        private String highestStatus;
        private int highestIndex;

        ChunkRecord(String dimension, int chunkX, int chunkZ, String status) {
            this.dimension = dimension;
            this.chunkX = chunkX;
            this.chunkZ = chunkZ;
            this.highestStatus = status;
            this.highestIndex = EXPECTED_STAGES.indexOf(status);
        }

        void updateStatus(String status) {
            int idx = EXPECTED_STAGES.indexOf(status);
            if (idx > highestIndex) {
                highestIndex = idx;
                highestStatus = status;
            }
        }

        String highestStatus() {
            return highestStatus;
        }
    }

    /** Per-dimension counters: [loads, generated, unloads]. */
    public record Snapshot(
            int loadedNow,
            long loadedTotal,
            long unloadedTotal,
            long generatedTotal,
            long dataLoads,
            long dataSaves,
            long duplicateLoads,
            long chunksAtFull,
            double chunksPerSecond,
            Map<String, Long> perStatus,
            Map<String, long[]> perDimension,
            List<TileSummary> topTiles,
            long evictedChunks,
            long droppedTiles,
            long watchedTotal,
            long unwatchedTotal) {
    }

    /** One heatmap tile (tileSizeChunks x tileSizeChunks chunks) by load count. */
    public record TileSummary(int tileX, int tileZ, long loads) {
    }
}

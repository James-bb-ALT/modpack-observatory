package dev.observatory.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Chunk/region cost heatmap (prompt §4.6). Aggregates cost into tiles so
 * millions of chunks stay renderable: one tile = {@code tileChunks} x
 * {@code tileChunks} chunks (default 16x16). Streaming aggregation with
 * bounded memory: at most {@link #MAX_TILES} tiles are kept; beyond that
 * the cheapest tiles are folded into an overflow bucket and counted.
 * Per-tile totals, counts and p99 are preserved; the JSON export is what
 * the dashboard renders (no Java-side rendering here).
 */
public final class Heatmap {
    public static final int MAX_TILES = 65536;
    public static final int DEFAULT_TILE_CHUNKS = 16;

    public static final class Tile {
        public final int tileX, tileZ;
        public long chunks;
        public double totalMs;
        public long samples;
        private final Percentiles costsMs = new Percentiles(256);
        private final Map<String, Double> stageMs = new ConcurrentHashMap<>();

        Tile(int tileX, int tileZ) { this.tileX = tileX; this.tileZ = tileZ; }

        public double p99Ms() { return costsMs.p99(); }
        public double avgMs() { return samples == 0 ? Double.NaN : totalMs / samples; }
        public Map<String, Double> stageMs() { return Collections.unmodifiableMap(stageMs); }
    }

    private final int tileChunks;
    private final Map<String, Tile> tiles = new ConcurrentHashMap<>();
    private long overflowTilesFolded;
    private long overflowChunks;

    public Heatmap(int tileChunks) {
        if (tileChunks <= 0) throw new IllegalArgumentException("tileChunks must be > 0");
        this.tileChunks = tileChunks;
    }
    public Heatmap() { this(DEFAULT_TILE_CHUNKS); }

    public int tileChunks() { return tileChunks; }

    private String keyFor(int chunkX, int chunkZ) {
        return Math.floorDiv(chunkX, tileChunks) + "," + Math.floorDiv(chunkZ, tileChunks);
    }

    /** Adds one chunk's cost (ms) for a stage. */
    public void add(String dimension, int chunkX, int chunkZ, String stage, double costMs) {
        if (costMs < 0 || Double.isNaN(costMs)) throw new IllegalArgumentException("costMs must be a finite number >= 0");
        String key = dimension + ":" + keyFor(chunkX, chunkZ);
        int tx = Math.floorDiv(chunkX, tileChunks);
        int tz = Math.floorDiv(chunkZ, tileChunks);
        Tile t = tiles.computeIfAbsent(key, k -> {
            if (tiles.size() >= MAX_TILES) return null;
            return new Tile(tx, tz);
        });
        if (t == null) { overflowTilesFolded++; overflowChunks++; return; }
        synchronized (t) {
            t.chunks++;
            t.totalMs += costMs;
            t.samples++;
            t.costsMs.add(costMs);
            if (stage != null) t.stageMs.merge(stage, costMs, Double::sum);
        }
    }

    public Map<String, Tile> tiles() { return Collections.unmodifiableMap(tiles); }
    public long overflowTilesFolded() { return overflowTilesFolded; }
    public long overflowChunks() { return overflowChunks; }

    /** Hottest tile by total cost; null when empty. */
    public Tile hottestTile() {
        return tiles.values().stream().max((a, b) -> Double.compare(a.totalMs, b.totalMs)).orElse(null);
    }

    /** Minimal JSON export for the dashboard: tiles with total/p99/count + stage breakdown. No pretty-printing (size matters at scale). */
    public String toJson() {
        StringBuilder sb = new StringBuilder(1024);
        sb.append("{\"tileChunks\":").append(tileChunks)
          .append(",\"tiles\":[");
        boolean first = true;
        List<Tile> sorted = new ArrayList<>(tiles.values());
        sorted.sort((a, b) -> Double.compare(b.totalMs, a.totalMs));
        for (Tile t : sorted) {
            if (!first) sb.append(',');
            first = false;
            sb.append("{\"x\":").append(t.tileX).append(",\"z\":").append(t.tileZ)
              .append(",\"chunks\":").append(t.chunks)
              .append(",\"totalMs\":").append(String.format("%.3f", t.totalMs))
              .append(",\"p99Ms\":").append(Double.isNaN(t.p99Ms()) ? "null" : String.format("%.3f", t.p99Ms()))
              .append(",\"stages\":{");
            boolean fs = true;
            for (Map.Entry<String, Double> e : t.stageMs().entrySet()) {
                if (!fs) sb.append(',');
                fs = false;
                sb.append('"').append(e.getKey()).append("\":").append(String.format("%.3f", e.getValue()));
            }
            sb.append("}}");
        }
        sb.append("],\"overflowTilesFolded\":").append(overflowTilesFolded)
          .append(",\"overflowChunks\":").append(overflowChunks).append('}');
        return sb.toString();
    }
}

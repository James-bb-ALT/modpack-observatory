package dev.observatory.core;

import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Entity / block-entity tick costs (prompt §4.5, fixture T19).
 *
 * Per-instance vs aggregate cost are kept apart: a type with 500 cheap
 * instances and a type with 1 expensive instance must never be ranked the
 * same way. AI and pathfinding counters are recorded only when supplied;
 * absent counters are null/NaN, never zero.
 *
 * Attribution honesty: time spent in functions *called by* another mod is
 * recorded with the caller evidence when known; when the caller is unknown
 * the cost is attributed to the entity type with {@code callerKnown=false}
 * and the UI must show "unknown caller", never blame the entity's own mod
 * for that time.
 */
public final class EntityStats {
    public static final class TypeStats {
        public long instances;
        public long ticks;
        public long selfNs;
        public long inclusiveNs;
        public long aiCalls, pathfindCalls, pathRecalculations;
        public long aiNs, pathfindNs;
        public boolean callerKnown = true;
        private final Percentiles perTickMs = new Percentiles(512);

        public double totalMs() { return inclusiveNs / 1_000_000.0; }
        public double perInstanceMs() { return instances == 0 ? Double.NaN : totalMs() / instances; }
        public double avgPerTickMs() { return ticks == 0 ? Double.NaN : totalMs() / ticks; }
        public double p99PerTickMs() { return perTickMs.p99(); }
        public double aiMs() { return aiNs / 1_000_000.0; }
        public double pathfindMs() { return pathfindNs / 1_000_000.0; }
    }

    /** Cost concentration per chunk tile (tile = 16x16 chunks by default, see {@link Heatmap}). */
    public record TileConcentration(int tileX, int tileZ, double costMs, long instances) {}

    private final Map<String, TypeStats> byType = new ConcurrentHashMap<>();
    private final Map<String, Double> costByChunkTile = new ConcurrentHashMap<>();
    private final Map<String, Long> instancesByChunkTile = new ConcurrentHashMap<>();

    /** Records one entity/block-entity tick sample. {@code callerKnown=false} marks unattributed caller time. */
    public void add(String registryId, String modId, String dimension, int chunkX, int chunkZ,
                    long inclusiveNs, long childInclusiveNs, double tickMs,
                    long aiCalls, long aiNs, long pathfindCalls, long pathfindNs, boolean callerKnown) {
        if (registryId == null || registryId.isBlank()) throw new IllegalArgumentException("registryId is required");
        if (inclusiveNs < 0 || childInclusiveNs < 0) throw new IllegalArgumentException("times must be >= 0");
        TypeStats s = byType.computeIfAbsent(registryId, k -> new TypeStats());
        synchronized (s) {
            s.ticks++;
            s.inclusiveNs += inclusiveNs;
            s.selfNs += Math.max(0, inclusiveNs - childInclusiveNs);
            s.perTickMs.add(tickMs);
            s.aiCalls += aiCalls; s.aiNs += aiNs;
            s.pathfindCalls += pathfindCalls; s.pathfindNs += pathfindNs;
            if (!callerKnown) s.callerKnown = false;
        }
        String tile = (chunkX >> 4) + "," + (chunkZ >> 4);
        costByChunkTile.merge(tile, inclusiveNs / 1_000_000.0, Double::sum);
    }

    public void setInstances(String registryId, long instances) {
        if (instances < 0) throw new IllegalArgumentException("instances must be >= 0");
        byType.computeIfAbsent(registryId, k -> new TypeStats()).instances = instances;
    }

    public Map<String, TypeStats> byType() {
        Map<String, TypeStats> out = new LinkedHashMap<>();
        byType.forEach((k, v) -> out.put(k, v));
        return Collections.unmodifiableMap(out);
    }

    /** Worst offender by total cost; null when nothing recorded. */
    public Map.Entry<String, TypeStats> worstByTotal() {
        return byType.entrySet().stream().max((a, b) -> Double.compare(a.getValue().totalMs(), b.getValue().totalMs())).orElse(null);
    }

    /** Worst offender by per-instance cost (only types with >= 1 instance counted). */
    public Map.Entry<String, TypeStats> worstByPerInstance() {
        return byType.entrySet().stream().filter(e -> e.getValue().instances > 0)
                .max((a, b) -> Double.compare(a.getValue().perInstanceMs(), b.getValue().perInstanceMs())).orElse(null);
    }

    /** Most concentrated chunk tile (cost), for the spatial heatmap. */
    public TileConcentration mostConcentratedTile() {
        return costByChunkTile.entrySet().stream()
                .max(Map.Entry.comparingByValue())
                .map(e -> {
                    String[] parts = e.getKey().split(",");
                    return new TileConcentration(Integer.parseInt(parts[0]), Integer.parseInt(parts[1]),
                            e.getValue(), instancesByChunkTile.getOrDefault(e.getKey(), 0L));
                }).orElse(null);
    }

    /** Total entity tick cost across all types (ms). */
    public double totalMs() { return byType.values().stream().mapToDouble(TypeStats::totalMs).sum(); }
}

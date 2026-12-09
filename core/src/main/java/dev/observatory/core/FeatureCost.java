package dev.observatory.core;

import java.util.Objects;

/**
 * Per-feature / per-structure cost (prompt §4.6). One instance aggregates
 * all executions of a single registry key (PlacedFeature, ConfiguredFeature,
 * biome, structure, structure set, or any resource key). Self vs inclusive
 * follow the same rule as {@link Aggregation}: self = inclusive - children,
 * clamped at 0. Placement attempts vs successes are kept apart so a feature
 * that is attempted often but rarely places is visible as such.
 */
public final class FeatureCost {
    public static final class Stats {
        public long executions;
        public long attempts;
        public long successes;
        public long errors;
        public long selfNs;
        public long inclusiveNs;
        private final Percentiles durationsMs;

        public Stats() { this.durationsMs = new Percentiles(1024); }

        public double selfMs() { return selfNs / 1_000_000.0; }
        public double inclusiveMs() { return inclusiveNs / 1_000_000.0; }
        public double avgSelfMs() { return executions == 0 ? 0 : selfMs() / executions; }
        public double p50Ms() { return durationsMs.p50(); }
        public double p95Ms() { return durationsMs.p95(); }
        public double p99Ms() { return durationsMs.p99(); }
        public double maxMs() { return durationsMs.maxMs(); }
        public double successRate() { return attempts == 0 ? Double.NaN : (double) successes / attempts; }
    }

    private final String key;      // registry id, e.g. minecraft:oak or terralith:volcano
    private final String kind;     // placed_feature | configured_feature | biome | structure | structure_set | resource
    private final String modId;    // nullable: null = unattributed, never fabricated
    private final Stats stats = new Stats();

    public FeatureCost(String key, String kind, String modId) {
        if (key == null || key.isBlank()) throw new IllegalArgumentException("key is required");
        if (kind == null || kind.isBlank()) throw new IllegalArgumentException("kind is required");
        this.key = key;
        this.kind = kind;
        this.modId = modId;
    }

    public String key() { return key; }
    public String kind() { return kind; }
    public String modId() { return modId; }
    public Stats stats() { return stats; }

    /** Records one execution. durations must be >= 0; attempts/successes are counts for this execution. */
    public synchronized void add(long inclusiveNs, long childInclusiveNs, long durationMs,
                                 long attempts, long successes, boolean error) {
        if (inclusiveNs < 0 || childInclusiveNs < 0 || durationMs < 0 || attempts < 0 || successes < 0)
            throw new IllegalArgumentException("costs/counts must be >= 0");
        if (successes > attempts) throw new IllegalArgumentException("successes cannot exceed attempts");
        stats.executions++;
        stats.attempts += attempts;
        stats.successes += successes;
        if (error) stats.errors++;
        stats.selfNs += Math.max(0, inclusiveNs - childInclusiveNs);
        stats.inclusiveNs += inclusiveNs;
        stats.durationsMs.add(durationMs);
    }

    public synchronized void add(long inclusiveNs, long durationMs, long attempts, long successes) {
        add(inclusiveNs, 0, durationMs, attempts, successes, false);
    }

    @Override public boolean equals(Object o) {
        return o instanceof FeatureCost f && key.equals(f.key) && kind.equals(f.kind) && Objects.equals(modId, f.modId);
    }
    @Override public int hashCode() { return Objects.hash(key, kind, modId); }
}

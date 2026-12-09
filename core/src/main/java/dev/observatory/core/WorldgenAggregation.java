package dev.observatory.core;

import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Aggregation over worldgen work (prompt §4.6): per-feature/structure/biome
 * costs, per-stage totals, and throughput counters. Cardinality is bounded:
 * at most {@link #MAX_KEYS} distinct feature keys are tracked; beyond that
 * further keys are folded into an "other" bucket and counted, never stored
 * unboundedly (prompt §3.3 cardinality limits).
 */
public final class WorldgenAggregation {
    public static final int MAX_KEYS = 4096;
    public static final String OTHER_KEY = "__other__";

    private final Map<String, FeatureCost> byKey = new ConcurrentHashMap<>();
    private final Map<Worldgen.ChunkStage, FeatureCost> byStage = new ConcurrentHashMap<>();
    private final Map<String, Long> stageTotalNs = new ConcurrentHashMap<>();
    private final Map<String, Long> stageExecutions = new ConcurrentHashMap<>();
    private long otherKeysFolded;
    private long cacheHits, cacheMisses;
    private long chunksRequested, chunksGenerated, chunksLoaded, chunksUnloaded, chunksRendered;
    private long retries, cancellations, errors;
    private long ioBytesRead, ioBytesWritten;

    /** Records one feature/structure execution. */
    public void addFeature(String key, String kind, String modId,
                           long inclusiveNs, long childInclusiveNs, long durationMs,
                           long attempts, long successes, boolean error) {
        FeatureCost fc = byKey.computeIfAbsent(key, k -> {
            if (byKey.size() >= MAX_KEYS) { otherKeysFolded++; return byKey.computeIfAbsent(OTHER_KEY, o -> new FeatureCost(OTHER_KEY, "other", null)); }
            return new FeatureCost(key, kind, modId);
        });
        fc.add(inclusiveNs, childInclusiveNs, durationMs, attempts, successes, error);
        if (error) errors++;
    }

    /** Records one stage execution (per-stage totals, independent of feature keys). */
    public void addStage(Worldgen.StageTiming t) {
        String name = t.stage() == Worldgen.ChunkStage.CUSTOM ? t.customStageName() : t.stage().name();
        stageTotalNs.merge(name, t.processNs(), Long::sum);
        stageExecutions.merge(name, 1L, Long::sum);
        byStage.computeIfAbsent(t.stage(), s -> new FeatureCost("stage:" + name, "stage", null))
                .add(t.processNs(), 0, (long) t.processMs(), 1, 1, false);
        if (t.cacheHit()) cacheHits++; else cacheMisses++;
        chunksGenerated++;
    }

    /** Records a chunk lifecycle event (requested / loaded / unloaded / rendered). */
    public synchronized void chunkEvent(String kind) {
        switch (kind) {
            case "requested" -> chunksRequested++;
            case "generated" -> chunksGenerated++;
            case "loaded" -> chunksLoaded++;
            case "unloaded" -> chunksUnloaded++;
            case "rendered" -> chunksRendered++;
            case "retry" -> retries++;
            case "cancelled" -> cancellations++;
            default -> throw new IllegalArgumentException("unknown chunk event kind: " + kind);
        }
    }

    public synchronized void io(long bytesRead, long bytesWritten) {
        if (bytesRead < 0 || bytesWritten < 0) throw new IllegalArgumentException("io bytes must be >= 0");
        ioBytesRead += bytesRead; ioBytesWritten += bytesWritten;
    }

    public Map<String, FeatureCost.Stats> featureStats() {
        Map<String, FeatureCost.Stats> out = new LinkedHashMap<>();
        byKey.forEach((k, v) -> out.put(k, v.stats()));
        return Collections.unmodifiableMap(out);
    }

    /** Per-stage total process time (ms) and execution counts. */
    public Map<String, Long> stageTotalNs() { return Collections.unmodifiableMap(new HashMap<>(stageTotalNs)); }
    public Map<String, Long> stageExecutions() { return Collections.unmodifiableMap(new HashMap<>(stageExecutions)); }

    public double cacheHitRate() {
        long total = cacheHits + cacheMisses;
        return total == 0 ? Double.NaN : (double) cacheHits / total;
    }
    public long otherKeysFolded() { return otherKeysFolded; }
    public long chunksRequested() { return chunksRequested; }
    public long chunksGenerated() { return chunksGenerated; }
    public long chunksLoaded() { return chunksLoaded; }
    public long chunksUnloaded() { return chunksUnloaded; }
    public long chunksRendered() { return chunksRendered; }
    public long retries() { return retries; }
    public long cancellations() { return cancellations; }
    public long errors() { return errors; }
    public long ioBytesRead() { return ioBytesRead; }
    public long ioBytesWritten() { return ioBytesWritten; }

    /** Throughput snapshot for a window of {@code windowSeconds}. */
    public Worldgen.Throughput throughput(double windowSeconds) {
        Worldgen.Throughput t = new Worldgen.Throughput(windowSeconds);
        t.requested = chunksRequested; t.generated = chunksGenerated;
        t.loaded = chunksLoaded; t.unloaded = chunksUnloaded; t.rendered = chunksRendered;
        t.ioBytesRead = ioBytesRead; t.ioBytesWritten = ioBytesWritten;
        t.retries = retries; t.cancellations = cancellations; t.errors = errors;
        return t;
    }
}

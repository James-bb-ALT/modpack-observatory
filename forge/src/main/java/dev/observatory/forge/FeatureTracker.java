package dev.observatory.forge;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Per-feature / per-stage cost aggregation and duplicate-work detection
 * (M4, prompt §4.6).
 *
 * <p>Pure Java — no Minecraft/Forge dependency, unit-tested. It aggregates
 * only durations that a verified hook feeds it. In the M4 slice the only
 * feeders are {@link WorldgenTracker} (chunk lifecycle / duplicate
 * detection) and {@link WorldgenStats} (stage counts); <b>per-
 * {@code PlacedFeature} timing is not measured in-game</b> because no
 * Forge 1.20.1 event reports it — that would need a mixin into
 * {@code ChunkGenerator} / {@code PlacedFeature#place}, which this module
 * does not ship. {@link #capabilityGap()} names the missing hook exactly.
 * A feature with no samples is reported as {@code not measured}, never
 * as zero cost.
 *
 * <p>Duplicate detection follows the prompt's identity rule:
 * {@code (pipeline, dimension, chunk, stage, epoch)} — an execution of an
 * identity already executed (and not marked coalesced/cancelled) counts
 * as a duplicate. Legitimate retries after failure and user-requested
 * regeneration must be marked coalesced/cancelled by the caller, or they
 * will (correctly, by this definition) count as duplicates and must be
 * triaged by a human.
 */
public final class FeatureTracker {
    /** Hard cap on distinct registry ids tracked; beyond it, ids are dropped and counted. */
    public static final int MAX_FEATURES = 256;
    /** Hard cap on distinct request identities tracked for duplicate detection. */
    public static final int MAX_REQUESTS = 4096;

    public static final String CAPABILITY_GAP =
            "per-feature timing not measured: no Forge 1.20.1 event reports "
                    + "PlacedFeature/ConfiguredFeature cost; a mixin into "
                    + "ChunkGenerator/PlacedFeature.place (or a generator-specific API) "
                    + "is required and is not shipped in this slice";

    private final Map<String, FeatureStats> features = new LinkedHashMap<>();
    private final Map<String, StageStats> stages = new LinkedHashMap<>();
    private final Map<String, Integer> requestExecutions = new LinkedHashMap<>();

    private long droppedFeatures;
    private long droppedRequests;
    private long duplicateExecutions;
    private long totalRequests;

    /** Records one feature execution (duration measured by the caller, never invented). */
    public synchronized void recordFeature(String registryId, String dimension,
            long durationNs, boolean success) {
        if (registryId == null || registryId.isEmpty()) {
            return;
        }
        FeatureStats s = features.get(registryId);
        if (s == null) {
            if (features.size() >= MAX_FEATURES) {
                droppedFeatures++;
                return;
            }
            s = new FeatureStats(registryId, dimension);
            features.put(registryId, s);
        }
        s.record(durationNs, success);
    }

    /** Records one generation-stage execution (stage name, e.g. a ChunkStatus name). */
    public synchronized void recordStage(String stage, long durationNs) {
        if (stage == null || stage.isEmpty()) {
            return;
        }
        StageStats s = stages.computeIfAbsent(stage, StageStats::new);
        s.record(durationNs);
    }

    /**
     * Notes one generation request. Returns true when this identity was
     * already executed — i.e. a duplicate execution. Callers must pass
     * {@code coalescedOrCancelled=true} for requests that were merged with
     * an in-flight request, cancelled before execution, or are a legitimate
     * retry/regeneration; those are counted as requests but never as
     * duplicates.
     */
    public synchronized boolean noteRequest(String pipeline, String dimension,
            int chunkX, int chunkZ, String stage, long epoch, boolean coalescedOrCancelled) {
        totalRequests++;
        String key = pipeline + "|" + dimension + "|" + chunkX + "," + chunkZ + "|" + stage + "|" + epoch;
        Integer executions = requestExecutions.get(key);
        if (executions == null) {
            if (requestExecutions.size() >= MAX_REQUESTS) {
                droppedRequests++;
                return false;
            }
            requestExecutions.put(key, 1);
            return false;
        }
        requestExecutions.put(key, executions + 1);
        if (!coalescedOrCancelled) {
            duplicateExecutions++;
            return true;
        }
        return false;
    }

    /** Stages in {@code expected} that never appear in {@code completed}. Pure set logic. */
    public static List<String> missingStages(Set<String> expected, Set<String> completed) {
        List<String> missing = new ArrayList<>();
        for (String stage : expected) {
            if (!completed.contains(stage)) {
                missing.add(stage);
            }
        }
        return missing;
    }

    public static String capabilityGap() {
        return CAPABILITY_GAP;
    }

    public synchronized Snapshot snapshot() {
        List<FeatureStats> top = new ArrayList<>(features.values());
        top.sort((a, b) -> Long.compare(b.totalNs(), a.totalNs()));
        if (top.size() > 10) {
            top = top.subList(0, 10);
        }
        Map<String, StageSummary> stageSummaries = new LinkedHashMap<>();
        for (StageStats s : stages.values()) {
            stageSummaries.put(s.name(), new StageSummary(s.count(), s.meanMs(), s.maxMs()));
        }
        return new Snapshot(
                List.copyOf(top),
                Map.copyOf(stageSummaries),
                totalRequests,
                duplicateExecutions,
                droppedFeatures,
                droppedRequests);
    }

    /** One feature's aggregated cost. Durations are caller-measured; empty means not measured. */
    public static final class FeatureStats {
        private final String registryId;
        private final String dimension;
        private final Stats samples = new Stats(128);
        private long attempts;
        private long successes;
        private long errors;
        private long totalNs;
        private long maxNs;

        FeatureStats(String registryId, String dimension) {
            this.registryId = registryId;
            this.dimension = dimension;
        }

        void record(long durationNs, boolean success) {
            attempts++;
            if (success) {
                successes++;
            } else {
                errors++;
            }
            totalNs += durationNs;
            maxNs = Math.max(maxNs, durationNs);
            samples.add(durationNs / 1_000_000.0);
        }

        public String registryId() {
            return registryId;
        }

        public String dimension() {
            return dimension;
        }

        public long attempts() {
            return attempts;
        }

        public long successes() {
            return successes;
        }

        public long errors() {
            return errors;
        }

        public long totalNs() {
            return totalNs;
        }

        public double totalMs() {
            return totalNs / 1_000_000.0;
        }

        public double meanMs() {
            return samples.mean();
        }

        public double p95Ms() {
            return samples.percentile(95);
        }

        public double maxMs() {
            return maxNs / 1_000_000.0;
        }
    }

    private static final class StageStats {
        private final String name;
        private final Stats samples = new Stats(256);
        private long count;

        StageStats(String name) {
            this.name = name;
        }

        void record(long durationNs) {
            count++;
            samples.add(durationNs / 1_000_000.0);
        }

        String name() {
            return name;
        }

        long count() {
            return count;
        }

        double meanMs() {
            return samples.mean();
        }

        double maxMs() {
            return samples.max();
        }
    }

    public record StageSummary(long count, double meanMs, double maxMs) {
    }

    public record Snapshot(
            List<FeatureStats> topFeatures,
            Map<String, StageSummary> stages,
            long totalRequests,
            long duplicateExecutions,
            long droppedFeatures,
            long droppedRequests) {
    }
}

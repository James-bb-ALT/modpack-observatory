package dev.observatory.core;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * LOD pipeline flow model (prompt §4.6, Distant Horizons-style).
 * request -> queue -> generation (vanilla/custom) -> LOD data ->
 * serialization/database -> mesh build -> GPU upload -> render.
 *
 * Pipeline-agnostic by design: the pipeline is a free-form string
 * ("vanilla", "distant-horizons", "dh-turbo", "branched", "superchunk",
 * "c2me", ...) plus capability flags. NO hard dependency on any of those
 * mods and NO invented DH/SuperChunk API calls — this class models flows
 * the collector reports, it does not call into a generator.
 *
 * VRAM figures are estimates (the ledger cannot know driver overhead);
 * they are labelled as such and never presented as measured VRAM.
 */
public final class LodPipeline {
    public enum Step { REQUEST, QUEUE, GENERATION, LOD_DATA, SERIALIZATION_DB, MESH_BUILD, GPU_UPLOAD, RENDER }

    public enum GenerationKind { VANILLA, CUSTOM }

    /** Capability flags a pipeline reports (via the collector, not assumed). */
    public record Capabilities(boolean hasQueue, boolean hasDatabase, boolean hasMeshBuild,
                               boolean hasGpuUpload, boolean lodOnly, boolean supportsPriorities) {}

    /** One step execution of one flow. */
    public record StepTiming(Step step, long waitNs, long processNs, long cpuNs,
                             long ramBytesDelta, Long vramBytesEstimate, String worker,
                             String spanId, String status) {
        public StepTiming {
            if (waitNs < 0 || processNs < 0 || cpuNs < 0) throw new IllegalArgumentException("durations must be >= 0");
            Objects.requireNonNull(step, "step is required");
            Objects.requireNonNull(spanId, "spanId is required");
            Objects.requireNonNull(status, "status is required");
        }
        public double processMs() { return processNs / 1_000_000.0; }
        public double waitMs() { return waitNs / 1_000_000.0; }
    }

    /** Database step detail (only when the pipeline has a database). */
    public record DbStats(long reads, long writes, long bytesRead, long bytesWritten,
                          double readLatencyMs, double writeLatencyMs, long sizeBytes) {}

    public static final class Flow {
        private final String flowId;
        private final String pipeline;
        private final GenerationKind generationKind;
        private final Worldgen.ChunkId chunk;
        private final int priority;
        private final Map<Step, StepTiming> steps = new LinkedHashMap<>();
        private DbStats dbStats;
        private String outcome = "pending"; // pending | complete | cancelled | error | retry
        private int retries;

        public Flow(String flowId, String pipeline, GenerationKind generationKind,
                    Worldgen.ChunkId chunk, int priority) {
            if (flowId == null || flowId.isBlank()) throw new IllegalArgumentException("flowId is required");
            if (pipeline == null || pipeline.isBlank()) throw new IllegalArgumentException("pipeline is required");
            this.flowId = flowId; this.pipeline = pipeline;
            this.generationKind = Objects.requireNonNull(generationKind, "generationKind is required");
            this.chunk = Objects.requireNonNull(chunk, "chunk is required");
            this.priority = priority;
        }

        public void addStep(StepTiming t) {
            // Steps must arrive in pipeline order (a step may repeat only via a retry, recorded separately).
            if (steps.containsKey(t.step())) throw new IllegalArgumentException("step " + t.step() + " already recorded for flow " + flowId);
            Step prev = steps.isEmpty() ? null : new ArrayList<>(steps.keySet()).get(steps.size() - 1);
            if (prev != null && t.step().ordinal() < prev.ordinal())
                throw new IllegalArgumentException("steps out of order: " + prev + " then " + t.step());
            steps.put(t.step(), t);
        }

        public void setDbStats(DbStats d) { this.dbStats = d; }
        public void setOutcome(String outcome) {
            if (!List.of("pending", "complete", "cancelled", "error", "retry").contains(outcome))
                throw new IllegalArgumentException("unknown outcome: " + outcome);
            this.outcome = outcome;
        }
        public void incrementRetries() { retries++; }

        public String flowId() { return flowId; }
        public String pipeline() { return pipeline; }
        public GenerationKind generationKind() { return generationKind; }
        public Worldgen.ChunkId chunk() { return chunk; }
        public int priority() { return priority; }
        public Map<Step, StepTiming> steps() { return Map.copyOf(steps); }
        public DbStats dbStats() { return dbStats; }
        public String outcome() { return outcome; }
        public int retries() { return retries; }

        /** Total wall time across recorded steps (wait + process per step). Gaps between steps are not counted. */
        public long totalStepNs() {
            return steps.values().stream().mapToLong(s -> s.waitNs() + s.processNs()).sum();
        }
        /** Time spent waiting (queue + DB + upload waits), i.e. not doing work. */
        public long totalWaitNs() { return steps.values().stream().mapToLong(StepTiming::waitNs).sum(); }
        /** Sum of VRAM estimates across steps that report one; null when no step reports an estimate. */
        public Long totalVramEstimateBytes() {
            long sum = 0; boolean any = false;
            for (StepTiming s : steps.values()) if (s.vramBytesEstimate() != null) { sum += s.vramBytesEstimate(); any = true; }
            return any ? sum : null;
        }
        /** Missing steps between the first and last recorded step (a gap in the flow). */
        public List<Step> missingSteps() {
            if (steps.isEmpty()) return List.of(Step.values());
            int first = steps.keySet().stream().mapToInt(Step::ordinal).min().orElse(0);
            int last = steps.keySet().stream().mapToInt(Step::ordinal).max().orElse(0);
            List<Step> missing = new ArrayList<>();
            for (int i = first; i <= last; i++) if (!steps.containsKey(Step.values()[i])) missing.add(Step.values()[i]);
            return missing;
        }
    }
}

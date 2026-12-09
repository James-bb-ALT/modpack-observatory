package dev.observatory.core;

import java.util.List;
import java.util.Objects;

/**
 * M4 worldgen domain model (prompt §4.6, P0).
 *
 * ChunkStatus order verified against the real 1.20.1 mojmap
 * ({@code ~/workspace/.tmp/client.txt}, class
 * {@code net.minecraft.world.level.chunk.ChunkStatus}):
 * EMPTY, STRUCTURE_STARTS, STRUCTURE_REFERENCES, BIOMES, NOISE, SURFACE,
 * CARVERS, FEATURES, INITIALIZE_LIGHT, LIGHT, SPAWN, FULL.
 * FullChunkStatus (server-side promotion): INACCESSIBLE, BLOCK_TICKING,
 * ENTITY_TICKING, FULL. Modded pipelines may register extra statuses;
 * those are represented as {@link ChunkStage#CUSTOM} with the registered
 * name kept in the timing record, never silently mapped onto a vanilla
 * stage.
 *
 * All durations are nanoseconds on the emitting process's monotonic clock.
 * Queue wait, process time and end-to-end latency are kept separate and
 * are never summed as if they were sequential work on one thread.
 */
public final class Worldgen {
    private Worldgen() {}

    /** Vanilla 1.20.1 generation stages, in real pipeline order. */
    public enum ChunkStage {
        EMPTY, STRUCTURE_STARTS, STRUCTURE_REFERENCES, BIOMES, NOISE, SURFACE,
        CARVERS, FEATURES, INITIALIZE_LIGHT, LIGHT, SPAWN, FULL,
        /** Modded/registered stage whose name is not one of the above. */
        CUSTOM;

        /** True when this stage is at or after {@code other} in pipeline order. CUSTOM is unordered. */
        public boolean isOrAfter(ChunkStage other) {
            if (this == CUSTOM || other == CUSTOM) return false;
            return ordinal() <= FULL.ordinal() && ordinal() >= other.ordinal();
        }

        public static ChunkStage fromName(String name) {
            if (name == null) throw new IllegalArgumentException("stage name is required");
            for (ChunkStage s : values()) if (s.name().equals(name)) return s;
            return CUSTOM;
        }

        /** Ordered list of the vanilla stages (excludes CUSTOM). */
        public static List<ChunkStage> vanillaOrder() {
            return List.of(EMPTY, STRUCTURE_STARTS, STRUCTURE_REFERENCES, BIOMES, NOISE, SURFACE,
                    CARVERS, FEATURES, INITIALIZE_LIGHT, LIGHT, SPAWN, FULL);
        }
    }

    /** Server-side promotion state (FullChunkStatus). */
    public enum FullStatus { INACCESSIBLE, BLOCK_TICKING, ENTITY_TICKING, FULL }

    /** Generation pipeline that produced a chunk. Free-form string so DH/Turbo/Branched/SuperChunk/C2ME/vanilla are all representable without a hard dependency. */
    public record Pipeline(String name, boolean isVanilla, boolean lodOnly) {
        public Pipeline {
            if (name == null || name.isBlank()) throw new IllegalArgumentException("pipeline name is required");
        }
        public static Pipeline vanilla() { return new Pipeline("vanilla", true, false); }
        public static Pipeline of(String name) { return new Pipeline(name, "vanilla".equals(name), false); }
    }

    /** Identity of one chunk-generation unit. Epoch distinguishes regeneration of the same chunk. */
    public record ChunkId(String dimension, int x, int z, long generationEpoch, Pipeline pipeline) {
        public ChunkId {
            if (dimension == null || dimension.isBlank()) throw new IllegalArgumentException("dimension is required");
            Objects.requireNonNull(pipeline, "pipeline is required");
        }
        public String key() { return dimension + ":" + x + "," + z + "#" + generationEpoch + "@" + pipeline.name(); }
    }

    /** One stage execution for one chunk: wait vs process vs end-to-end are separate. */
    public record StageTiming(ChunkId chunk, ChunkStage stage, String customStageName,
                              long queueWaitNs, long processNs, long endToEndNs,
                              long neighbourWaitNs, boolean cacheHit, String requester,
                              String executor, String spanId, String status) {
        public StageTiming {
            if (queueWaitNs < 0 || processNs < 0 || endToEndNs < 0 || neighbourWaitNs < 0)
                throw new IllegalArgumentException("durations must be >= 0");
            if (processNs > endToEndNs) throw new IllegalArgumentException("process time cannot exceed end-to-end time");
            if (stage == ChunkStage.CUSTOM && (customStageName == null || customStageName.isBlank()))
                throw new IllegalArgumentException("CUSTOM stage needs a registered name");
            Objects.requireNonNull(chunk, "chunk is required");
            Objects.requireNonNull(spanId, "spanId is required");
            if (status == null || status.isBlank()) throw new IllegalArgumentException("status is required");
        }
        public double processMs() { return processNs / 1_000_000.0; }
        public double queueWaitMs() { return queueWaitNs / 1_000_000.0; }
        public double endToEndMs() { return endToEndNs / 1_000_000.0; }
    }

    /** Outcome of a whole chunk production (all stages, or the failure that stopped it). */
    public record ChunkProduction(ChunkId chunk, ChunkStage requestedStatus, ChunkStage actualStatus,
                                  long startedNs, long endedNs, boolean fromDisk, boolean error,
                                  String errorKind, List<StageTiming> stages) {
        public ChunkProduction {
            Objects.requireNonNull(chunk, "chunk is required");
            if (endedNs < startedNs) throw new IllegalArgumentException("endedNs < startedNs");
            stages = stages == null ? List.of() : List.copyOf(stages);
            // Stages must not go backwards in pipeline order (CUSTOM stages are exempt: unordered).
            ChunkStage prev = null;
            for (StageTiming t : stages) {
                if (prev != null && t.stage() != ChunkStage.CUSTOM && prev != ChunkStage.CUSTOM
                        && t.stage().ordinal() < prev.ordinal())
                    throw new IllegalArgumentException("stages out of order: " + prev + " then " + t.stage());
                prev = t.stage();
            }
        }
        public long endToEndNs() { return endedNs - startedNs; }
        public double endToEndMs() { return endToEndNs() / 1_000_000.0; }
        /** True when the chunk reached at least the requested status. */
        public boolean reachedRequested() {
            if (requestedStatus == ChunkStage.CUSTOM || actualStatus == ChunkStage.CUSTOM) return actualStatus == requestedStatus;
            return actualStatus.ordinal() >= requestedStatus.ordinal();
        }
        /** Stages present in the vanilla order but missing from this production. */
        public List<ChunkStage> missingVanillaStages() {
            List<ChunkStage> missing = new java.util.ArrayList<>();
            for (ChunkStage s : ChunkStage.vanillaOrder()) {
                if (s.ordinal() > actualStatus.ordinal()) break;
                boolean present = stages.stream().anyMatch(t -> t.stage() == s);
                if (!present) missing.add(s);
            }
            return missing;
        }
    }

    /** Throughput / queue counters over one window. Rates are per second; denominators are explicit. */
    public static final class Throughput {
        public long requested, generated, loaded, unloaded, rendered;
        public long ioBytesRead, ioBytesWritten;
        public double ioReadLatencyMs, ioWriteLatencyMs;
        public int activeWorkers, maxWorkers;
        public double queueDepth, queueWaitMs, queueAgeMs;
        public long retries, cancellations, errors;
        public double windowSeconds;

        public Throughput(double windowSeconds) {
            if (windowSeconds <= 0) throw new IllegalArgumentException("windowSeconds must be > 0");
            this.windowSeconds = windowSeconds;
        }
        public double requestedPerSec() { return requested / windowSeconds; }
        public double generatedPerSec() { return generated / windowSeconds; }
        public double loadedPerSec() { return loaded / windowSeconds; }
        /** Backlog growth per second; positive means the queue is growing. */
        public double backlogPerSec() { return (requested - generated) / windowSeconds; }
    }
}

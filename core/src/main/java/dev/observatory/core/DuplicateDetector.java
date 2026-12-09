package dev.observatory.core;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Duplicate-worldgen detection (prompt §4.6, fixture T13).
 *
 * Identity is (dimension, chunk, generation epoch, stage, pipeline).
 * Only genuinely EXECUTED duplicate work is a finding. Legitimate
 * outcomes are classified, never flagged:
 * - COALESCED: two requests merged into one execution (only one ran);
 * - CANCELLED: request cancelled before execution;
 * - RETRY: re-execution after a recorded failure of the first attempt;
 * - RELOAD: re-execution after a world/resource reload (new epoch or explicit reload marker);
 * - REGENERATION: explicit user/mod-requested regeneration (new epoch).
 * A second EXECUTED record for the same identity, with no failure/reload/
 * regeneration justification, is duplicate work. Evidence carries both
 * executions' span ids and timestamps so the dashboard can link to them.
 */
public final class DuplicateDetector {
    public enum Disposition { EXECUTED, COALESCED, CANCELLED, RETRY, RELOAD, REGENERATION }

    public record Execution(Worldgen.ChunkId chunk, Worldgen.ChunkStage stage, Disposition disposition,
                            String spanId, long startNs, long endNs, String note) {
        public Execution {
            Objects.requireNonNull(chunk, "chunk is required");
            Objects.requireNonNull(stage, "stage is required");
            Objects.requireNonNull(disposition, "disposition is required");
            Objects.requireNonNull(spanId, "spanId is required");
            if (endNs < startNs) throw new IllegalArgumentException("endNs < startNs");
        }
        public String identity() { return chunk.key() + ":" + stage.name(); }
    }

    public record Duplicate(String identity, Execution first, Execution second) {}

    private final Map<String, List<Execution>> byIdentity = new LinkedHashMap<>();

    public synchronized void record(Execution e) {
        byIdentity.computeIfAbsent(e.identity(), k -> new ArrayList<>()).add(e);
    }

    /** All genuinely duplicated identities (2+ EXECUTED executions). */
    public synchronized List<Duplicate> duplicates() {
        List<Duplicate> out = new ArrayList<>();
        for (Map.Entry<String, List<Execution>> e : byIdentity.entrySet()) {
            List<Execution> executed = e.getValue().stream()
                    .filter(x -> x.disposition() == Disposition.EXECUTED).toList();
            if (executed.size() >= 2) out.add(new Duplicate(e.getKey(), executed.get(0), executed.get(1)));
        }
        return out;
    }

    public synchronized long executedCount() {
        return byIdentity.values().stream().flatMap(List::stream)
                .filter(x -> x.disposition() == Disposition.EXECUTED).count();
    }

    public synchronized long requestCount() {
        return byIdentity.values().stream().mapToLong(List::size).sum();
    }

    /** Ratio of duplicate executions to requests; 0 when no requests. Used by the DUPLICATE_WORLDGEN rule input. */
    public synchronized double duplicateRatio() {
        long req = requestCount();
        if (req == 0) return 0;
        long dup = duplicates().size();
        return (double) dup / req;
    }
}

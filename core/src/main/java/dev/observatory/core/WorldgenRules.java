package dev.observatory.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * M4 diagnostic rules (prompt §4.11), extending {@link DiagnosticRules}.
 * Reuses its Finding/Confidence/Severity types and its rule-version
 * contract. Each rule has a positive AND a negative test in WorldgenTests.
 *
 * - LOD_BACKLOG: an LOD pipeline step whose queue is old/growing while the
 *   step's workers are maxed (flow ids + step name in evidence).
 * - REBUILD_STORM: chunk rebuilds above threshold with a high share of
 *   redundant rebuilds (same chunk rebuilt without an invalidation reason).
 * - CHUNK_TICKET_LEAK: leak suspects from {@link TicketTracker} — only
 *   after the grace period, only for SHOULD_EXPIRE policies; spawn and
 *   forceload tickets are never suspects (see TicketTracker).
 * - WORLDGEN_HOT: one feature/structure/stage holds >= 30% of worldgen
 *   cost in the window, with coverage reported; a hot feature that is
 *   simply doing its declared work is a competing hypothesis, not proof.
 *
 * Callers evaluate both rule sets: {@link DiagnosticRules#evaluateAll}
 * plus {@link #evaluateAll(Metrics)} (or the combined overload in
 * DiagnosticRules).
 */
public final class WorldgenRules {
    public static final String VERSION = "1.0.0";

    /** Input snapshot for M4 rules. Absent data is null — never converted to zero. */
    public record Metrics(
            // LOD pipeline step backlog
            String lodStep, Double lodQueueDepth, Double lodQueueAgeMs, Double lodQueueGrowthPerSec,
            Integer lodActiveWorkers, Integer lodMaxWorkers,
            // rebuilds
            Long rebuilds, Long redundantRebuilds, Double rebuildWindowSeconds,
            // tickets
            Integer ticketLeakSuspects, List<String> ticketSuspectIds,
            // worldgen costs: registry id -> self ms in window; coverage 0..1
            java.util.Map<String, Double> worldgenCostMsByKey, Double worldgenCoverage) {
        public static Builder builder() { return new Builder(); }

        public static final class Builder {
            private String lodStep; private Double lodQueueDepth, lodQueueAgeMs, lodQueueGrowthPerSec;
            private Integer lodActiveWorkers, lodMaxWorkers;
            private Long rebuilds, redundantRebuilds; private Double rebuildWindowSeconds;
            private Integer ticketLeakSuspects; private List<String> ticketSuspectIds;
            private java.util.Map<String, Double> worldgenCostMsByKey; private Double worldgenCoverage;

            public Builder lodStep(String v) { lodStep = v; return this; }
            public Builder lodQueueDepth(Double v) { lodQueueDepth = v; return this; }
            public Builder lodQueueAgeMs(Double v) { lodQueueAgeMs = v; return this; }
            public Builder lodQueueGrowthPerSec(Double v) { lodQueueGrowthPerSec = v; return this; }
            public Builder lodActiveWorkers(Integer v) { lodActiveWorkers = v; return this; }
            public Builder lodMaxWorkers(Integer v) { lodMaxWorkers = v; return this; }
            public Builder rebuilds(Long v) { rebuilds = v; return this; }
            public Builder redundantRebuilds(Long v) { redundantRebuilds = v; return this; }
            public Builder rebuildWindowSeconds(Double v) { rebuildWindowSeconds = v; return this; }
            public Builder ticketLeakSuspects(Integer v) { ticketLeakSuspects = v; return this; }
            public Builder ticketSuspectIds(List<String> v) { ticketSuspectIds = v; return this; }
            public Builder worldgenCostMsByKey(java.util.Map<String, Double> v) { worldgenCostMsByKey = v; return this; }
            public Builder worldgenCoverage(Double v) { worldgenCoverage = v; return this; }
            public Metrics build() {
                return new Metrics(lodStep, lodQueueDepth, lodQueueAgeMs, lodQueueGrowthPerSec,
                        lodActiveWorkers, lodMaxWorkers, rebuilds, redundantRebuilds, rebuildWindowSeconds,
                        ticketLeakSuspects, ticketSuspectIds, worldgenCostMsByKey, worldgenCoverage);
            }
        }
    }

    public static List<DiagnosticRules.Finding> evaluateAll(Metrics m) {
        List<DiagnosticRules.Finding> out = new ArrayList<>();
        add(out, lodBacklog(m));
        add(out, rebuildStorm(m));
        add(out, chunkTicketLeak(m));
        add(out, worldgenHot(m));
        return out;
    }

    private static void add(List<DiagnosticRules.Finding> out, DiagnosticRules.Finding f) { if (f != null) out.add(f); }

    private static DiagnosticRules.Finding mk(String rule, DiagnosticRules.Severity sev, DiagnosticRules.Confidence conf,
                                              String title, String detail, List<String> evidence,
                                              List<String> competing, List<String> missing, String suggestion) {
        return new DiagnosticRules.Finding("DIAG-WG-" + rule, rule, VERSION, sev, conf, title, detail,
                evidence, competing, missing, suggestion);
    }

    /** LOD_BACKLOG: step queue old/growing with workers maxed. Idle workers or a draining queue are negative. */
    public static DiagnosticRules.Finding lodBacklog(Metrics m) {
        if (m.lodStep() == null || m.lodQueueDepth() == null || m.lodActiveWorkers() == null || m.lodMaxWorkers() == null) return null;
        boolean workersMaxed = m.lodActiveWorkers() >= m.lodMaxWorkers();
        boolean queueOld = m.lodQueueAgeMs() != null && m.lodQueueAgeMs() > 1000;
        boolean queueGrowing = m.lodQueueGrowthPerSec() != null && m.lodQueueGrowthPerSec() > 0;
        if (workersMaxed && m.lodQueueDepth() > 0 && (queueOld || queueGrowing)) {
            return mk("LOD_BACKLOG", DiagnosticRules.Severity.HIGH, DiagnosticRules.Confidence.PROBABLE,
                    "LOD pipeline step '" + m.lodStep() + "' backlogged: queue depth " + fmt(m.lodQueueDepth()),
                    "step=" + m.lodStep() + ", queueAgeMs=" + m.lodQueueAgeMs() + ", growth/s=" + m.lodQueueGrowthPerSec(),
                    List.of("metric:lod.queue_depth[step=" + m.lodStep() + "]=" + fmt(m.lodQueueDepth()),
                            "metric:lod.workers=" + m.lodActiveWorkers() + "/" + m.lodMaxWorkers()),
                    List.of("transient burst that drains on its own", "downstream step (mesh/GPU upload) is the real bottleneck"),
                    List.of("flow ids in the step queue with wait times", "per-step wait vs process time"),
                    "Check which flows are stuck in this step and whether the next step is the bottleneck.");
        }
        return null;
    }

    /** REBUILD_STORM: > 10 redundant rebuilds/s sustained, or redundant share > 50% with > 100 rebuilds. */
    public static DiagnosticRules.Finding rebuildStorm(Metrics m) {
        if (m.rebuilds() == null || m.redundantRebuilds() == null || m.rebuildWindowSeconds() == null || m.rebuildWindowSeconds() <= 0) return null;
        double redundantPerSec = m.redundantRebuilds() / m.rebuildWindowSeconds();
        double redundantShare = m.rebuilds() == 0 ? 0 : (double) m.redundantRebuilds() / m.rebuilds();
        if (redundantPerSec > 10 || (redundantShare > 0.5 && m.rebuilds() > 100)) {
            return mk("REBUILD_STORM", DiagnosticRules.Severity.MEDIUM, DiagnosticRules.Confidence.PROBABLE,
                    "Rebuild storm: " + m.redundantRebuilds() + " redundant rebuilds in " + fmt(m.rebuildWindowSeconds()) + " s (" + fmt(redundantPerSec) + "/s)",
                    "rebuilds=" + m.rebuilds() + ", redundant=" + m.redundantRebuilds() + ", share=" + fmt(redundantShare),
                    List.of("metric:render.rebuilds=" + m.rebuilds(), "metric:render.redundant_rebuilds=" + m.redundantRebuilds()),
                    List.of("legitimate rebuilds after real block changes", "rebuilds caused by a moving camera, not redundant invalidation"),
                    List.of("rebuild reasons per chunk", "invalidation source (which mod changed the chunk)"),
                    "List rebuild reasons: same-chunk rebuilds without a change event are the storm.");
        }
        return null;
    }

    /** CHUNK_TICKET_LEAK: one or more leak suspects (grace period + policy already applied by TicketTracker). */
    public static DiagnosticRules.Finding chunkTicketLeak(Metrics m) {
        if (m.ticketLeakSuspects() == null || m.ticketLeakSuspects() <= 0) return null;
        return mk("CHUNK_TICKET_LEAK", DiagnosticRules.Severity.MEDIUM, DiagnosticRules.Confidence.SUSPECTED,
                m.ticketLeakSuspects() + " chunk ticket(s) retained past the grace period",
                "suspects=" + (m.ticketSuspectIds() == null ? List.of() : m.ticketSuspectIds()),
                List.of("metric:tickets.leak_suspects=" + m.ticketLeakSuspects()),
                List.of("a mod that legitimately holds chunks longer than the grace period (policy unknown)",
                        "tickets held by a player who is still online"),
                List.of("ticket owner/reason/age for each suspect", "unload/reload control test"),
                "Suspected only: confirm with an unload/reload cycle and the ticket's expected policy.");
    }

    /** WORLDGEN_HOT: one key holds >= 30% of worldgen cost with coverage >= 0.5. */
    public static DiagnosticRules.Finding worldgenHot(Metrics m) {
        if (m.worldgenCostMsByKey() == null || m.worldgenCoverage() == null || m.worldgenCoverage() < 0.5) return null;
        double total = m.worldgenCostMsByKey().values().stream().mapToDouble(Double::doubleValue).sum();
        if (total <= 0) return null;
        for (Map.Entry<String, Double> e : m.worldgenCostMsByKey().entrySet()) {
            if (e.getValue() / total >= 0.30) {
                return mk("WORLDGEN_HOT", DiagnosticRules.Severity.HIGH, DiagnosticRules.Confidence.PROBABLE,
                        "Worldgen key " + e.getKey() + " holds " + fmt(100 * e.getValue() / total) + "% of worldgen cost",
                        "cost=" + fmt(e.getValue()) + "ms of " + fmt(total) + "ms; coverage=" + fmt(m.worldgenCoverage()),
                        List.of("metric:worldgen.cost_ms[key=" + e.getKey() + "]=" + fmt(e.getValue()),
                                "metric:worldgen.coverage=" + fmt(m.worldgenCoverage())),
                        List.of("necessary work for that feature/structure (dense forest, large structure)",
                                "work triggered by another pipeline's requests"),
                        List.of("per-stage split for " + e.getKey(), "placement counts vs baseline"),
                        "Compare placement counts against the baseline before calling the feature expensive.");
            }
        }
        return null;
    }

    private static String fmt(double v) { return String.format("%.2f", v); }
}

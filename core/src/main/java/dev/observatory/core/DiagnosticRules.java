package dev.observatory.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Deterministic diagnostic rules (prompt §4.11). Each rule takes a
 * {@link Metrics} snapshot and returns a {@link Finding} or null (no finding).
 * Every rule has a positive AND a negative test case in CoreTests.
 *
 * Confidence is separate from severity: "confirmed" requires direct evidence
 * or a reproducible intervention; most rules yield probable/suspected.
 * Findings always carry evidence refs, competing hypotheses and missing
 * evidence — never a bare verdict.
 */
public final class DiagnosticRules {
    public static final String VERSION = "1.0.0";

    public enum Confidence { CONFIRMED, PROBABLE, SUSPECTED, INCONCLUSIVE }
    public enum Severity { INFO, LOW, MEDIUM, HIGH, CRITICAL }

    public record Finding(String findingId, String ruleId, String ruleVersion,
                          Severity severity, Confidence confidence,
                          String title, String detail,
                          List<String> evidenceRefs,
                          List<String> competingHypotheses,
                          List<String> missingEvidence,
                          String suggestedInvestigation) {}

    /** Input snapshot. Absent data is null — never converted to zero. */
    public record Metrics(
            // frames (ms)
            List<Double> frameTimesMs, Double frameP99Ms, Double frameBudgetMs,
            // cpu: mod -> self ms in window; coverage 0..1 of observed cpu
            Map<String, Double> cpuSelfMsByMod, Double cpuCoverage,
            // pools
            Integer activeWorkers, Integer maxWorkers, Double queueDepth, Double queueAgeMs, Double queueGrowthPerSec,
            // allocation / heap
            Double allocRateMBs, Double gcTimeMsPerSec, List<Double> postGcHeapMB,
            // worldgen
            Integer duplicateWorldgenExecutions, Integer duplicateWorldgenRequests,
            Integer expectedStages, Integer completedStages, Boolean lodApproximationDeclared,
            // entities / events
            Map<String, Double> entityCostMsByType, Map<String, Double> eventListenerMsByListener,
            // logs
            Map<String, Integer> logLinesByFingerprint, Integer logWindowSeconds,
            // observer
            Double observerOverheadRatio, Long droppedEvents, Long totalEvents) {
        public static Builder builder() { return new Builder(); }

        /** Builder so callers/tests set only the fields a rule needs; unset = absent (null). */
        public static final class Builder {
            private List<Double> frameTimesMs;
            private Double frameP99Ms;
            private Double frameBudgetMs;
            private Map<String, Double> cpuSelfMsByMod;
            private Double cpuCoverage;
            private Integer activeWorkers;
            private Integer maxWorkers;
            private Double queueDepth;
            private Double queueAgeMs;
            private Double queueGrowthPerSec;
            private Double allocRateMBs;
            private Double gcTimeMsPerSec;
            private List<Double> postGcHeapMB;
            private Integer duplicateWorldgenExecutions;
            private Integer duplicateWorldgenRequests;
            private Integer expectedStages;
            private Integer completedStages;
            private Boolean lodApproximationDeclared;
            private Map<String, Double> entityCostMsByType;
            private Map<String, Double> eventListenerMsByListener;
            private Map<String, Integer> logLinesByFingerprint;
            private Integer logWindowSeconds;
            private Double observerOverheadRatio;
            private Long droppedEvents;
            private Long totalEvents;

            public Builder frameTimesMs(List<Double> v) { frameTimesMs = v; return this; }
            public Builder frameP99Ms(Double v) { frameP99Ms = v; return this; }
            public Builder frameBudgetMs(Double v) { frameBudgetMs = v; return this; }
            public Builder cpuSelfMsByMod(Map<String, Double> v) { cpuSelfMsByMod = v; return this; }
            public Builder cpuCoverage(Double v) { cpuCoverage = v; return this; }
            public Builder activeWorkers(Integer v) { activeWorkers = v; return this; }
            public Builder maxWorkers(Integer v) { maxWorkers = v; return this; }
            public Builder queueDepth(Double v) { queueDepth = v; return this; }
            public Builder queueAgeMs(Double v) { queueAgeMs = v; return this; }
            public Builder queueGrowthPerSec(Double v) { queueGrowthPerSec = v; return this; }
            public Builder allocRateMBs(Double v) { allocRateMBs = v; return this; }
            public Builder gcTimeMsPerSec(Double v) { gcTimeMsPerSec = v; return this; }
            public Builder postGcHeapMB(List<Double> v) { postGcHeapMB = v; return this; }
            public Builder duplicateWorldgenExecutions(Integer v) { duplicateWorldgenExecutions = v; return this; }
            public Builder duplicateWorldgenRequests(Integer v) { duplicateWorldgenRequests = v; return this; }
            public Builder expectedStages(Integer v) { expectedStages = v; return this; }
            public Builder completedStages(Integer v) { completedStages = v; return this; }
            public Builder lodApproximationDeclared(Boolean v) { lodApproximationDeclared = v; return this; }
            public Builder entityCostMsByType(Map<String, Double> v) { entityCostMsByType = v; return this; }
            public Builder eventListenerMsByListener(Map<String, Double> v) { eventListenerMsByListener = v; return this; }
            public Builder logLinesByFingerprint(Map<String, Integer> v) { logLinesByFingerprint = v; return this; }
            public Builder logWindowSeconds(Integer v) { logWindowSeconds = v; return this; }
            public Builder observerOverheadRatio(Double v) { observerOverheadRatio = v; return this; }
            public Builder droppedEvents(Long v) { droppedEvents = v; return this; }
            public Builder totalEvents(Long v) { totalEvents = v; return this; }

            public Metrics build() {
                return new Metrics(frameTimesMs, frameP99Ms, frameBudgetMs, cpuSelfMsByMod, cpuCoverage,
                        activeWorkers, maxWorkers, queueDepth, queueAgeMs, queueGrowthPerSec,
                        allocRateMBs, gcTimeMsPerSec, postGcHeapMB,
                        duplicateWorldgenExecutions, duplicateWorldgenRequests,
                        expectedStages, completedStages, lodApproximationDeclared,
                        entityCostMsByType, eventListenerMsByListener,
                        logLinesByFingerprint, logWindowSeconds,
                        observerOverheadRatio, droppedEvents, totalEvents);
            }
        }
    }

    private static int counter = 0;
    private static synchronized String nextId() { return String.format("DIAG-%04d", ++counter); }

    public static List<Finding> evaluateAll(Metrics m) {
        List<Finding> out = new ArrayList<>();
        add(out, frameSpike(m));
        add(out, cpuHot(m));
        add(out, poolSaturation(m));
        add(out, allocationChurn(m));
        add(out, heapRetention(m));
        add(out, duplicateWorldgen(m));
        add(out, worldgenIncomplete(m));
        add(out, entityHot(m));
        add(out, eventHot(m));
        add(out, logSpam(m));
        add(out, observerOverhead(m));
        return out;
    }

    /** Combined evaluation: the 11 base rules plus the M4 worldgen rules (pass null worldgen metrics to skip them). */
    public static List<Finding> evaluateAll(Metrics m, WorldgenRules.Metrics w) {
        List<Finding> out = evaluateAll(m);
        if (w != null) out.addAll(WorldgenRules.evaluateAll(w));
        return out;
    }

    /** Combined evaluation: base + M4 worldgen + M5 memory rules (pass null to skip a set). */
    public static List<Finding> evaluateAll(Metrics m, WorldgenRules.Metrics w, MemoryRules.Metrics mem) {
        List<Finding> out = evaluateAll(m, w);
        if (mem != null) out.addAll(MemoryRules.evaluateAll(mem));
        return out;
    }

    /** Combined evaluation: base + M4 + M5 + M6 rules (pass null to skip a set). */
    public static List<Finding> evaluateAll(Metrics m, WorldgenRules.Metrics w, MemoryRules.Metrics mem, M6Rules.Metrics m6) {
        List<Finding> out = evaluateAll(m, w, mem);
        if (m6 != null) out.addAll(M6Rules.evaluateAll(m6));
        return out;
    }

    private static void add(List<Finding> out, Finding f) { if (f != null) out.add(f); }

    private static Finding mk(String rule, Severity sev, Confidence conf, String title, String detail,
                              List<String> evidence, List<String> competing, List<String> missing, String suggestion) {
        return new Finding(nextId(), rule, VERSION, sev, conf, title, detail, evidence, competing, missing, suggestion);
    }

    /** FRAME_SPIKE: p99 frametime exceeds budget by >50% with enough samples. Negative: warmup/menu-level spikes excluded by caller via budget; here a p99 within budget is negative. */
    public static Finding frameSpike(Metrics m) {
        if (m.frameP99Ms() == null || m.frameBudgetMs() == null || m.frameTimesMs() == null) return null;
        if (m.frameTimesMs().size() < 30) return null; // too few samples: inconclusive, not a finding
        if (m.frameP99Ms() > m.frameBudgetMs() * 1.5) {
            return mk("FRAME_SPIKE", Severity.HIGH, Confidence.PROBABLE,
                    "p99 frametime " + fmt(m.frameP99Ms()) + " ms exceeds budget " + fmt(m.frameBudgetMs()) + " ms",
                    "p99=" + fmt(m.frameP99Ms()) + "ms over " + m.frameTimesMs().size() + " frames; budget=" + fmt(m.frameBudgetMs()) + "ms",
                    List.of("metric:frame.p99_ms=" + fmt(m.frameP99Ms()), "metric:frame.count=" + m.frameTimesMs().size()),
                    List.of("shader warmup / first frames", "menu or loading phase, not gameplay", "single external hitch (GC/OS)"),
                    List.of("worst-frame span tree", "phase breakdown of worst frames"),
                    "Inspect worst frames in Frame Inspector; check whether spike repeats after warmup.");
        }
        return null;
    }

    /** CPU_HOT: one mod holds >=40% of observed CPU self time with coverage >= 0.5. */
    public static Finding cpuHot(Metrics m) {
        if (m.cpuSelfMsByMod() == null || m.cpuCoverage() == null || m.cpuCoverage() < 0.5) return null;
        double total = m.cpuSelfMsByMod().values().stream().mapToDouble(Double::doubleValue).sum();
        if (total <= 0) return null;
        for (Map.Entry<String, Double> e : m.cpuSelfMsByMod().entrySet()) {
            if (e.getValue() / total >= 0.40) {
                return mk("CPU_HOT", Severity.HIGH, Confidence.PROBABLE,
                        "Mod " + e.getKey() + " holds " + fmt(100 * e.getValue() / total) + "% of observed CPU self time",
                        "self=" + fmt(e.getValue()) + "ms of " + fmt(total) + "ms observed; coverage=" + fmt(m.cpuCoverage()),
                        List.of("metric:cpu.self_ms[mod=" + e.getKey() + "]=" + fmt(e.getValue()), "metric:cpu.coverage=" + fmt(m.cpuCoverage())),
                        List.of("necessary work for that mod's feature (not redundant)", "work triggered by another mod's calls"),
                        List.of("per-method breakdown for " + e.getKey(), "callers of the hot methods"),
                        "Drill into the mod's hottest methods/stacks before blaming the mod.");
            }
        }
        return null;
    }

    /** POOL_SATURATION: queue growing or old, with workers at/near max. Idle workers are the negative control. */
    public static Finding poolSaturation(Metrics m) {
        if (m.activeWorkers() == null || m.maxWorkers() == null || m.queueDepth() == null) return null;
        boolean workersMaxed = m.activeWorkers() >= m.maxWorkers();
        boolean queueOld = m.queueAgeMs() != null && m.queueAgeMs() > 1000;
        boolean queueGrowing = m.queueGrowthPerSec() != null && m.queueGrowthPerSec() > 0;
        if (workersMaxed && m.queueDepth() > 0 && (queueOld || queueGrowing)) {
            return mk("POOL_SATURATION", Severity.HIGH, Confidence.PROBABLE,
                    "Worker pool saturated: " + m.activeWorkers() + "/" + m.maxWorkers() + " active, queue depth " + fmt(m.queueDepth()),
                    "queueAgeMs=" + m.queueAgeMs() + ", growth/s=" + m.queueGrowthPerSec(),
                    List.of("metric:pool.active=" + m.activeWorkers(), "metric:pool.queue_depth=" + fmt(m.queueDepth()),
                            "metric:pool.queue_age_ms=" + m.queueAgeMs()),
                    List.of("transient burst that drains on its own", "downstream bottleneck, not pool size"),
                    List.of("per-task wait vs execute time", "task provenance (who enqueued)"),
                    "Check queue age trend and who enqueues the most tasks; do not raise pool size blindly.");
        }
        return null;
    }

    /** ALLOCATION_CHURN: high alloc rate + GC time above threshold. */
    public static Finding allocationChurn(Metrics m) {
        if (m.allocRateMBs() == null || m.gcTimeMsPerSec() == null) return null;
        if (m.allocRateMBs() > 200 && m.gcTimeMsPerSec() > 50) {
            return mk("ALLOCATION_CHURN", Severity.MEDIUM, Confidence.PROBABLE,
                    "Allocation churn: " + fmt(m.allocRateMBs()) + " MB/s with " + fmt(m.gcTimeMsPerSec()) + " ms/s GC",
                    "allocRate=" + fmt(m.allocRateMBs()) + "MB/s, gc=" + fmt(m.gcTimeMsPerSec()) + "ms/s",
                    List.of("metric:alloc.rate_mb_s=" + fmt(m.allocRateMBs()), "metric:gc.ms_per_s=" + fmt(m.gcTimeMsPerSec())),
                    List.of("warmup allocation that settles", "legitimate streaming workload"),
                    List.of("allocation stacks by mod", "GC cause breakdown"),
                    "Capture allocation stacks; compare against a warmup-excluded baseline.");
        }
        return null;
    }

    /** HEAP_RETENTION: post-GC live set grows monotonically across >=3 comparable samples. Bounded cache plateau is the negative control. */
    public static Finding heapRetention(Metrics m) {
        List<Double> h = m.postGcHeapMB();
        if (h == null || h.size() < 3) return null;
        boolean rising = true;
        for (int i = 1; i < h.size(); i++) if (h.get(i) <= h.get(i - 1)) { rising = false; break; }
        double growth = h.get(h.size() - 1) - h.get(0);
        if (rising && growth > 50) {
            return mk("HEAP_RETENTION", Severity.HIGH, Confidence.SUSPECTED,
                    "Post-GC live set grew " + fmt(growth) + " MB across " + h.size() + " comparable samples",
                    "postGcHeapMB=" + h,
                    List.of("metric:heap.post_gc_mb=" + h),
                    List.of("bounded cache warming to its cap (plateau expected)", "legitimate retained world data"),
                    List.of("heap histogram diff", "paths to GC roots / dominator tree", "weak-ref lifecycle probe"),
                    "Suspected only: confirm with heap diff + unload/reload cycle before calling it a leak.");
        }
        return null;
    }

    /** DUPLICATE_WORLDGEN: executed duplications exceed 10% of requests (coalesced/cancelled excluded by input). */
    public static Finding duplicateWorldgen(Metrics m) {
        if (m.duplicateWorldgenExecutions() == null || m.duplicateWorldgenRequests() == null) return null;
        if (m.duplicateWorldgenRequests() <= 0) return null;
        double ratio = (double) m.duplicateWorldgenExecutions() / m.duplicateWorldgenRequests();
        if (ratio > 0.10) {
            return mk("DUPLICATE_WORLDGEN", Severity.MEDIUM, Confidence.PROBABLE,
                    "Duplicate worldgen: " + m.duplicateWorldgenExecutions() + " repeated executions / " + m.duplicateWorldgenRequests() + " requests (" + fmt(100 * ratio) + "%)",
                    "ratio=" + fmt(ratio),
                    List.of("metric:worldgen.duplicate_executions=" + m.duplicateWorldgenExecutions(),
                            "metric:worldgen.requests=" + m.duplicateWorldgenRequests()),
                    List.of("legitimate retry after failure", "reload/regeneration requested by the user"),
                    List.of("(dimension, chunk, epoch, stage, pipeline) identities of duplicates"),
                    "Compare duplicate identities; coalesced/cancelled requests must already be excluded from the input counts.");
        }
        return null;
    }

    /** WORLDGEN_INCOMPLETE: completed stages below expected, unless LOD approximation was declared. */
    public static Finding worldgenIncomplete(Metrics m) {
        if (m.expectedStages() == null || m.completedStages() == null) return null;
        if (Boolean.TRUE.equals(m.lodApproximationDeclared())) return null; // declared approximation is not an error
        if (m.completedStages() < m.expectedStages()) {
            return mk("WORLDGEN_INCOMPLETE", Severity.HIGH, Confidence.PROBABLE,
                    "Worldgen incomplete: " + m.completedStages() + "/" + m.expectedStages() + " stages completed",
                    "missing " + (m.expectedStages() - m.completedStages()) + " stage(s)",
                    List.of("metric:worldgen.stages_completed=" + m.completedStages(),
                            "metric:worldgen.stages_expected=" + m.expectedStages()),
                    List.of("stage skipped by an explicit, allowed fast path"),
                    List.of("which stages/features are missing per chunk", "baseline comparison under same seed/config"),
                    "Run the completeness verifier against the baseline pipeline with identical seed/config.");
        }
        return null;
    }

    /** ENTITY_HOT: one entity type holds >=30% of entity tick cost. */
    public static Finding entityHot(Metrics m) {
        if (m.entityCostMsByType() == null) return null;
        double total = m.entityCostMsByType().values().stream().mapToDouble(Double::doubleValue).sum();
        if (total <= 0) return null;
        for (Map.Entry<String, Double> e : m.entityCostMsByType().entrySet()) {
            if (e.getValue() / total >= 0.30) {
                return mk("ENTITY_HOT", Severity.MEDIUM, Confidence.PROBABLE,
                        "Entity type " + e.getKey() + " holds " + fmt(100 * e.getValue() / total) + "% of entity tick cost",
                        "cost=" + fmt(e.getValue()) + "ms of " + fmt(total) + "ms",
                        List.of("metric:entity.cost_ms[type=" + e.getKey() + "]=" + fmt(e.getValue())),
                        List.of("many cheap instances (aggregate, not per-instance cost)", "cost from another mod's hooks on the entity"),
                        List.of("per-instance cost vs instance count", "AI/pathfinding split"),
                        "Distinguish per-instance cost from aggregate cost before acting.");
            }
        }
        return null;
    }

    /** EVENT_HOT: one listener holds >=30% of event dispatch cost. */
    public static Finding eventHot(Metrics m) {
        if (m.eventListenerMsByListener() == null) return null;
        double total = m.eventListenerMsByListener().values().stream().mapToDouble(Double::doubleValue).sum();
        if (total <= 0) return null;
        for (Map.Entry<String, Double> e : m.eventListenerMsByListener().entrySet()) {
            if (e.getValue() / total >= 0.30) {
                return mk("EVENT_HOT", Severity.MEDIUM, Confidence.PROBABLE,
                        "Event listener " + e.getKey() + " holds " + fmt(100 * e.getValue() / total) + "% of dispatch cost",
                        "cost=" + fmt(e.getValue()) + "ms of " + fmt(total) + "ms",
                        List.of("metric:event.cost_ms[listener=" + e.getKey() + "]=" + fmt(e.getValue())),
                        List.of("listener doing necessary work for a frequent event", "event fired excessively by another mod"),
                        List.of("calls/s for the listener", "event type + firing source"),
                        "Check calls/s and whether the event itself is being fired excessively.");
            }
        }
        return null;
    }

    /** LOG_SPAM: one fingerprint exceeds 10 lines/s sustained in the window. */
    public static Finding logSpam(Metrics m) {
        if (m.logLinesByFingerprint() == null || m.logWindowSeconds() == null || m.logWindowSeconds() <= 0) return null;
        for (Map.Entry<String, Integer> e : m.logLinesByFingerprint().entrySet()) {
            double rate = (double) e.getValue() / m.logWindowSeconds();
            if (rate > 10) {
                return mk("LOG_SPAM", Severity.LOW, Confidence.PROBABLE,
                        "Log spam: fingerprint '" + e.getKey() + "' at " + fmt(rate) + " lines/s",
                        "lines=" + e.getValue() + " in " + m.logWindowSeconds() + "s",
                        List.of("metric:log.rate_per_s[fingerprint=" + e.getKey() + "]=" + fmt(rate)),
                        List.of("one-off burst during startup/error, not sustained spam"),
                        List.of("redacted log excerpt", "cost of logging (sync I/O?)"),
                        "Dedupe/rate-limit the logger; check whether the underlying error repeats.");
            }
        }
        return null;
    }

    /** OBSERVER_OVERHEAD: profiler's own overhead ratio exceeds 10% or drops are significant. */
    public static Finding observerOverhead(Metrics m) {
        boolean highOverhead = m.observerOverheadRatio() != null && m.observerOverheadRatio() > 0.10;
        boolean drops = m.droppedEvents() != null && m.totalEvents() != null && m.totalEvents() > 0
                && (double) m.droppedEvents() / m.totalEvents() > 0.01;
        if (highOverhead || drops) {
            return mk("OBSERVER_OVERHEAD", Severity.MEDIUM, Confidence.PROBABLE,
                    "Observer overhead: ratio=" + m.observerOverheadRatio() + ", dropped=" + m.droppedEvents() + "/" + m.totalEvents(),
                    "overheadRatio=" + m.observerOverheadRatio() + ", dropped=" + m.droppedEvents(),
                    List.of("metric:observer.overhead_ratio=" + m.observerOverheadRatio(),
                            "metric:observer.dropped_events=" + m.droppedEvents()),
                    List.of("overhead from a different profiler running concurrently"),
                    List.of("baseline (observatory Off) vs enabled comparison on identical workload"),
                    "Reduce collection (drop to Passive/Standard) and re-measure; do not trust findings from a saturated run.");
        }
        return null;
    }

    private static String fmt(double v) { return String.format("%.2f", v); }
}

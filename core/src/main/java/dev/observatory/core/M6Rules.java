package dev.observatory.core;

import java.util.ArrayList;
import java.util.List;

/**
 * M6 diagnostic rules (prompt §4.11) — the nine rules of the 26-rule
 * table that were not yet implemented anywhere:
 *
 * <ul>
 *   <li>Already covered elsewhere (NOT duplicated here): FRAME_SPIKE,
 *       CPU_HOT, POOL_SATURATION, ALLOCATION_CHURN, HEAP_RETENTION,
 *       DUPLICATE_WORLDGEN, WORLDGEN_INCOMPLETE, ENTITY_HOT, EVENT_HOT,
 *       LOG_SPAM, OBSERVER_OVERHEAD (DiagnosticRules); LOD_BACKLOG,
 *       REBUILD_STORM, CHUNK_TICKET_LEAK, WORLDGEN_HOT (WorldgenRules);
 *       NATIVE_GROWTH, GL_RESOURCE_LEAK, LEAK_SUSPECT_LIFECYCLE
 *       (MemoryRules).</li>
 *   <li>New here: CPU_BOTTLENECK, GPU_BOTTLENECK, LOCK_CONTENTION,
 *       DEADLOCK, OVERSUBSCRIPTION, IO_STALL, NETWORK_SPAM,
 *       MIXIN_OVERLAP, CRASH_CAUSE.</li>
 * </ul>
 *
 * Follows the {@link WorldgenRules} pattern: own Metrics record, own
 * evaluateAll, wired into {@link DiagnosticRules#evaluateAll} via an
 * overload (pass null M6 metrics to skip them). Each rule has a
 * positive AND a negative test in M6Tests. Thresholds are fixed and
 * documented on each rule (the prompt asks for configurable thresholds
 * in a future step; the values here are the documented defaults).
 */
public final class M6Rules {
    public static final String VERSION = "1.0.0";

    /** Input snapshot for M6 rules. Absent data is null — never converted to zero. */
    public record Metrics(
            // CPU bottleneck: render-thread CPU share, GPU utilisation (measured only), frame p99 vs budget
            Double renderThreadCpuPct, Double gpuUtilPct, Double frameP99Ms, Double frameBudgetMs,
            Boolean fpsCapOrVsync, Boolean warmup,
            // GPU bottleneck: timer-query GPU duration p95, query coverage, GPU utilisation
            Double gpuDurationP95Ms, Double gpuQueryCoverage, Double gpuBudgetMs,
            // lock contention: one waiter/owner pair
            String lockWaiterThread, String lockOwnerThread, Double lockWaitMs, Boolean lockOwnerStackPresent,
            String lockId,
            // deadlock: observed wait cycle (ordered thread names forming a cycle)
            List<String> deadlockCycle, Boolean deadlockCycleObserved,
            // oversubscription: pools, runnable workers, cores, scheduler latency
            Integer totalPools, Integer runnableWorkers, Integer cores,
            Double runnableRatio, Double schedulerLatencyP95Ms,
            // I/O stall: blocked thread + overlapping I/O
            Double blockedThreadMs, Double ioOverlapMs, Long ioBytes, Boolean ioEventPresent,
            // network spam: channel rate vs baseline
            String networkChannel, Double networkRatePerSec, Double networkBaselineRatePerSec,
            Boolean networkLoginPhase, Boolean networkPlayerIdle, Integer networkWindowSeconds,
            // mixin overlap: classification from MixinIndex
            MixinIndex.OverlapKind mixinOverlapKind, String mixinTarget, Integer mixinCount,
            // crash cause: what evidence exists
            Boolean crashOccurred, Boolean hasCrashReport, Boolean hasTimeline, Boolean hasCauseChain,
            Boolean gapAtCrashMoment, String crashType) {
        public static Builder builder() { return new Builder(); }

        public static final class Builder {
            private Double renderThreadCpuPct, gpuUtilPct, frameP99Ms, frameBudgetMs;
            private Boolean fpsCapOrVsync, warmup;
            private Double gpuDurationP95Ms, gpuQueryCoverage, gpuBudgetMs;
            private String lockWaiterThread, lockOwnerThread;
            private Double lockWaitMs;
            private Boolean lockOwnerStackPresent;
            private String lockId;
            private List<String> deadlockCycle;
            private Boolean deadlockCycleObserved;
            private Integer totalPools, runnableWorkers, cores;
            private Double runnableRatio, schedulerLatencyP95Ms;
            private Double blockedThreadMs, ioOverlapMs;
            private Long ioBytes;
            private Boolean ioEventPresent;
            private String networkChannel;
            private Double networkRatePerSec, networkBaselineRatePerSec;
            private Boolean networkLoginPhase, networkPlayerIdle;
            private Integer networkWindowSeconds;
            private MixinIndex.OverlapKind mixinOverlapKind;
            private String mixinTarget;
            private Integer mixinCount;
            private Boolean crashOccurred, hasCrashReport, hasTimeline, hasCauseChain, gapAtCrashMoment;
            private String crashType;

            public Builder renderThreadCpuPct(Double v) { renderThreadCpuPct = v; return this; }
            public Builder gpuUtilPct(Double v) { gpuUtilPct = v; return this; }
            public Builder frameP99Ms(Double v) { frameP99Ms = v; return this; }
            public Builder frameBudgetMs(Double v) { frameBudgetMs = v; return this; }
            public Builder fpsCapOrVsync(Boolean v) { fpsCapOrVsync = v; return this; }
            public Builder warmup(Boolean v) { warmup = v; return this; }
            public Builder gpuDurationP95Ms(Double v) { gpuDurationP95Ms = v; return this; }
            public Builder gpuQueryCoverage(Double v) { gpuQueryCoverage = v; return this; }
            public Builder gpuBudgetMs(Double v) { gpuBudgetMs = v; return this; }
            public Builder lockWaiterThread(String v) { lockWaiterThread = v; return this; }
            public Builder lockOwnerThread(String v) { lockOwnerThread = v; return this; }
            public Builder lockWaitMs(Double v) { lockWaitMs = v; return this; }
            public Builder lockOwnerStackPresent(Boolean v) { lockOwnerStackPresent = v; return this; }
            public Builder lockId(String v) { lockId = v; return this; }
            public Builder deadlockCycle(List<String> v) { deadlockCycle = v; return this; }
            public Builder deadlockCycleObserved(Boolean v) { deadlockCycleObserved = v; return this; }
            public Builder totalPools(Integer v) { totalPools = v; return this; }
            public Builder runnableWorkers(Integer v) { runnableWorkers = v; return this; }
            public Builder cores(Integer v) { cores = v; return this; }
            public Builder runnableRatio(Double v) { runnableRatio = v; return this; }
            public Builder schedulerLatencyP95Ms(Double v) { schedulerLatencyP95Ms = v; return this; }
            public Builder blockedThreadMs(Double v) { blockedThreadMs = v; return this; }
            public Builder ioOverlapMs(Double v) { ioOverlapMs = v; return this; }
            public Builder ioBytes(Long v) { ioBytes = v; return this; }
            public Builder ioEventPresent(Boolean v) { ioEventPresent = v; return this; }
            public Builder networkChannel(String v) { networkChannel = v; return this; }
            public Builder networkRatePerSec(Double v) { networkRatePerSec = v; return this; }
            public Builder networkBaselineRatePerSec(Double v) { networkBaselineRatePerSec = v; return this; }
            public Builder networkLoginPhase(Boolean v) { networkLoginPhase = v; return this; }
            public Builder networkPlayerIdle(Boolean v) { networkPlayerIdle = v; return this; }
            public Builder networkWindowSeconds(Integer v) { networkWindowSeconds = v; return this; }
            public Builder mixinOverlapKind(MixinIndex.OverlapKind v) { mixinOverlapKind = v; return this; }
            public Builder mixinTarget(String v) { mixinTarget = v; return this; }
            public Builder mixinCount(Integer v) { mixinCount = v; return this; }
            public Builder crashOccurred(Boolean v) { crashOccurred = v; return this; }
            public Builder hasCrashReport(Boolean v) { hasCrashReport = v; return this; }
            public Builder hasTimeline(Boolean v) { hasTimeline = v; return this; }
            public Builder hasCauseChain(Boolean v) { hasCauseChain = v; return this; }
            public Builder gapAtCrashMoment(Boolean v) { gapAtCrashMoment = v; return this; }
            public Builder crashType(String v) { crashType = v; return this; }

            public Metrics build() {
                return new Metrics(renderThreadCpuPct, gpuUtilPct, frameP99Ms, frameBudgetMs,
                        fpsCapOrVsync, warmup, gpuDurationP95Ms, gpuQueryCoverage, gpuBudgetMs,
                        lockWaiterThread, lockOwnerThread, lockWaitMs, lockOwnerStackPresent, lockId,
                        deadlockCycle, deadlockCycleObserved,
                        totalPools, runnableWorkers, cores, runnableRatio, schedulerLatencyP95Ms,
                        blockedThreadMs, ioOverlapMs, ioBytes, ioEventPresent,
                        networkChannel, networkRatePerSec, networkBaselineRatePerSec,
                        networkLoginPhase, networkPlayerIdle, networkWindowSeconds,
                        mixinOverlapKind, mixinTarget, mixinCount,
                        crashOccurred, hasCrashReport, hasTimeline, hasCauseChain, gapAtCrashMoment, crashType);
            }
        }
    }

    public static List<DiagnosticRules.Finding> evaluateAll(Metrics m) {
        List<DiagnosticRules.Finding> out = new ArrayList<>();
        add(out, cpuBottleneck(m));
        add(out, gpuBottleneck(m));
        add(out, lockContention(m));
        add(out, deadlock(m));
        add(out, oversubscription(m));
        add(out, ioStall(m));
        add(out, networkSpam(m));
        add(out, mixinOverlap(m));
        add(out, crashCause(m));
        return out;
    }

    private static void add(List<DiagnosticRules.Finding> out, DiagnosticRules.Finding f) { if (f != null) out.add(f); }

    private static DiagnosticRules.Finding mk(String rule, DiagnosticRules.Severity sev, DiagnosticRules.Confidence conf,
                                              String title, String detail, List<String> evidence,
                                              List<String> competing, List<String> missing, String suggestion) {
        return new DiagnosticRules.Finding("DIAG-M6-" + rule, rule, VERSION, sev, conf, title, detail,
                evidence, competing, missing, suggestion);
    }

    /**
     * CPU_BOTTLENECK: render thread CPU >= 80% AND frame p99 over budget
     * AND GPU utilisation measured low (< 40%). FPS cap / VSync excludes
     * it (the cap, not the CPU, limits frames); warmup excludes it;
     * unmeasured GPU utilisation means the rule cannot fire — a low GPU
     * reading must be measured, never assumed.
     */
    public static DiagnosticRules.Finding cpuBottleneck(Metrics m) {
        if (Boolean.TRUE.equals(m.fpsCapOrVsync())) return null;
        if (Boolean.TRUE.equals(m.warmup())) return null;
        if (m.renderThreadCpuPct() == null || m.frameP99Ms() == null || m.frameBudgetMs() == null) return null;
        if (m.gpuUtilPct() == null) return null; // GPU unmeasured: cannot distinguish CPU- from GPU-bound
        if (m.renderThreadCpuPct() >= 80 && m.gpuUtilPct() < 40 && m.frameP99Ms() > m.frameBudgetMs()) {
            return mk("CPU_BOTTLENECK", DiagnosticRules.Severity.HIGH, DiagnosticRules.Confidence.PROBABLE,
                    "CPU bottleneck: render thread at " + fmt(m.renderThreadCpuPct()) + "% CPU, GPU only "
                            + fmt(m.gpuUtilPct()) + "% utilised, p99 " + fmt(m.frameP99Ms()) + " ms over budget",
                    "renderCpuPct=" + fmt(m.renderThreadCpuPct()) + ", gpuUtilPct=" + fmt(m.gpuUtilPct())
                            + ", p99=" + fmt(m.frameP99Ms()) + "ms, budget=" + fmt(m.frameBudgetMs()) + "ms",
                    List.of("metric:cpu.render_thread_pct=" + fmt(m.renderThreadCpuPct()),
                            "metric:gpu.util_pct=" + fmt(m.gpuUtilPct()),
                            "metric:frame.p99_ms=" + fmt(m.frameP99Ms())),
                    List.of("a single hot mod on the render thread (see CPU_HOT — the bottleneck may be one method)",
                            "GC pauses on the render thread, not sustained CPU work"),
                    List.of("critical-path spans for the worst frames", "per-thread CPU time for render + workers"),
                    "Find the render-thread critical path; a GPU upgrade will not help a CPU bottleneck.");
        }
        return null;
    }

    /**
     * GPU_BOTTLENECK: timer-query GPU p95 >= 80% of the frame budget with
     * query coverage >= 0.5. GPU utilisation alone is insufficient
     * evidence (it fires nothing here without timer queries); low
     * coverage returns null rather than a guess.
     */
    public static DiagnosticRules.Finding gpuBottleneck(Metrics m) {
        if (m.gpuDurationP95Ms() == null || m.gpuBudgetMs() == null || m.gpuQueryCoverage() == null) return null;
        if (m.gpuQueryCoverage() < 0.5) return null; // utilisation alone is insufficient
        if (m.gpuDurationP95Ms() >= m.gpuBudgetMs() * 0.8) {
            return mk("GPU_BOTTLENECK", DiagnosticRules.Severity.HIGH, DiagnosticRules.Confidence.PROBABLE,
                    "GPU bottleneck: GPU p95 " + fmt(m.gpuDurationP95Ms()) + " ms vs budget " + fmt(m.gpuBudgetMs())
                            + " ms (timer-query coverage " + fmt(m.gpuQueryCoverage()) + ")",
                    "gpuP95=" + fmt(m.gpuDurationP95Ms()) + "ms, budget=" + fmt(m.gpuBudgetMs())
                            + "ms, coverage=" + fmt(m.gpuQueryCoverage()),
                    List.of("metric:gpu.duration_p95_ms=" + fmt(m.gpuDurationP95Ms()),
                            "metric:gpu.query_coverage=" + fmt(m.gpuQueryCoverage())),
                    List.of("a shader pass that is slow only in one scene (not a systemic bottleneck)",
                            "VRAM pressure causing stalls, not shader cost"),
                    List.of("per-pass GPU breakdown", "VRAM/pressure series for the same window"),
                    "Drill into the per-pass GPU breakdown; check shader on/off before changing settings.");
        }
        return null;
    }

    /**
     * LOCK_CONTENTION: a waiter blocked > 50 ms on a lock held by a named
     * owner, with the owner's stack present (the causal link). Short
     * waits, a missing owner stack, or a waiter==owner pair never fire.
     */
    public static DiagnosticRules.Finding lockContention(Metrics m) {
        if (m.lockWaiterThread() == null || m.lockOwnerThread() == null || m.lockWaitMs() == null) return null;
        if (m.lockWaiterThread().equals(m.lockOwnerThread())) return null;
        if (!Boolean.TRUE.equals(m.lockOwnerStackPresent())) return null; // no causal link without the owner stack
        if (m.lockWaitMs() > 50) {
            return mk("LOCK_CONTENTION", DiagnosticRules.Severity.MEDIUM, DiagnosticRules.Confidence.PROBABLE,
                    "Lock contention: " + m.lockWaiterThread() + " waited " + fmt(m.lockWaitMs())
                            + " ms on lock " + m.lockId() + " held by " + m.lockOwnerThread(),
                    "waitMs=" + fmt(m.lockWaitMs()) + ", lock=" + m.lockId(),
                    List.of("thread:" + m.lockWaiterThread(), "thread:" + m.lockOwnerThread(),
                            "metric:lock.wait_ms=" + fmt(m.lockWaitMs())),
                    List.of("a one-off long hold during startup/world load", "the waiter blocked on I/O, not the lock"),
                    List.of("owner stack at the time of the wait", "wait-for graph for the window"),
                    "Capture the owner's stack while it holds the lock; shorten the critical section or split the lock.");
        }
        return null;
    }

    /**
     * DEADLOCK: an observed wait cycle of 2+ threads. Idle workers are
     * never a deadlock: no observed cycle means no finding, however many
     * threads are waiting.
     */
    public static DiagnosticRules.Finding deadlock(Metrics m) {
        if (!Boolean.TRUE.equals(m.deadlockCycleObserved())) return null;
        if (m.deadlockCycle() == null || m.deadlockCycle().size() < 2) return null;
        return mk("DEADLOCK", DiagnosticRules.Severity.CRITICAL, DiagnosticRules.Confidence.CONFIRMED,
                "Deadlock: wait cycle " + String.join(" -> ", m.deadlockCycle()) + " -> " + m.deadlockCycle().get(0),
                "cycle=" + m.deadlockCycle(),
                m.deadlockCycle().stream().map(t -> "thread:" + t).toList(),
                List.of("a cycle that resolved itself before the dump (stale observation)"),
                List.of("thread dump at the moment of the cycle", "lock owners for each edge"),
                "Confirmed by the observed cycle: capture a thread dump immediately and break the cycle at its weakest edge.");
    }

    /**
     * OVERSUBSCRIPTION: runnable workers exceed 2x the cores AND
     * scheduler latency p95 is high (> 10 ms). Many threads that are
     * mostly idle (low runnable ratio) never fire — thread count alone
     * is not oversubscription.
     */
    public static DiagnosticRules.Finding oversubscription(Metrics m) {
        if (m.runnableWorkers() == null || m.cores() == null || m.cores() <= 0) return null;
        if (m.runnableRatio() != null && m.runnableRatio() < 0.5) return null; // mostly idle threads
        if (m.schedulerLatencyP95Ms() == null || m.schedulerLatencyP95Ms() <= 10) return null;
        if (m.runnableWorkers() > 2 * m.cores()) {
            return mk("OVERSUBSCRIPTION", DiagnosticRules.Severity.MEDIUM, DiagnosticRules.Confidence.PROBABLE,
                    "Oversubscription: " + m.runnableWorkers() + " runnable workers on " + m.cores()
                            + " cores across " + m.totalPools() + " pools, scheduler p95 "
                            + fmt(m.schedulerLatencyP95Ms()) + " ms",
                    "runnable=" + m.runnableWorkers() + ", cores=" + m.cores()
                            + ", schedulerP95Ms=" + fmt(m.schedulerLatencyP95Ms()),
                    List.of("metric:threads.runnable=" + m.runnableWorkers(),
                            "metric:cpu.cores=" + m.cores(),
                            "metric:scheduler.latency_p95_ms=" + fmt(m.schedulerLatencyP95Ms())),
                    List.of("a short burst of runnable work that drains quickly",
                            "one pool dominating; the others are fine"),
                    List.of("per-pool runnable workers and queue depth", "context-switch counts if the OS exposes them"),
                    "Consolidate pools or cap workers per pool; measure scheduler latency before and after.");
        }
        return null;
    }

    /**
     * IO_STALL: a thread blocked >= 50 ms with an overlapping I/O event
     * (>= 10 ms overlap, bytes recorded). No overlapping I/O event means
     * no finding — async/unrelated I/O is never blamed.
     */
    public static DiagnosticRules.Finding ioStall(Metrics m) {
        if (!Boolean.TRUE.equals(m.ioEventPresent())) return null;
        if (m.blockedThreadMs() == null || m.ioOverlapMs() == null) return null;
        if (m.blockedThreadMs() >= 50 && m.ioOverlapMs() >= 10) {
            return mk("IO_STALL", DiagnosticRules.Severity.MEDIUM, DiagnosticRules.Confidence.PROBABLE,
                    "I/O stall: thread blocked " + fmt(m.blockedThreadMs()) + " ms with "
                            + fmt(m.ioOverlapMs()) + " ms of overlapping I/O (" + m.ioBytes() + " bytes)",
                    "blockedMs=" + fmt(m.blockedThreadMs()) + ", overlapMs=" + fmt(m.ioOverlapMs())
                            + ", bytes=" + m.ioBytes(),
                    List.of("metric:io.stall_blocked_ms=" + fmt(m.blockedThreadMs()),
                            "metric:io.stall_overlap_ms=" + fmt(m.ioOverlapMs())),
                    List.of("the thread blocked on a lock/GC while I/O happened to run nearby",
                            "I/O on a different thread that shares only the wall clock"),
                    List.of("blocked thread's stack showing the I/O call", "I/O subsystem + operation for the overlap"),
                    "Confirm the blocked stack shows the I/O call; move the I/O off the critical thread if so.");
        }
        return null;
    }

    /**
     * NETWORK_SPAM: one channel above 100 packets/s sustained AND above
     * 3x its baseline rate. The login phase is excluded (bursts are
     * expected there); a rate at/below baseline never fires.
     */
    public static DiagnosticRules.Finding networkSpam(Metrics m) {
        if (Boolean.TRUE.equals(m.networkLoginPhase())) return null;
        if (m.networkChannel() == null || m.networkRatePerSec() == null
                || m.networkBaselineRatePerSec() == null || m.networkWindowSeconds() == null) return null;
        if (m.networkWindowSeconds() <= 0) return null;
        double baseline = m.networkBaselineRatePerSec();
        if (m.networkRatePerSec() > 100 && baseline > 0 && m.networkRatePerSec() > 3 * baseline) {
            return mk("NETWORK_SPAM", DiagnosticRules.Severity.MEDIUM, DiagnosticRules.Confidence.PROBABLE,
                    "Network spam: channel '" + m.networkChannel() + "' at " + fmt(m.networkRatePerSec())
                            + " packets/s vs baseline " + fmt(baseline) + "/s"
                            + (Boolean.TRUE.equals(m.networkPlayerIdle()) ? " while the player is idle" : ""),
                    "rate=" + fmt(m.networkRatePerSec()) + "/s, baseline=" + fmt(baseline)
                            + "/s, window=" + m.networkWindowSeconds() + "s",
                    List.of("metric:network.rate_per_s[channel=" + m.networkChannel() + "]=" + fmt(m.networkRatePerSec()),
                            "metric:network.baseline_rate_per_s=" + fmt(baseline)),
                    List.of("a legitimate burst (chunk sync after teleport) that settles",
                            "another mod's packets misattributed to this channel"),
                    List.of("packet size distribution for the channel", "who sends on this channel (sender mod)"),
                    "Find the sender; payload content is never logged — rate + size distribution are the evidence.");
        }
        return null;
    }

    /**
     * MIXIN_OVERLAP: a classified overlap from {@link MixinIndex}.
     * REDIRECT competition and OVERWRITE are investigation findings
     * (probable, never "confirmed conflict"); APPLY_FAILURE is a real
     * failure (high, probable); SIGNATURE_CHANGE is a version-compat
     * investigation; COMPATIBLE injections never fire.
     */
    public static DiagnosticRules.Finding mixinOverlap(Metrics m) {
        if (m.mixinOverlapKind() == null) return null;
        return switch (m.mixinOverlapKind()) {
            case COMPATIBLE_INJECTIONS -> null;
            case APPLY_FAILURE -> mk("MIXIN_OVERLAP", DiagnosticRules.Severity.HIGH, DiagnosticRules.Confidence.PROBABLE,
                    "Mixin apply failure at " + m.mixinTarget() + " (" + m.mixinCount() + " mixins)",
                    "target=" + m.mixinTarget(),
                    List.of("method:" + m.mixinTarget()),
                    List.of("a mixin that fails only on one loader/version combination"),
                    List.of("apply log for the failing mixin", "refmap status for the config"),
                    "A failed apply is a real error: read the apply log and check the mixin config/refmap.");
            case SIGNATURE_CHANGE -> mk("MIXIN_OVERLAP", DiagnosticRules.Severity.MEDIUM, DiagnosticRules.Confidence.PROBABLE,
                    "Mixin target signature changed at " + m.mixinTarget() + " (" + m.mixinCount() + " mixins)",
                    "target=" + m.mixinTarget(),
                    List.of("method:" + m.mixinTarget()),
                    List.of("a mixin written for a different game version"),
                    List.of("target method descriptor in the installed version", "mixin version compatibility"),
                    "Compare the target descriptor against the installed version; update or drop the mixin.");
            case OVERWRITE_CONFLICT, REDIRECT_COMPETITION -> mk("MIXIN_OVERLAP", DiagnosticRules.Severity.MEDIUM,
                    DiagnosticRules.Confidence.PROBABLE,
                    "Mixin overlap at " + m.mixinTarget() + " (" + m.mixinCount() + " mixins, "
                            + m.mixinOverlapKind() + ") — investigate, not a confirmed conflict",
                    "target=" + m.mixinTarget() + ", kind=" + m.mixinOverlapKind(),
                    List.of("method:" + m.mixinTarget()),
                    List.of("overlapping injections that are in fact compatible at runtime",
                            "the overlap being inert because one mixin never runs"),
                    List.of("reproduction test (remove/patch one mixin on a copy)",
                            "observed injection order at runtime"),
                    "Confirm only with a reproduction test on a copy — overlap alone never proves a conflict.");
        };
    }

    /**
     * CRASH_CAUSE: confirmed ONLY with a sufficient direct chain —
     * crash report + last timeline + cause chain, and no data gap at
     * the crash moment. Fewer pieces downgrade the confidence
     * (probable with 2, suspected with 1, inconclusive with none);
     * a gap at the crash moment caps confidence at probable even with
     * all three pieces. No crash means no finding.
     */
    public static DiagnosticRules.Finding crashCause(Metrics m) {
        if (!Boolean.TRUE.equals(m.crashOccurred())) return null;
        int pieces = 0;
        if (Boolean.TRUE.equals(m.hasCrashReport())) pieces++;
        if (Boolean.TRUE.equals(m.hasTimeline())) pieces++;
        if (Boolean.TRUE.equals(m.hasCauseChain())) pieces++;
        boolean gap = Boolean.TRUE.equals(m.gapAtCrashMoment());
        DiagnosticRules.Confidence conf;
        DiagnosticRules.Severity sev;
        String title;
        if (pieces == 3 && !gap) {
            conf = DiagnosticRules.Confidence.CONFIRMED;
            sev = DiagnosticRules.Severity.CRITICAL;
            title = "Crash cause confirmed: " + m.crashType() + " (report + timeline + cause chain agree)";
        } else if (pieces >= 2) {
            conf = DiagnosticRules.Confidence.PROBABLE;
            sev = DiagnosticRules.Severity.HIGH;
            title = "Crash cause probable: " + m.crashType() + " (" + pieces + "/3 evidence pieces"
                    + (gap ? "; data gap at the crash moment" : "") + ")";
        } else if (pieces == 1) {
            conf = DiagnosticRules.Confidence.SUSPECTED;
            sev = DiagnosticRules.Severity.MEDIUM;
            title = "Crash cause suspected: " + m.crashType() + " (only 1/3 evidence pieces)";
        } else {
            conf = DiagnosticRules.Confidence.INCONCLUSIVE;
            sev = DiagnosticRules.Severity.MEDIUM;
            title = "Crash cause inconclusive: " + m.crashType() + " (no direct evidence preserved)";
        }
        return mk("CRASH_CAUSE", sev, conf, title,
                "crashType=" + m.crashType() + ", pieces=" + pieces + "/3, gap=" + gap,
                List.of("metric:crash.evidence_pieces=" + pieces),
                List.of("a different root cause with the same visible symptom",
                        "an external kill (OOM killer / driver reset) without OS evidence"),
                List.of("crash report", "T-minus timeline", "cause chain with nested causes",
                        "OS evidence if an external kill is suspected"),
                "Collect the missing pieces before naming a cause; never claim an OOM killer/driver reset without OS evidence.");
    }

    private static String fmt(double v) { return String.format("%.2f", v); }
}

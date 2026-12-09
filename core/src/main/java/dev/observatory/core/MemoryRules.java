package dev.observatory.core;

import java.util.ArrayList;
import java.util.List;

/**
 * M5 diagnostic rules (prompt §4.11), extending {@link DiagnosticRules}.
 * Follows the {@link WorldgenRules} pattern: own Metrics record, own
 * evaluateAll, wired into {@link DiagnosticRules#evaluateAll} via an
 * overload (pass null memory metrics to skip them).
 *
 * <ul>
 *   <li>NATIVE_GROWTH: RSS grows while heap stays flat across &gt;= 3
 *       comparable samples — suspected only, and the finding never names
 *       an owner (native growth without a heap/dominator link has no
 *       proven owner).</li>
 *   <li>GL_RESOURCE_LEAK: GL orphans past the reload grace period —
 *       suspected only; resources recreated after a reload are the
 *       negative control (they are not orphans).</li>
 *   <li>LEAK_SUSPECT_LIFECYCLE: a {@link LifecycleTracker} suspect
 *       corroborated by rising post-GC live set — probable when both
 *       agree, suspected when only the weak-ref probe fires. Warmup
 *       growth (warmup flag) never fires any of these rules.</li>
 * </ul>
 *
 * HEAP_RETENTION and ALLOCATION_CHURN stay in {@link DiagnosticRules};
 * they are not duplicated here. Their inputs (post-GC series, alloc
 * rate) are reused by LEAK_SUSPECT_LIFECYCLE for corroboration only.
 */
public final class MemoryRules {
    public static final String VERSION = "1.0.0";

    /** Input snapshot for M5 rules. Absent data is null — never converted to zero. */
    public record Metrics(
            // native growth: comparable samples, same window
            List<Long> rssBytes, List<Long> heapCommittedBytes, Long rssGrowthBytes, Boolean warmup,
            // GL ledger
            Integer glOrphans, Long glOrphanEstimatedBytes, Integer glLiveCount,
            // lifecycle probe
            Integer lifecycleSuspects, List<String> lifecycleSuspectIds,
            // corroboration: post-GC live set rising?
            Boolean postGcRising, Double postGcSlopeMBPerMin,
            // direct buffers
            Long directLiveBytes, Long directPeakBytes) {
        public static Builder builder() { return new Builder(); }

        public static final class Builder {
            private List<Long> rssBytes, heapCommittedBytes;
            private Long rssGrowthBytes; private Boolean warmup;
            private Integer glOrphans; private Long glOrphanEstimatedBytes; private Integer glLiveCount;
            private Integer lifecycleSuspects; private List<String> lifecycleSuspectIds;
            private Boolean postGcRising; private Double postGcSlopeMBPerMin;
            private Long directLiveBytes, directPeakBytes;

            public Builder rssBytes(List<Long> v) { rssBytes = v; return this; }
            public Builder heapCommittedBytes(List<Long> v) { heapCommittedBytes = v; return this; }
            public Builder rssGrowthBytes(Long v) { rssGrowthBytes = v; return this; }
            public Builder warmup(Boolean v) { warmup = v; return this; }
            public Builder glOrphans(Integer v) { glOrphans = v; return this; }
            public Builder glOrphanEstimatedBytes(Long v) { glOrphanEstimatedBytes = v; return this; }
            public Builder glLiveCount(Integer v) { glLiveCount = v; return this; }
            public Builder lifecycleSuspects(Integer v) { lifecycleSuspects = v; return this; }
            public Builder lifecycleSuspectIds(List<String> v) { lifecycleSuspectIds = v; return this; }
            public Builder postGcRising(Boolean v) { postGcRising = v; return this; }
            public Builder postGcSlopeMBPerMin(Double v) { postGcSlopeMBPerMin = v; return this; }
            public Builder directLiveBytes(Long v) { directLiveBytes = v; return this; }
            public Builder directPeakBytes(Long v) { directPeakBytes = v; return this; }
            public Metrics build() {
                return new Metrics(rssBytes, heapCommittedBytes, rssGrowthBytes, warmup,
                        glOrphans, glOrphanEstimatedBytes, glLiveCount,
                        lifecycleSuspects, lifecycleSuspectIds, postGcRising, postGcSlopeMBPerMin,
                        directLiveBytes, directPeakBytes);
            }
        }
    }

    public static List<DiagnosticRules.Finding> evaluateAll(Metrics m) {
        List<DiagnosticRules.Finding> out = new ArrayList<>();
        add(out, nativeGrowth(m));
        add(out, glResourceLeak(m));
        add(out, leakSuspectLifecycle(m));
        return out;
    }

    private static void add(List<DiagnosticRules.Finding> out, DiagnosticRules.Finding f) { if (f != null) out.add(f); }

    private static DiagnosticRules.Finding mk(String rule, DiagnosticRules.Severity sev, DiagnosticRules.Confidence conf,
                                              String title, String detail, List<String> evidence,
                                              List<String> competing, List<String> missing, String suggestion) {
        return new DiagnosticRules.Finding("DIAG-MEM-" + rule, rule, VERSION, sev, conf, title, detail,
                evidence, competing, missing, suggestion);
    }

    /** NATIVE_GROWTH: RSS up >100 MB while heap committed is flat (<25% of the RSS growth). Warmup never fires. */
    public static DiagnosticRules.Finding nativeGrowth(Metrics m) {
        if (Boolean.TRUE.equals(m.warmup())) return null; // warmup growth is not a leak
        if (m.rssBytes() == null || m.rssBytes().size() < 3) return null;
        if (m.rssGrowthBytes() == null || m.rssGrowthBytes() <= 100L * 1024L * 1024L) return null;
        Long heapGrowth = null;
        if (m.heapCommittedBytes() != null && m.heapCommittedBytes().size() >= 2) {
            heapGrowth = m.heapCommittedBytes().get(m.heapCommittedBytes().size() - 1)
                    - m.heapCommittedBytes().get(0);
        }
        if (heapGrowth == null) return null; // cannot separate heap from native: inconclusive, not a finding
        if (heapGrowth > m.rssGrowthBytes() / 4) return null; // heap explains the growth
        return mk("NATIVE_GROWTH", DiagnosticRules.Severity.HIGH, DiagnosticRules.Confidence.SUSPECTED,
                "Native memory grew " + fmtMb(m.rssGrowthBytes()) + " MB while heap stayed flat",
                "rssGrowthBytes=" + m.rssGrowthBytes() + ", heapGrowthBytes=" + heapGrowth,
                List.of("metric:process.rss_growth_bytes=" + m.rssGrowthBytes(),
                        "metric:heap.committed_growth_bytes=" + heapGrowth),
                List.of("legitimate native allocation (shader compile, native libs, mmap)",
                        "RSS growth from page cache / file mappings, not process memory"),
                List.of("NMT summary (VM.native_memory)", "direct buffer ledger by owner",
                        "which native library / subsystem grew"),
                "Suspected only, owner unknown: capture NMT + direct-buffer ledger before blaming any mod.");
    }

    /** GL_RESOURCE_LEAK: orphans past reload grace (>= 5 orphans or >= 64 MiB estimated). Reload-recreated resources are not orphans. */
    public static DiagnosticRules.Finding glResourceLeak(Metrics m) {
        if (m.glOrphans() == null || m.glOrphans() <= 0) return null;
        long orphanBytes = m.glOrphanEstimatedBytes() == null ? 0 : m.glOrphanEstimatedBytes();
        if (m.glOrphans() < 5 && orphanBytes < 64L * 1024L * 1024L) return null;
        return mk("GL_RESOURCE_LEAK", DiagnosticRules.Severity.MEDIUM, DiagnosticRules.Confidence.SUSPECTED,
                "GL resource leak suspected: " + m.glOrphans() + " orphaned resource(s), ~"
                        + fmtMb(orphanBytes) + " MB estimated",
                "orphans=" + m.glOrphans() + ", orphanEstimatedBytes=" + orphanBytes
                        + ", liveCount=" + m.glLiveCount(),
                List.of("metric:gl.orphans=" + m.glOrphans(),
                        "metric:gl.orphan_estimated_bytes=" + orphanBytes),
                List.of("resources held by a legitimately long-lived context (menu, paused game)",
                        "driver-level caching that reuses the handles later"),
                List.of("orphan ids/types/owners from the GL ledger", "reload-cycle control test",
                        "RenderDoc/Nsight capture for the same window"),
                "Suspected only: confirm with a reload cycle — orphans must persist after a reload to count.");
    }

    /**
     * LEAK_SUSPECT_LIFECYCLE: weak-ref probe suspects corroborated by a
     * rising post-GC live set. Probable when both agree; suspected when
     * only the probe fires. Warmup never fires.
     */
    public static DiagnosticRules.Finding leakSuspectLifecycle(Metrics m) {
        if (Boolean.TRUE.equals(m.warmup())) return null;
        if (m.lifecycleSuspects() == null || m.lifecycleSuspects() <= 0) return null;
        boolean corroborated = Boolean.TRUE.equals(m.postGcRising());
        DiagnosticRules.Confidence conf = corroborated
                ? DiagnosticRules.Confidence.PROBABLE : DiagnosticRules.Confidence.SUSPECTED;
        return mk("LEAK_SUSPECT_LIFECYCLE", DiagnosticRules.Severity.MEDIUM, conf,
                "Lifecycle leak suspected: " + m.lifecycleSuspects() + " object(s) still reachable after their lifecycle event"
                        + (corroborated ? " (corroborated by rising post-GC live set)" : ""),
                "suspects=" + (m.lifecycleSuspectIds() == null ? List.of() : m.lifecycleSuspectIds())
                        + ", postGcSlopeMBPerMin=" + m.postGcSlopeMBPerMin(),
                List.of("metric:lifecycle.suspects=" + m.lifecycleSuspects()),
                List.of("objects legitimately kept alive by a cache with a longer grace period",
                        "a single GC cycle not yet run since the event (min-GC rule already applied)"),
                List.of("heap histogram diff for the suspect classes",
                        "retained-size import (MAT/Jifa) with paths to GC roots",
                        "repeat enter/exit cycle and re-check"),
                "Confirm with a heap diff + unload/reload cycle; a live weak reference alone is never confirmation.");
    }

    private static String fmtMb(long bytes) {
        return String.format("%.2f", bytes / (1024.0 * 1024.0));
    }
}

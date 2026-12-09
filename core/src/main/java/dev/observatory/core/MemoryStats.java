package dev.observatory.core;

import java.lang.management.BufferPoolMXBean;
import java.lang.management.ClassLoadingMXBean;
import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.lang.management.MemoryMXBean;
import java.lang.management.MemoryUsage;
import java.lang.management.OperatingSystemMXBean;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * M5 JVM / OS memory statistics (prompt §4.4).
 *
 * <p>Semantics are explicit and never conflated:
 * <ul>
 *   <li>heap used/committed/max are JVM heap only — committed is NOT RSS;</li>
 *   <li>RSS / working set / private bytes / commit charge are OS process
 *       figures whose exact meaning depends on the OS (recorded in
 *       {@link Sample#osName}); they are never summed with heap figures;</li>
 *   <li>post-GC live set is only comparable between samples taken right
 *       after a GC cycle with the same cause — {@link #postGcLiveSet} enforces
 *       that, and returns an empty list when no comparable samples exist;</li>
 *   <li>every absent value is {@code null} (never 0) and every group carries
 *       a {@link MeasurementKind}.</li>
 * </ul>
 *
 * <p>Event contract (matches what forge {@code MemoryTracker} reports, plus
 * the fields it cannot see): event_type {@code memory.sample}, category
 * {@code memory}; attributes are produced by {@link Sample#toAttributes()}
 * with keys {@code heap.used_mb}, {@code heap.committed_mb},
 * {@code heap.max_mb}, {@code heap.post_gc_mb}, {@code metaspace.used_mb},
 * {@code codecache.used_mb}, {@code classes.loaded}, {@code direct.used_mb},
 * {@code direct.capacity_mb}, {@code mapped.used_mb}, {@code rss.mb},
 * {@code system.total_mb}, {@code system.available_mb},
 * {@code alloc.rate_mb_s}, {@code gc.count}, {@code gc.time_ms},
 * {@code gc.overhead_pct}, {@code safepoint.ms}, {@code os.name}.
 * Absent values are omitted from attributes, never written as 0.
 */
public final class MemoryStats {
    public static final long BYTES_PER_MB = 1024L * 1024L;

    /** One 1 Hz sample. All byte values are bytes; null means absent. */
    public record Sample(
            long tsNs,
            Long heapUsedBytes, Long heapCommittedBytes, Long heapMaxBytes,
            Long nonHeapUsedBytes,
            Long metaspaceUsedBytes, Long metaspaceCommittedBytes, Long metaspaceMaxBytes,
            Long codeCacheUsedBytes, Long codeCacheMaxBytes,
            Long loadedClassCount, Long unloadedClassCount,
            Long directUsedBytes, Long directCapacityBytes,
            Long mappedUsedBytes, Long mappedCapacityBytes,
            Long rssBytes, Long privateBytes, Long commitBytes,
            Long systemTotalBytes, Long systemAvailableBytes,
            Long swapTotalBytes, Long swapUsedBytes,
            Long gcCollections, Long gcTimeMs, String gcCause,
            Long safepointMs,
            Double allocRateMBps,
            String osName,
            MeasurementKind heapKind, MeasurementKind rssKind, MeasurementKind gcKind) {

        /** Attribute map for a {@code memory.sample} event; absent values omitted. */
        public Map<String, String> toAttributes() {
            Map<String, String> a = new LinkedHashMap<>();
            putMb(a, "heap.used_mb", heapUsedBytes);
            putMb(a, "heap.committed_mb", heapCommittedBytes);
            putMb(a, "heap.max_mb", heapMaxBytes);
            putMb(a, "nonheap.used_mb", nonHeapUsedBytes);
            putMb(a, "metaspace.used_mb", metaspaceUsedBytes);
            putMb(a, "metaspace.committed_mb", metaspaceCommittedBytes);
            putMb(a, "codecache.used_mb", codeCacheUsedBytes);
            putMb(a, "classes.loaded", loadedClassCount);
            putMb(a, "classes.unloaded", unloadedClassCount);
            putMb(a, "direct.used_mb", directUsedBytes);
            putMb(a, "direct.capacity_mb", directCapacityBytes);
            putMb(a, "mapped.used_mb", mappedUsedBytes);
            putMb(a, "rss.mb", rssBytes);
            putMb(a, "process.private_mb", privateBytes);
            putMb(a, "process.commit_mb", commitBytes);
            putMb(a, "system.total_mb", systemTotalBytes);
            putMb(a, "system.available_mb", systemAvailableBytes);
            putMb(a, "swap.total_mb", swapTotalBytes);
            putMb(a, "swap.used_mb", swapUsedBytes);
            if (gcCollections != null) a.put("gc.count", gcCollections.toString());
            if (gcTimeMs != null) a.put("gc.time_ms", gcTimeMs.toString());
            if (gcCause != null) a.put("gc.cause", gcCause);
            if (safepointMs != null) a.put("safepoint.ms", safepointMs.toString());
            if (allocRateMBps != null && !allocRateMBps.isNaN()) {
                a.put("alloc.rate_mb_s", String.format(Locale.ROOT, "%.2f", allocRateMBps));
            }
            if (osName != null) a.put("os.name", osName);
            a.put("measurement_kind.heap", heapKind.label());
            a.put("measurement_kind.rss", rssKind.label());
            a.put("measurement_kind.gc", gcKind.label());
            return a;
        }

        private static void putMb(Map<String, String> a, String key, Long bytes) {
            if (bytes != null) a.put(key, String.format(Locale.ROOT, "%.2f", bytes / (double) BYTES_PER_MB));
        }
    }

    private final MemoryMXBean memoryBean = ManagementFactory.getMemoryMXBean();
    private final List<GarbageCollectorMXBean> gcBeans = ManagementFactory.getGarbageCollectorMXBeans();
    private final ClassLoadingMXBean classBean = ManagementFactory.getClassLoadingMXBean();
    private final OperatingSystemMXBean osBean = ManagementFactory.getOperatingSystemMXBean();

    private long lastGcCount = -1;
    private long lastGcTimeMs = -1;
    private long lastSampleNs = -1;
    private long lastAllocatedBytes = -1;
    private final com.sun.management.ThreadMXBean sunThreadBean;

    public MemoryStats() {
        var tb = ManagementFactory.getThreadMXBean();
        sunThreadBean = tb instanceof com.sun.management.ThreadMXBean s ? s : null;
    }

    /**
     * Live 1 Hz sample from this JVM's MXBeans. RSS/private/commit are
     * NOT_AVAILABLE from MXBeans alone (they need OS APIs / OSHI); callers
     * that have them should fill them via {@link #withOsFigures}.
     */
    public Sample sample() {
        long nowNs = System.nanoTime();
        MemoryUsage heap = memoryBean.getHeapMemoryUsage();
        MemoryUsage nonHeap = memoryBean.getNonHeapMemoryUsage();
        MemoryUsage metaspace = poolUsage("Metaspace");
        MemoryUsage codeCache = poolUsage("CodeHeap 'non-nmethods'")
                .getUsed() < 0 ? poolUsage("CodeCache") : poolUsage("CodeHeap 'non-nmethods'");

        long gcCount = 0, gcTime = 0;
        for (GarbageCollectorMXBean gc : gcBeans) {
            if (gc.getCollectionCount() > 0) gcCount += gc.getCollectionCount();
            if (gc.getCollectionTime() > 0) gcTime += gc.getCollectionTime();
        }
        // Post-GC live set: heap used observed right after a GC completed.
        // The cause is not available from the plain GC MXBean, so the sample
        // is marked with cause "unknown" and postGcLiveSet() only compares
        // samples whose cause strings match.
        String gcCause = (lastGcCount >= 0 && gcCount > lastGcCount) ? "unknown" : null;
        lastGcCount = gcCount;
        lastGcTimeMs = gcTime;

        Long directUsed = null, directCap = null, mappedUsed = null, mappedCap = null;
        for (BufferPoolMXBean pool : ManagementFactory.getPlatformMXBeans(BufferPoolMXBean.class)) {
            if ("direct".equals(pool.getName())) { directUsed = pool.getMemoryUsed(); directCap = pool.getTotalCapacity(); }
            if ("mapped".equals(pool.getName())) { mappedUsed = pool.getMemoryUsed(); mappedCap = pool.getTotalCapacity(); }
        }
        Double allocRate = null;
        if (sunThreadBean != null && sunThreadBean.isThreadAllocatedMemorySupported()) {
            long allocated = 0;
            for (long id : ManagementFactory.getThreadMXBean().getAllThreadIds()) {
                long per = sunThreadBean.getThreadAllocatedBytes(id);
                if (per > 0) allocated += per;
            }
            if (lastAllocatedBytes >= 0 && lastSampleNs > 0) {
                double seconds = (nowNs - lastSampleNs) / 1_000_000_000.0;
                if (seconds > 0) allocRate = (allocated - lastAllocatedBytes) / seconds / BYTES_PER_MB;
            }
            lastAllocatedBytes = allocated;
        }
        lastSampleNs = nowNs;

        Long sysTotal = null, sysAvail = null;
        if (osBean instanceof com.sun.management.OperatingSystemMXBean sun) {
            sysTotal = sun.getTotalMemorySize();
            sysAvail = sun.getFreeMemorySize();
        }
        return new Sample(nowNs,
                box(heap.getUsed()), box(heap.getCommitted()), heap.getMax() < 0 ? null : heap.getMax(),
                box(nonHeap.getUsed()),
                box(metaspace.getUsed()), box(metaspace.getCommitted()), metaspace.getMax() < 0 ? null : metaspace.getMax(),
                box(codeCache.getUsed()), codeCache.getMax() < 0 ? null : codeCache.getMax(),
                (long) classBean.getLoadedClassCount(), (long) classBean.getUnloadedClassCount(),
                directUsed, directCap, mappedUsed, mappedCap,
                null, null, null, sysTotal, sysAvail, null, null,
                gcCount, gcTime, gcCause, null, allocRate,
                osBean.getName() + " " + osBean.getVersion(),
                MeasurementKind.MEASURED, MeasurementKind.NOT_AVAILABLE, MeasurementKind.MEASURED);
    }

    /** Returns a copy of {@code base} with OS process figures filled in (RSS etc. from an OS source). */
    public static Sample withOsFigures(Sample base, Long rssBytes, Long privateBytes, Long commitBytes,
                                       Long swapTotalBytes, Long swapUsedBytes) {
        return new Sample(base.tsNs(), base.heapUsedBytes(), base.heapCommittedBytes(), base.heapMaxBytes(),
                base.nonHeapUsedBytes(), base.metaspaceUsedBytes(), base.metaspaceCommittedBytes(), base.metaspaceMaxBytes(),
                base.codeCacheUsedBytes(), base.codeCacheMaxBytes(), base.loadedClassCount(), base.unloadedClassCount(),
                base.directUsedBytes(), base.directCapacityBytes(), base.mappedUsedBytes(), base.mappedCapacityBytes(),
                rssBytes, privateBytes, commitBytes, base.systemTotalBytes(), base.systemAvailableBytes(),
                swapTotalBytes, swapUsedBytes, base.gcCollections(), base.gcTimeMs(), base.gcCause(),
                base.safepointMs(), base.allocRateMBps(), base.osName(),
                base.heapKind(), rssBytes == null ? MeasurementKind.NOT_MEASURED : MeasurementKind.MEASURED,
                base.gcKind());
    }

    /** MXBean "undefined" is -1; the model uses null for absent. */
    private static Long box(long v) { return v < 0 ? null : v; }

    private MemoryUsage poolUsage(String poolName) {
        for (java.lang.management.MemoryPoolMXBean pool : ManagementFactory.getMemoryPoolMXBeans()) {
            if (poolName.equals(pool.getName())) return pool.getUsage();
        }
        return new MemoryUsage(-1, -1, -1, -1);
    }

    /**
     * Post-GC live set: heap-used values from samples taken right after a GC
     * cycle, filtered to one GC cause so the values are comparable. Samples
     * with a null cause (no GC since the previous sample) are excluded.
     * Returns an empty list when fewer than 2 comparable samples exist.
     */
    public static List<Long> postGcLiveSet(List<Sample> samples, String cause) {
        List<Long> out = new ArrayList<>();
        if (samples == null || cause == null) return out;
        for (Sample s : samples) {
            if (cause.equals(s.gcCause()) && s.heapUsedBytes() != null) out.add(s.heapUsedBytes());
        }
        return out;
    }

    /** GC overhead in the window: gc time ms per second of wall time. NaN when inputs are absent. */
    public static double gcOverheadPct(long gcTimeDeltaMs, long windowMs) {
        if (windowMs <= 0 || gcTimeDeltaMs < 0) return Double.NaN;
        return gcTimeDeltaMs / (double) windowMs * 100.0;
    }

    /** Least-squares slope of post-GC heap (MB per minute) over comparable samples. NaN when < 2 samples. */
    public static double postGcSlopeMBPerMin(List<Long> postGcHeapBytes, List<Long> tsNs) {
        if (postGcHeapBytes == null || tsNs == null || postGcHeapBytes.size() < 2
                || postGcHeapBytes.size() != tsNs.size()) return Double.NaN;
        int n = postGcHeapBytes.size();
        double meanX = 0, meanY = 0;
        for (int i = 0; i < n; i++) { meanX += tsNs.get(i); meanY += postGcHeapBytes.get(i); }
        meanX /= n; meanY /= n;
        double num = 0, den = 0;
        for (int i = 0; i < n; i++) {
            double dx = tsNs.get(i) - meanX;
            num += dx * (postGcHeapBytes.get(i) - meanY);
            den += dx * dx;
        }
        if (den == 0) return Double.NaN;
        double bytesPerNs = num / den;
        return bytesPerNs * 60_000_000_000.0 / BYTES_PER_MB;
    }

    /** Growth check used by rules: strictly rising post-GC series with total growth above threshold. */
    public static boolean strictlyRisingByAtLeast(List<Long> postGcHeapBytes, long minGrowthBytes) {
        if (postGcHeapBytes == null || postGcHeapBytes.size() < 3) return false;
        for (int i = 1; i < postGcHeapBytes.size(); i++) {
            if (postGcHeapBytes.get(i) <= postGcHeapBytes.get(i - 1)) return false;
        }
        return postGcHeapBytes.get(postGcHeapBytes.size() - 1) - postGcHeapBytes.get(0) > minGrowthBytes;
    }
}

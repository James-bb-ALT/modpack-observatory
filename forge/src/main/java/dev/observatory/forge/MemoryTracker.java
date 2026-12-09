package dev.observatory.forge;

import java.io.IOException;
import java.lang.management.BufferPoolMXBean;
import java.lang.management.ClassLoadingMXBean;
import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.lang.management.MemoryMXBean;
import java.lang.management.MemoryPoolMXBean;
import java.lang.management.MemoryUsage;
import java.lang.management.ThreadMXBean;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import javax.management.Notification;
import javax.management.NotificationEmitter;
import javax.management.NotificationListener;
import javax.management.openmbean.CompositeData;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * JVM memory, GC and allocation sampling (1 Hz, called from a tick hook).
 *
 * <p>Server-safe, stdlib only. Semantics are kept explicit, per §4.4 of the
 * prompt and {@code core/MemoryStats}: heap committed is NOT RSS, and heap
 * used is NOT retained size. Live-set-after-GC is reported as the heap-used
 * value observed right after a GC cycle, which is the only comparable "live
 * set" this sampler can claim without a heap dump. Retained size /
 * dominator analysis is out of scope for this module (MAT/Jifa import is a
 * later milestone).
 *
 * <p>M5 additions (prompt §4.4):
 * <ul>
 *   <li>Metaspace / code-cache (summed {@code CodeHeap} pools) / class
 *       loading counts, direct + <b>mapped</b> buffer pools.</li>
 *   <li>GC <b>causes</b> via {@code GarbageCollectionNotificationInfo}
 *       (registered as a JMX notification listener on each GC bean; a
 *       cause is only ever reported when the JVM actually emitted one —
 *       otherwise the last cause is {@code "unknown"} and per-cause counts
 *       stay empty, never zero-filled).</li>
 *   <li>GC overhead % in the sampling window and the last GC duration.</li>
 *   <li>RSS: read from {@code /proc/self/status} ({@code VmRSS}) on Linux
 *       only — there is no RSS in the JDK MXBeans
 *       ({@code getCommittedVirtualMemorySize} is committed <i>virtual</i>
 *       memory, not RSS, and is deliberately NOT reported as RSS). On
 *       non-Linux the value is {@code not available}, never 0. System
 *       total/free come from the OS MXBean when available.</li>
 *   <li>Native Memory Tracking status ({@code off} unless the JVM was
 *       started with {@code -XX:NativeMemoryTracking=...}); NMT totals are
 *       NOT read here — that needs the startup flag and a dedicated reader
 *       (see {@link #capabilityGap()}).</li>
 * </ul>
 *
 * <p>Allocation rate is measured with {@code com.sun.management.ThreadMXBean}
 * allocated-bytes deltas when available; when the platform bean is absent
 * the field is reported as {@code not available}, never as zero.
 *
 * <p>What this class does NOT do (capability gaps, see {@link #capabilityGap()}):
 * heap histogram by class (needs a heap walk / {@code jcmd
 * GC.class_histogram}), retained size / dominator tree / paths to GC roots
 * (needs MAT/Jifa on a heap dump), safepoint time (needs JFR or
 * {@code -Xlog:safepoint}; no JDK MXBean exposes it), per-thread RSS.
 * No heap walk, no forced GC, ever.
 */
public final class MemoryTracker {
    private static final Logger LOGGER = LogManager.getLogger();
    private static final long BYTES_PER_MB = 1024L * 1024L;

    private final MemoryMXBean memoryBean = ManagementFactory.getMemoryMXBean();
    private final List<GarbageCollectorMXBean> gcBeans = ManagementFactory.getGarbageCollectorMXBeans();
    private final ThreadMXBean threadBean = ManagementFactory.getThreadMXBean();
    private final ClassLoadingMXBean classBean = ManagementFactory.getClassLoadingMXBean();

    private final com.sun.management.ThreadMXBean sunThreadBean =
            threadBean instanceof com.sun.management.ThreadMXBean sun ? sun : null;
    private final com.sun.management.OperatingSystemMXBean sunOsBean =
            ManagementFactory.getOperatingSystemMXBean()
                    instanceof com.sun.management.OperatingSystemMXBean sun ? sun : null;

    private long lastGcCount = -1;
    private long lastGcTimeMs = -1;
    private long lastAllocatedBytes = -1;
    private long lastSampleNs = -1;
    private long lastSampleGcTimeMs = -1;

    private long heapUsedAfterGcBytes = -1;
    private double allocationRateMBps = Double.NaN;
    private double gcOverheadPct = Double.NaN;

    // GC-cause accounting, fed asynchronously by the JMX notification listener.
    private final Map<String, Long> gcCauseCounts = new LinkedHashMap<>();
    private volatile String lastGcCause = null;
    private volatile long lastGcDurationMs = -1;
    private volatile long gcEventsSinceSample = 0;

    private final String nmtStatus;

    public MemoryTracker() {
        this.nmtStatus = readNmtStatus();
        registerGcCauseListener();
    }

    /** Capability gaps of this sampler, for README / capability events. */
    public static String capabilityGap() {
        return "heap histogram by class: no hook (use jcmd GC.class_histogram / MAT import); "
                + "retained size / dominator tree / paths to GC roots: needs MAT/Jifa on a heap dump; "
                + "safepoint time: no JDK MXBean exposes it (needs JFR or -Xlog:safepoint); "
                + "RSS: Linux /proc only, not measured on other OS; "
                + "NMT totals: need -XX:NativeMemoryTracking at JVM startup (currently off unless the launcher sets it)";
    }

    private static String readNmtStatus() {
        try {
            com.sun.management.HotSpotDiagnosticMXBean hs =
                    ManagementFactory.getPlatformMXBean(com.sun.management.HotSpotDiagnosticMXBean.class);
            if (hs == null) {
                return "unavailable";
            }
            return hs.getVMOption("NativeMemoryTracking").getValue();
        } catch (RuntimeException | LinkageError e) {
            LOGGER.debug("[observatory] Could not read NativeMemoryTracking option", e);
            return "unavailable";
        }
    }

    private void registerGcCauseListener() {
        for (GarbageCollectorMXBean bean : gcBeans) {
            if (!(bean instanceof NotificationEmitter emitter)) {
                continue;
            }
            try {
                emitter.addNotificationListener(new GcCauseListener(), null, null);
            } catch (RuntimeException e) {
                LOGGER.debug("[observatory] Could not attach GC notification listener to {}", bean.getName(), e);
            }
        }
    }

    private final class GcCauseListener implements NotificationListener {
        @Override
        public void handleNotification(Notification notification, Object handback) {
            try {
                if (!"com.sun.management.gc.notification".equals(notification.getType())) {
                    return;
                }
                com.sun.management.GarbageCollectionNotificationInfo info =
                        com.sun.management.GarbageCollectionNotificationInfo.from(
                                (CompositeData) notification.getUserData());
                if (info == null) {
                    return;
                }
                String cause = info.getGcCause();
                if (cause == null || cause.isBlank()) {
                    cause = "unknown";
                }
                synchronized (MemoryTracker.this) {
                    gcCauseCounts.merge(cause, 1L, Long::sum);
                    lastGcCause = cause;
                    lastGcDurationMs = info.getGcInfo().getDuration();
                    gcEventsSinceSample++;
                }
            } catch (RuntimeException e) {
                LOGGER.debug("[observatory] GC notification handling failed", e);
            }
        }
    }

    /**
     * Sample once. Call at ~1 Hz (the caller throttles to every 20 ticks).
     * Cheap: a handful of MXBean reads + one small /proc read on Linux, no
     * heap walk, no forced GC.
     */
    public synchronized void sample() {
        long nowNs = System.nanoTime();
        long gcCount = 0;
        long gcTimeMs = 0;
        for (GarbageCollectorMXBean gc : gcBeans) {
            long c = gc.getCollectionCount();
            long t = gc.getCollectionTime();
            if (c > 0) {
                gcCount += c;
            }
            if (t > 0) {
                gcTimeMs += t;
            }
        }
        if (lastGcCount >= 0 && gcCount > lastGcCount) {
            // A GC cycle completed since the last sample: heap used now is
            // the closest thing to a comparable post-GC live set.
            heapUsedAfterGcBytes = memoryBean.getHeapMemoryUsage().getUsed();
        }
        if (lastSampleGcTimeMs >= 0 && lastSampleNs > 0) {
            double windowMs = (nowNs - lastSampleNs) / 1_000_000.0;
            if (windowMs > 0) {
                gcOverheadPct = (gcTimeMs - lastSampleGcTimeMs) / windowMs * 100.0;
            }
        }
        lastGcCount = gcCount;
        lastGcTimeMs = gcTimeMs;
        lastSampleGcTimeMs = gcTimeMs;

        if (sunThreadBean != null && sunThreadBean.isThreadAllocatedMemorySupported()) {
            long allocated = 0;
            for (long id : threadBean.getAllThreadIds()) {
                long perThread = sunThreadBean.getThreadAllocatedBytes(id);
                if (perThread > 0) {
                    allocated += perThread;
                }
            }
            if (lastAllocatedBytes >= 0 && lastSampleNs > 0) {
                double seconds = (nowNs - lastSampleNs) / 1_000_000_000.0;
                if (seconds > 0) {
                    allocationRateMBps = (allocated - lastAllocatedBytes) / seconds / BYTES_PER_MB;
                }
            }
            lastAllocatedBytes = allocated;
        }
        lastSampleNs = nowNs;
    }

    /** GC events observed since the last snapshot; resets the counter. */
    public synchronized long drainGcEventsSinceSample() {
        long n = gcEventsSinceSample;
        gcEventsSinceSample = 0;
        return n;
    }

    public synchronized Snapshot snapshot() {
        MemoryUsage heap = memoryBean.getHeapMemoryUsage();
        MemoryUsage nonHeap = memoryBean.getNonHeapMemoryUsage();
        MemoryUsage metaspace = poolUsage("Metaspace");
        double codeCacheUsedMB = 0;
        boolean codeCacheSeen = false;
        for (MemoryPoolMXBean pool : ManagementFactory.getMemoryPoolMXBeans()) {
            if (pool.getName() != null && pool.getName().startsWith("CodeHeap")) {
                long used = pool.getUsage().getUsed();
                if (used >= 0) {
                    codeCacheUsedMB += used / (double) BYTES_PER_MB;
                    codeCacheSeen = true;
                }
            }
        }
        long directUsed = -1;
        long directCapacity = -1;
        long mappedUsed = -1;
        long mappedCapacity = -1;
        for (BufferPoolMXBean pool : ManagementFactory.getPlatformMXBeans(BufferPoolMXBean.class)) {
            if ("direct".equals(pool.getName())) {
                directUsed = pool.getMemoryUsed();
                directCapacity = pool.getTotalCapacity();
            } else if ("mapped".equals(pool.getName())) {
                mappedUsed = pool.getMemoryUsed();
                mappedCapacity = pool.getTotalCapacity();
            }
        }
        List<GcInfo> gc = new ArrayList<>();
        for (GarbageCollectorMXBean bean : gcBeans) {
            gc.add(new GcInfo(bean.getName(), bean.getCollectionCount(), bean.getCollectionTime()));
        }
        List<GcCauseInfo> causes = new ArrayList<>();
        for (Map.Entry<String, Long> e : gcCauseCounts.entrySet()) {
            causes.add(new GcCauseInfo(e.getKey(), e.getValue()));
        }
        return new Snapshot(
                heap.getUsed() / (double) BYTES_PER_MB,
                heap.getCommitted() / (double) BYTES_PER_MB,
                heap.getMax() / (double) BYTES_PER_MB,
                nonHeap.getUsed() / (double) BYTES_PER_MB,
                heapUsedAfterGcBytes < 0 ? Double.NaN : heapUsedAfterGcBytes / (double) BYTES_PER_MB,
                directUsed < 0 ? Double.NaN : directUsed / (double) BYTES_PER_MB,
                directCapacity < 0 ? Double.NaN : directCapacity / (double) BYTES_PER_MB,
                allocationRateMBps,
                lastGcCount,
                lastGcTimeMs,
                gc,
                metaspace.getUsed() < 0 ? Double.NaN : metaspace.getUsed() / (double) BYTES_PER_MB,
                metaspace.getCommitted() < 0 ? Double.NaN : metaspace.getCommitted() / (double) BYTES_PER_MB,
                codeCacheSeen ? codeCacheUsedMB : Double.NaN,
                classBean.getLoadedClassCount(),
                classBean.getUnloadedClassCount(),
                mappedUsed < 0 ? Double.NaN : mappedUsed / (double) BYTES_PER_MB,
                mappedCapacity < 0 ? Double.NaN : mappedCapacity / (double) BYTES_PER_MB,
                readRssMB(),
                sunOsBean == null ? Double.NaN : sunOsBean.getTotalMemorySize() / (double) BYTES_PER_MB,
                sunOsBean == null ? Double.NaN : sunOsBean.getFreeMemorySize() / (double) BYTES_PER_MB,
                nmtStatus,
                gcOverheadPct,
                lastGcCause,
                lastGcDurationMs,
                causes);
    }

    private MemoryUsage poolUsage(String poolName) {
        for (MemoryPoolMXBean pool : ManagementFactory.getMemoryPoolMXBeans()) {
            if (poolName.equals(pool.getName())) {
                return pool.getUsage();
            }
        }
        return new MemoryUsage(-1, -1, -1, -1);
    }

    /**
     * RSS (resident set size) in MiB, Linux only, from {@code /proc/self/status}
     * {@code VmRSS}. NaN when unavailable (non-Linux, unreadable file).
     * This is the process RSS — never summed with heap figures.
     */
    static double readRssMB() {
        try {
            for (String line : Files.readAllLines(Path.of("/proc/self/status"))) {
                if (line.startsWith("VmRSS:")) {
                    String[] parts = line.trim().split("\\s+");
                    if (parts.length >= 2) {
                        return Long.parseLong(parts[1]) / 1024.0; // kB -> MiB
                    }
                }
            }
        } catch (IOException | RuntimeException e) {
            // Not Linux, or /proc unreadable: not measured.
            LOGGER.trace("[observatory] VmRSS unavailable", e);
        }
        return Double.NaN;
    }

    /** Immutable 1 Hz view of JVM memory/GC state. Units are MiB unless noted. */
    public record Snapshot(
            double heapUsedMB,
            double heapCommittedMB,
            double heapMaxMB,
            double nonHeapUsedMB,
            double heapUsedAfterGcMB,
            double directUsedMB,
            double directCapacityMB,
            double allocationRateMBps,
            long gcCollections,
            long gcTimeMs,
            List<GcInfo> gcCollectors,
            // M5 additions (NaN / -1 / empty = not measured, never zero-filled).
            double metaspaceUsedMB,
            double metaspaceCommittedMB,
            double codeCacheUsedMB,
            long loadedClassCount,
            long unloadedClassCount,
            double mappedUsedMB,
            double mappedCapacityMB,
            double rssMB,
            double systemTotalMB,
            double systemFreeMB,
            String nmtStatus,
            double gcOverheadPct,
            String lastGcCause,
            long lastGcDurationMs,
            List<GcCauseInfo> gcCauses) {
    }

    public record GcInfo(String name, long collections, long timeMs) {
    }

    /** One GC cause as actually reported by the JVM (never invented). */
    public record GcCauseInfo(String cause, long collections) {
    }
}

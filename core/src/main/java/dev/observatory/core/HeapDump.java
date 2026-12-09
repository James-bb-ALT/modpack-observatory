package dev.observatory.core;

import com.sun.management.HotSpotDiagnosticMXBean;
import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.nio.file.FileStore;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;

/**
 * M5 heap-dump guard (prompt §4.4): preflight + manifest + explicit opt-in.
 *
 * <p>A heap dump is never triggered automatically: it pauses the JVM, can
 * take minutes, and writes a file as large as the heap. This class only
 * authorises a dump when ALL of the following hold:
 * <ul>
 *   <li>explicit opt-in ({@code optIn == true}) — a dump request without
 *       opt-in is rejected, never queued;</li>
 *   <li>the target directory exists and is writable;</li>
 *   <li>usable disk space is at least 2x the estimated dump size
 *       (safety factor: a dump can exceed the live heap);</li>
 *   <li>the cooldown since the last dump in this session has elapsed
 *       (default 10 minutes);</li>
 *   <li>the session quota has not been reached (default 3 dumps,
 *       4 GiB total).</li>
 * </ul>
 *
 * <p>The manifest records the request and carries the warning that raw
 * heap dumps are NOT reliably anonymisable (they can contain chat, names,
 * session data, world content) — dumps must never be uploaded or shared
 * without review. Importing/analysing an existing {@code .hprof} is out
 * of scope for core; see {@link RetainedAnalysis} for the MAT/Jifa
 * report import that consumes such an analysis.
 */
public final class HeapDump {
    public static final long DEFAULT_COOLDOWN_MS = 10 * 60 * 1000L;
    public static final int DEFAULT_MAX_DUMPS = 3;
    public static final long DEFAULT_MAX_TOTAL_BYTES = 4L * 1024L * 1024L * 1024L;
    public static final int DISK_SAFETY_FACTOR = 2;

    public static final String ANONYMISATION_WARNING =
            "Raw heap dumps are NOT reliably anonymisable: they may contain chat, player names, "
                    + "session data and world content. Never upload or share a dump without review.";

    public record Manifest(Path path, long estimatedBytes, Instant requestedAt,
                           boolean optIn, String warning, String requestedBy) {}

    public record Preflight(boolean allowed, String reason, Manifest manifest) {}

    private long lastDumpAtMs = -1;
    private int dumpsTaken = 0;
    private long totalDumpBytes = 0;
    private final long cooldownMs;
    private final int maxDumps;
    private final long maxTotalBytes;

    public HeapDump(long cooldownMs, int maxDumps, long maxTotalBytes) {
        if (cooldownMs < 0 || maxDumps < 0 || maxTotalBytes < 0) {
            throw new IllegalArgumentException("cooldown/quota values must be >= 0");
        }
        this.cooldownMs = cooldownMs;
        this.maxDumps = maxDumps;
        this.maxTotalBytes = maxTotalBytes;
    }

    public HeapDump() { this(DEFAULT_COOLDOWN_MS, DEFAULT_MAX_DUMPS, DEFAULT_MAX_TOTAL_BYTES); }

    public int dumpsTaken() { return dumpsTaken; }
    public long totalDumpBytes() { return totalDumpBytes; }

    /** Preflight only — never takes a dump. */
    public Preflight request(Path directory, String fileName, long estimatedBytes,
                             boolean optIn, String requestedBy) {
        Instant now = Instant.now();
        if (!optIn) {
            return new Preflight(false, "heap dump requires explicit opt-in", null);
        }
        if (directory == null || fileName == null || fileName.isBlank()) {
            return new Preflight(false, "target directory/file name required", null);
        }
        if (estimatedBytes <= 0) {
            return new Preflight(false, "estimated dump size must be > 0", null);
        }
        if (!Files.isDirectory(directory) || !Files.isWritable(directory)) {
            return new Preflight(false, "target directory does not exist or is not writable: " + directory, null);
        }
        try {
            FileStore store = Files.getFileStore(directory);
            long usable = store.getUsableSpace();
            if (usable < estimatedBytes * DISK_SAFETY_FACTOR) {
                return new Preflight(false, "insufficient disk space: usable=" + usable
                        + " bytes, need >= " + (estimatedBytes * DISK_SAFETY_FACTOR) + " bytes", null);
            }
        } catch (IOException e) {
            return new Preflight(false, "cannot check disk space: " + e.getMessage(), null);
        }
        long nowMs = System.currentTimeMillis();
        if (lastDumpAtMs >= 0 && nowMs - lastDumpAtMs < cooldownMs) {
            return new Preflight(false, "cooldown active: last dump "
                    + (nowMs - lastDumpAtMs) + " ms ago, cooldown is " + cooldownMs + " ms", null);
        }
        if (dumpsTaken >= maxDumps) {
            return new Preflight(false, "dump quota reached: " + dumpsTaken + "/" + maxDumps + " dumps", null);
        }
        if (totalDumpBytes + estimatedBytes > maxTotalBytes) {
            return new Preflight(false, "dump byte quota would be exceeded", null);
        }
        Manifest manifest = new Manifest(directory.resolve(fileName), estimatedBytes, now,
                true, ANONYMISATION_WARNING, requestedBy);
        return new Preflight(true, "ok", manifest);
    }

    /**
     * Perform a dump for an approved manifest. The dump itself pauses the
     * JVM (HotSpotDiagnosticMXBean, live objects only). Callers must have
     * run {@link #request} first and must warn the user about the pause.
     * The returned path is the file written; quota counters update only on
     * success.
     */
    public Path perform(Manifest manifest) throws IOException {
        if (manifest == null || !manifest.optIn()) {
            throw new IllegalStateException("heap dump requires an approved opt-in manifest");
        }
        HotSpotDiagnosticMXBean bean = ManagementFactory.getPlatformMXBean(HotSpotDiagnosticMXBean.class);
        bean.dumpHeap(manifest.path().toString(), true);
        long size = Files.size(manifest.path());
        lastDumpAtMs = System.currentTimeMillis();
        dumpsTaken++;
        totalDumpBytes += size;
        return manifest.path();
    }

    /** Test hook: pretend a dump happened at {@code atMs} (drives cooldown tests without writing a dump). */
    void recordDumpForTest(long atMs, long bytes) {
        lastDumpAtMs = atMs;
        dumpsTaken++;
        totalDumpBytes += bytes;
    }
}

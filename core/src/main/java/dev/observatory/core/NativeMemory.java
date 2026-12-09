package dev.observatory.core;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * M5 JVM native memory (prompt §4.4): NMT summary parsing + direct/native
 * buffer ledger + RSS reconciliation.
 *
 * <p>Native memory is the hardest memory to attribute: NMT categories
 * (Java Heap, Class, Thread, Code, GC, ...) are JVM-internal, and RSS
 * includes memory the JVM does not track at all (native libs, drivers,
 * mmap). {@link Reconciliation} therefore always shows the unaccounted
 * remainder explicitly and NEVER attributes it to a mod without evidence.
 */
public final class NativeMemory {

    /** One NMT category line: reserved/committed bytes (null when absent). */
    public record NmtCategory(String name, Long reservedBytes, Long committedBytes) {}

    public record NmtSummary(Long totalReservedBytes, Long totalCommittedBytes,
                             List<NmtCategory> categories, long malformedLines) {
        public Long committedFor(String name) {
            for (NmtCategory c : categories) if (c.name().equals(name)) return c.committedBytes();
            return null;
        }
    }

    /**
     * Parse {@code jcmd <pid> VM.native_memory summary} output. Real format:
     * <pre>
     * Native Memory Tracking:
     *
     * Total: reserved=123456789, committed=98765432
     * -                 Java Heap (reserved=83886080, committed=67108864)
     * -                     Class (reserved=12345678, committed=11234567)
     * -                    Thread (reserved=1234567, committed=123456)
     * -                      Code (reserved=12345678, committed=1234567)
     * ...
     * </pre>
     * Lines that do not match are counted in {@code malformedLines} and
     * skipped. Requires {@code -XX:NativeMemoryTracking=summary} at JVM
     * start; without it jcmd prints an error line, which parses to an
     * empty summary with malformed lines — callers must treat that as
     * NOT_AVAILABLE, not as zero native memory.
     */
    public static NmtSummary parseNmtSummary(String text) {
        if (text == null) throw new IllegalArgumentException("text must not be null");
        Long totalReserved = null, totalCommitted = null;
        List<NmtCategory> cats = new ArrayList<>();
        long malformed = 0;
        for (String raw : text.split("\n")) {
            String line = raw.trim();
            if (line.isEmpty() || line.startsWith("Native Memory Tracking")) continue;
            if (line.startsWith("Total:")) {
                long[] rc = parseReservedCommitted(line.substring("Total:".length()));
                if (rc == null) { malformed++; continue; }
                totalReserved = rc[0]; totalCommitted = rc[1];
                continue;
            }
            if (line.startsWith("-")) {
                // "-  Java Heap (reserved=..., committed=...)"
                int open = line.indexOf('(');
                int close = line.lastIndexOf(')');
                if (open < 0 || close <= open) { malformed++; continue; }
                String name = line.substring(1, open).trim();
                long[] rc = parseReservedCommitted(line.substring(open + 1, close));
                if (rc == null || name.isEmpty()) { malformed++; continue; }
                cats.add(new NmtCategory(name, rc[0], rc[1]));
                continue;
            }
            malformed++;
        }
        return new NmtSummary(totalReserved, totalCommitted, cats, malformed);
    }

    private static long[] parseReservedCommitted(String s) {
        // "reserved=123, committed=456" (values may carry K/M/G suffixes in some JDKs)
        Long reserved = null, committed = null;
        for (String part : s.split(",")) {
            String[] kv = part.trim().split("=", 2);
            if (kv.length != 2) return null;
            long v = parseSuffixed(kv[1].trim());
            if (v < 0) return null;
            if ("reserved".equals(kv[0].trim())) reserved = v;
            else if ("committed".equals(kv[0].trim())) committed = v;
            else return null;
        }
        if (reserved == null || committed == null) return null;
        return new long[]{reserved, committed};
    }

    private static long parseSuffixed(String s) {
        if (s.isEmpty()) return -1;
        long mult = 1;
        char last = s.charAt(s.length() - 1);
        String num = s;
        if (last == 'K' || last == 'k') { mult = 1024L; num = s.substring(0, s.length() - 1); }
        else if (last == 'M' || last == 'm') { mult = 1024L * 1024L; num = s.substring(0, s.length() - 1); }
        else if (last == 'G' || last == 'g') { mult = 1024L * 1024L * 1024L; num = s.substring(0, s.length() - 1); }
        try {
            return Long.parseLong(num) * mult;
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    // ---- direct / native buffer ledger ----

    public record BufferAllocation(String id, String ownerMod, long bytes, int stackHash,
                                   long allocatedNs, boolean released) {}

    public static final class DirectBufferLedger {
        private final Map<String, BufferAllocation> live = new LinkedHashMap<>();
        private final Map<Integer, Long> bytesByStackHash = new LinkedHashMap<>();
        private static final int MAX_STACK_HASHES = 512;
        private long liveBytes = 0;
        private long peakLiveBytes = 0;
        private long totalAllocatedBytes = 0;
        private long totalReleasedBytes = 0;
        private long overflowStacks = 0;

        /** Record an allocation. Stack is stored as a hash only, never the full trace (bounded). */
        public synchronized void allocate(String id, String ownerMod, long bytes, String stackTrace) {
            if (id == null || id.isBlank()) throw new IllegalArgumentException("id required");
            if (bytes < 0) throw new IllegalArgumentException("bytes must be >= 0");
            int hash = stackTrace == null ? 0 : stackTrace.hashCode();
            live.put(id, new BufferAllocation(id, ownerMod, bytes, hash, System.nanoTime(), false));
            liveBytes += bytes;
            peakLiveBytes = Math.max(peakLiveBytes, liveBytes);
            totalAllocatedBytes += bytes;
            if (bytesByStackHash.size() < MAX_STACK_HASHES || bytesByStackHash.containsKey(hash)) {
                bytesByStackHash.merge(hash, bytes, Long::sum);
            } else {
                overflowStacks++;
            }
        }

        /** Record a release; unknown ids are ignored (defensive: double-free is a bug elsewhere, not here). */
        public synchronized boolean release(String id) {
            BufferAllocation a = live.remove(id);
            if (a == null) return false;
            liveBytes -= a.bytes();
            totalReleasedBytes += a.bytes();
            bytesByStackHash.computeIfPresent(a.stackHash(), (k, v) -> v - a.bytes() <= 0 ? null : v - a.bytes());
            return true;
        }

        public synchronized long liveBytes() { return liveBytes; }
        public synchronized long peakLiveBytes() { return peakLiveBytes; }
        public synchronized long totalAllocatedBytes() { return totalAllocatedBytes; }
        public synchronized long totalReleasedBytes() { return totalReleasedBytes; }
        public synchronized int liveCount() { return live.size(); }
        public synchronized long overflowStacks() { return overflowStacks; }

        /** Live allocations for one owner (bounded by live count; callers paginate). */
        public synchronized List<BufferAllocation> liveForOwner(String ownerMod) {
            List<BufferAllocation> out = new ArrayList<>();
            for (BufferAllocation a : live.values()) if (ownerMod.equals(a.ownerMod())) out.add(a);
            return out;
        }

        /** Top stack hashes by live bytes (at most n). */
        public synchronized List<Map.Entry<Integer, Long>> topStacks(int n) {
            List<Map.Entry<Integer, Long>> list = new ArrayList<>(bytesByStackHash.entrySet());
            list.sort((a, b) -> Long.compare(b.getValue(), a.getValue()));
            return list.subList(0, Math.min(n, list.size()));
        }
    }

    // ---- RSS reconciliation ----

    /** RSS vs heap vs native reconciliation. The remainder is unaccounted — never attributed. */
    public record Reconciliation(Long rssBytes, Long heapCommittedBytes, Long nonHeapCommittedBytes,
                                 Long nmtCommittedBytes, Long accountedBytes, Long unaccountedBytes,
                                 String warning) {}

    public static Reconciliation reconcile(Long rssBytes, Long heapCommittedBytes,
                                           Long nonHeapCommittedBytes, Long nmtCommittedBytes) {
        if (rssBytes == null) {
            return new Reconciliation(null, heapCommittedBytes, nonHeapCommittedBytes, nmtCommittedBytes,
                    null, null, "RSS not measured: reconciliation impossible, remainder unknown");
        }
        // NMT committed already includes heap + non-heap; prefer it when present, else sum the parts.
        Long accounted = nmtCommittedBytes != null ? nmtCommittedBytes
                : (heapCommittedBytes != null && nonHeapCommittedBytes != null
                        ? heapCommittedBytes + nonHeapCommittedBytes : null);
        if (accounted == null) {
            return new Reconciliation(rssBytes, heapCommittedBytes, nonHeapCommittedBytes, nmtCommittedBytes,
                    null, null, "no committed figure available: remainder unknown");
        }
        long remainder = rssBytes - accounted;
        String warning = null;
        if (remainder < 0) warning = "RSS smaller than accounted committed memory: figures come from different times or definitions; do not trust the remainder";
        else if (rssBytes > 0 && remainder > rssBytes / 2) warning = "more than half of RSS is unaccounted (native libs, drivers, mmap, untracked allocations); owner unknown";
        return new Reconciliation(rssBytes, heapCommittedBytes, nonHeapCommittedBytes, nmtCommittedBytes,
                accounted, remainder, warning);
    }
}

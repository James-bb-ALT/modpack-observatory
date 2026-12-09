package dev.observatory.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Network / I/O / storage metrics (prompt §4.7). Payload-free by
 * construction: {@link #recordPacket} takes only metadata (type,
 * direction, channel/namespace, sizes, timings) — there is no parameter
 * that can carry raw payload, chat, credentials, addresses or private
 * content, so none can ever be stored. Size samples are bounded (first
 * 4096 kept; further samples counted, not stored).
 *
 * Latency: {@code observedLatencyMs} is the latency observed on the
 * wire/handler path as measured by the collector; it is never labelled
 * RTT, and handler delay is never interpreted as RTT (they are separate
 * fields). Integrated-server traffic is tagged {@link EndpointKind#INTEGRATED}
 * and kept separate from {@link EndpointKind#REMOTE}.
 */
public final class NetworkIo {
    /** Stateful collector: one instance per session/process. */
    public NetworkIo() {}

    public enum Direction { CLIENTBOUND, SERVERBOUND }
    public enum EndpointKind { INTEGRATED, REMOTE }

    /** Packet identity: type + direction + payload namespace (channel). No payload. */
    public record PacketKey(String type, Direction direction, String channel) {
        public PacketKey {
            if (type == null || type.isBlank()) throw new IllegalArgumentException("packet type required");
            if (direction == null) throw new IllegalArgumentException("direction required");
            if (channel == null || channel.isBlank()) throw new IllegalArgumentException("channel required");
        }
    }

    /** Per-key aggregate. Size distribution from bounded samples; counts/bytes are exact. */
    public static final class PacketStats {
        private static final int MAX_SIZE_SAMPLES = 4096;
        private final PacketKey key;
        private long count;
        private long bytes;
        private long errors;
        private long handlerMainThreadNs;
        private long encodeNs;
        private long decodeNs;
        private final List<Integer> sizeSamples = new ArrayList<>();
        private long droppedSizeSamples;
        private final List<Double> latencySamples = new ArrayList<>();
        private long queueDepthMax;

        public PacketStats(PacketKey key) { this.key = key; }

        public PacketKey key() { return key; }
        public long count() { return count; }
        public long bytes() { return bytes; }
        public long errors() { return errors; }
        public long droppedSizeSamples() { return droppedSizeSamples; }

        public double ratePerSec(double windowSeconds) {
            return windowSeconds > 0 ? count / windowSeconds : -1;
        }

        public double bytesPerSec(double windowSeconds) {
            return windowSeconds > 0 ? bytes / windowSeconds : -1;
        }

        public double errorRate() { return count == 0 ? -1 : (double) errors / count; }

        public double meanHandlerMs() { return count == 0 ? -1 : handlerMainThreadNs / 1_000_000.0 / count; }
        public double meanEncodeMs() { return count == 0 ? -1 : encodeNs / 1_000_000.0 / count; }
        public double meanDecodeMs() { return count == 0 ? -1 : decodeNs / 1_000_000.0 / count; }

        /** Size percentiles from the bounded samples; -1 when no samples. */
        public double sizeP50() { return sizePercentile(0.50); }
        public double sizeP95() { return sizePercentile(0.95); }
        public double sizeMax() { return sizePercentile(1.0); }

        private double sizePercentile(double q) {
            if (sizeSamples.isEmpty()) return -1;
            List<Integer> sorted = new ArrayList<>(sizeSamples);
            Collections.sort(sorted);
            int idx = (int) Math.ceil(q * sorted.size()) - 1;
            return sorted.get(Math.max(0, Math.min(idx, sorted.size() - 1)));
        }

        /** Observed (wire/handler) latency p50; -1 when no latency samples. Never labelled RTT. */
        public double observedLatencyP50Ms() {
            if (latencySamples.isEmpty()) return -1;
            List<Double> sorted = new ArrayList<>(latencySamples);
            Collections.sort(sorted);
            return sorted.get(sorted.size() / 2);
        }
    }

    private final Map<PacketKey, PacketStats> packets = new LinkedHashMap<>();
    private final Map<EndpointKind, long[]> endpointCounts = new LinkedHashMap<>();

    /**
     * Record one packet's metadata. No payload parameter exists on purpose.
     * observedLatencyMs may be null (unknown); handlerNs is local handler
     * time and is stored separately from latency.
     */
    public void recordPacket(PacketKey key, int sizeBytes, long encodeNs, long decodeNs,
                             long handlerNs, boolean mainThread, boolean error,
                             Double observedLatencyMs, EndpointKind endpoint, long queueDepth) {
        if (sizeBytes < 0) throw new IllegalArgumentException("sizeBytes must be >= 0");
        if (encodeNs < 0 || decodeNs < 0 || handlerNs < 0) throw new IllegalArgumentException("durations must be >= 0");
        PacketStats s = packets.computeIfAbsent(key, PacketStats::new);
        s.count++;
        s.bytes += sizeBytes;
        if (error) s.errors++;
        s.encodeNs += encodeNs;
        s.decodeNs += decodeNs;
        if (mainThread) s.handlerMainThreadNs += handlerNs;
        if (s.sizeSamples.size() < PacketStats.MAX_SIZE_SAMPLES) s.sizeSamples.add(sizeBytes);
        else s.droppedSizeSamples++;
        if (observedLatencyMs != null) s.latencySamples.add(observedLatencyMs);
        s.queueDepthMax = Math.max(s.queueDepthMax, queueDepth);
        long[] c = endpointCounts.computeIfAbsent(endpoint, k -> new long[2]);
        c[0]++;
        c[1] += sizeBytes;
    }

    public Map<PacketKey, PacketStats> packetStats() { return Collections.unmodifiableMap(packets); }

    /** Exact counts/bytes per endpoint kind (integrated vs remote), kept separate. */
    public Map<EndpointKind, long[]> endpointCounts() { return Collections.unmodifiableMap(endpointCounts); }

    /** Heaviest channels by count in the window, for spam investigation (metadata only). */
    public List<PacketStats> topByCount(int n) {
        List<PacketStats> all = new ArrayList<>(packets.values());
        all.sort((a, b) -> Long.compare(b.count(), a.count()));
        return all.subList(0, Math.min(n, all.size()));
    }

    // ---- disk I/O ----

    public enum IoKind { READ, WRITE, FLUSH }
    public enum IoSubsystem { REGION_FILES, CHUNKS, SAVE, CONFIG_LOG, ASSETS, SHADER_CACHE, DH_DATABASE, OTHER }

    public record IoEvent(IoSubsystem subsystem, IoKind kind, long bytes, long durationNs,
                          boolean error, long queueDepth, long startNs, long endNs) {
        public IoEvent {
            if (bytes < 0 || durationNs < 0) throw new IllegalArgumentException("bytes/duration must be >= 0");
            if (endNs < startNs) throw new IllegalArgumentException("endNs must be >= startNs");
        }
    }

    public static final class IoStats {
        private long reads, writes, flushes, bytesRead, bytesWritten, errors;
        private long totalDurationNs;
        private long queueDepthMax;

        public long reads() { return reads; }
        public long writes() { return writes; }
        public long flushes() { return flushes; }
        public long bytesRead() { return bytesRead; }
        public long bytesWritten() { return bytesWritten; }
        public long errors() { return errors; }
        public double meanDurationMs() {
            long ops = reads + writes + flushes;
            return ops == 0 ? -1 : totalDurationNs / 1_000_000.0 / ops;
        }
        public long queueDepthMax() { return queueDepthMax; }
    }

    private final Map<IoSubsystem, IoStats> ioBySubsystem = new LinkedHashMap<>();
    private final List<IoEvent> ioEvents = new ArrayList<>();
    private static final int MAX_IO_EVENTS = 8192;
    private long droppedIoEvents;

    public void recordIo(IoEvent e) {
        IoStats s = ioBySubsystem.computeIfAbsent(e.subsystem(), k -> new IoStats());
        switch (e.kind()) {
            case READ -> { s.reads++; s.bytesRead += e.bytes(); }
            case WRITE -> { s.writes++; s.bytesWritten += e.bytes(); }
            case FLUSH -> s.flushes++;
        }
        if (e.error()) s.errors++;
        s.totalDurationNs += e.durationNs();
        s.queueDepthMax = Math.max(s.queueDepthMax, e.queueDepth());
        if (ioEvents.size() < MAX_IO_EVENTS) ioEvents.add(e);
        else droppedIoEvents++;
    }

    public Map<IoSubsystem, IoStats> ioStats() { return Collections.unmodifiableMap(ioBySubsystem); }
    public long droppedIoEvents() { return droppedIoEvents; }

    /** Result of correlating a blocked-thread interval with I/O events overlapping it. */
    public record IoStallCorrelation(long overlapNs, long ioBytes, long ioDurationNs, int ioEventCount,
                                     String uncertainty) {}

    /**
     * Correlate a thread-block interval with overlapping I/O events.
     * Returns empty when there is no overlapping I/O (async/unrelated I/O
     * is never blamed) or when either side is missing. A correlation is
     * evidence of overlap in time, not proof the I/O caused the block —
     * the uncertainty string says so on every result.
     */
    public Optional<IoStallCorrelation> correlateStall(long blockStartNs, long blockEndNs) {
        if (blockEndNs <= blockStartNs) return Optional.empty();
        long overlap = 0, bytes = 0, dur = 0;
        int n = 0;
        for (IoEvent e : ioEvents) {
            long s = Math.max(blockStartNs, e.startNs());
            long en = Math.min(blockEndNs, e.endNs());
            if (en > s) {
                overlap += en - s;
                bytes += e.bytes();
                dur += e.durationNs();
                n++;
            }
        }
        if (n == 0 || overlap <= 0) return Optional.empty();
        return Optional.of(new IoStallCorrelation(overlap, bytes, dur, n,
                "correlation only: I/O overlapped the blocked interval for " + (overlap / 1_000_000.0)
                        + " ms; causation requires the blocked thread's stack showing the I/O call"));
    }
}

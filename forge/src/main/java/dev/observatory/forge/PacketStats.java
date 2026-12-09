package dev.observatory.forge;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Packet metrics (M6, prompt §4.7). Pure Java — no Forge/Netty imports.
 *
 * <p>Counts and bytes ONLY. This class has no payload field, no chat
 * field, no address field — by construction it cannot store a packet
 * payload, chat text, credentials or addresses. Callers pass
 * {@code channel} (a {@code ResourceLocation} string, or
 * {@code "unknown"} when the event does not expose it — Forge's
 * {@code NetworkEvent} does not expose the channel, so per-channel
 * attribution from Forge events is a documented capability gap),
 * {@code direction} ({@code PLAY_TO_SERVER}, {@code PLAY_TO_CLIENT},
 * {@code LOGIN_TO_SERVER}, {@code LOGIN_TO_CLIENT}), the byte count
 * ({@code FriendlyByteBuf.readableBytes()} — non-consuming) and the
 * encode/decode time when measured (usually not measured: no Forge
 * event reports it).
 *
 * <p>Integrated vs dedicated server is a caller-supplied flag; login
 * traffic (LOGIN_*) is always kept separate from play traffic.
 * Spam suspicion is a rate threshold per channel+direction, never a
 * single packet.
 */
public final class PacketStats {
    /** Bytes are never stored per packet; only aggregates. */
    public record Key(String channel, String direction, String phase) {
    }

    public static final class ChannelStats {
        private final Key key;
        private long count;
        private long bytesTotal;
        private long bytesMin = Long.MAX_VALUE;
        private long bytesMax;
        private long encodeDecodeNs;
        private long encodeDecodeSamples;
        private long errors;

        ChannelStats(Key key) {
            this.key = key;
        }

        void note(long bytes, long encodeDecodeNs) {
            count++;
            bytesTotal += bytes;
            bytesMin = Math.min(bytesMin, bytes);
            bytesMax = Math.max(bytesMax, bytes);
            if (encodeDecodeNs >= 0) {
                this.encodeDecodeNs += encodeDecodeNs;
                encodeDecodeSamples++;
            }
        }

        public Key key() {
            return key;
        }

        public long count() {
            return count;
        }

        public long bytesTotal() {
            return bytesTotal;
        }

        public long bytesMin() {
            return count == 0 ? 0 : bytesMin;
        }

        public long bytesMax() {
            return bytesMax;
        }

        public double bytesMean() {
            return count == 0 ? Double.NaN : (double) bytesTotal / count;
        }

        /** Mean encode/decode time in ms, or NaN when never measured. */
        public double encodeDecodeMeanMs() {
            return encodeDecodeSamples == 0 ? Double.NaN
                    : encodeDecodeNs / 1_000_000.0 / encodeDecodeSamples;
        }

        public long errors() {
            return errors;
        }
    }

    /** One second of traffic, for count/s and bytes/s. */
    private static final class SecondBucket {
        long count;
        long bytes;
    }

    private final Map<Key, ChannelStats> byKey = new LinkedHashMap<>();
    private final Map<Key, SecondBucket[]> perSecond = new LinkedHashMap<>();
    private final int windowSeconds;
    private long totalPackets;
    private long totalBytes;
    private long loginPackets;
    private long loginBytes;

    public PacketStats() {
        this(60);
    }

    public PacketStats(int windowSeconds) {
        this.windowSeconds = Math.max(1, windowSeconds);
    }

    /**
     * Records one packet. {@code nowSec} is epoch seconds (wall clock is
     * fine for bucketing rates; durations are never computed from it).
     * {@code encodeDecodeNs} is {@code -1} when not measured.
     */
    public synchronized void notePacket(String channel, String direction, long bytes,
            long encodeDecodeNs, long nowSec) {
        String ch = channel == null ? "unknown" : channel;
        String dir = direction == null ? "unknown" : direction;
        String phase = dir.startsWith("LOGIN") ? "login" : "play";
        Key key = new Key(ch, dir, phase);
        ChannelStats s = byKey.computeIfAbsent(key, ChannelStats::new);
        s.note(bytes, encodeDecodeNs);
        SecondBucket[] buckets = perSecond.computeIfAbsent(key,
                k -> new SecondBucket[windowSeconds]);
        int idx = (int) (nowSec % windowSeconds);
        SecondBucket b = buckets[idx];
        if (b == null) {
            b = new SecondBucket();
            buckets[idx] = b;
        }
        b.count++;
        b.bytes += bytes;
        totalPackets++;
        totalBytes += bytes;
        if ("login".equals(phase)) {
            loginPackets++;
            loginBytes += bytes;
        }
    }

    public synchronized void noteError(String channel, String direction) {
        Key key = new Key(channel == null ? "unknown" : channel,
                direction == null ? "unknown" : direction,
                direction != null && direction.startsWith("LOGIN") ? "login" : "play");
        byKey.computeIfAbsent(key, ChannelStats::new).errors++;
    }

    /** Packets/s for a key over the last {@code seconds} of the window (approx: whole window). */
    public synchronized double packetsPerSecond(Key key) {
        SecondBucket[] buckets = perSecond.get(key);
        if (buckets == null) {
            return 0;
        }
        long c = 0;
        for (SecondBucket b : buckets) {
            if (b != null) {
                c += b.count;
            }
        }
        return (double) c / windowSeconds;
    }

    public synchronized double bytesPerSecond(Key key) {
        SecondBucket[] buckets = perSecond.get(key);
        if (buckets == null) {
            return 0;
        }
        long c = 0;
        for (SecondBucket b : buckets) {
            if (b != null) {
                c += b.bytes;
            }
        }
        return (double) c / windowSeconds;
    }

    /**
     * Spam suspects: keys whose packets/s exceed {@code packetsPerSecond}.
     * A single burst is not enough — the rate is averaged over the whole
     * window, so only sustained excess is flagged.
     */
    public synchronized List<ChannelStats> spamSuspects(double packetsPerSecond) {
        List<ChannelStats> out = new ArrayList<>();
        for (ChannelStats s : byKey.values()) {
            if (packetsPerSecond(s.key()) > packetsPerSecond) {
                out.add(s);
            }
        }
        out.sort((a, b) -> Long.compare(b.count(), a.count()));
        return out;
    }

    public synchronized List<ChannelStats> snapshot() {
        return List.copyOf(byKey.values());
    }

    public synchronized long totalPackets() {
        return totalPackets;
    }

    public synchronized long totalBytes() {
        return totalBytes;
    }

    public synchronized long loginPackets() {
        return loginPackets;
    }

    public synchronized long loginBytes() {
        return loginBytes;
    }

    public synchronized Map<String, Object> summaryAttributes() {
        Map<String, Object> a = new LinkedHashMap<>();
        a.put("packets_total", totalPackets);
        a.put("bytes_total", totalBytes);
        a.put("login_packets", loginPackets);
        a.put("login_bytes", loginBytes);
        a.put("channels_tracked", byKey.size());
        StringBuilder top = new StringBuilder();
        byKey.values().stream()
                .sorted((x, y) -> Long.compare(y.count(), x.count()))
                .limit(5)
                .forEach(s -> {
                    if (top.length() > 0) {
                        top.append(';');
                    }
                    top.append(s.key().channel()).append('/').append(s.key().direction())
                            .append('=').append(s.count()).append("pkts,")
                            .append(s.bytesTotal()).append('B');
                });
        a.put("top_channels", top.toString());
        return a;
    }
}

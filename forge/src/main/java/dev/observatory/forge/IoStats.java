package dev.observatory.forge;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Disk I/O metrics + log-spam fingerprinting (M6, prompt §4.7). Pure Java.
 *
 * <p>I/O: per-subsystem operation counts, handler-dispatch durations and
 * errors. Durations measured here are event-dispatch times, labelled as
 * such — the Forge events available to this mod do not report disk
 * latency, so disk latency itself is {@code not measured} and is never
 * inferred from dispatch time. Byte counts are recorded only where a
 * real size is supplied by the caller; otherwise the subsystem reports
 * {@code bytes = not measured}, never zero.
 *
 * <p>Log spam: two-stage fingerprinting. Stage 1 hashes the raw line
 * (cheap) and counts repeats. Stage 2 normalises only lines whose hash
 * repeats at least {@link #NORMALISE_AFTER} times in the window: numbers,
 * UUIDs, hex strings and coordinates collapse to placeholders, and
 * password/token/key/bearer values are redacted outright (Forge-side
 * equivalent of {@code core/Redaction} — the core jar is not a Forge
 * dependency, so the patterns are duplicated here and must stay in sync).
 * Only normalised fingerprints + counts are ever retained; raw lines are
 * never stored. The map is bounded (oldest fingerprints evicted, counted).
 */
public final class IoStats {
    public static final int NORMALISE_AFTER = 5;
    public static final int MAX_FINGERPRINTS = 1024;

    private static final Pattern NUMBERS = Pattern.compile("\\d+");
    private static final Pattern UUID = Pattern.compile(
            "[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");
    private static final Pattern LONG_HEX = Pattern.compile("\\b[0-9a-fA-F]{16,}\\b");
    private static final Pattern SECRET = Pattern.compile(
            "(?i)(password|passwd|token|secret|api[_-]?key|bearer|auth)\\s*[:=]\\s*[^\\s,;]+");

    public static final class SubsystemStats {
        private final String subsystem;
        private long ops;
        private long dispatchNs;
        private long errors;
        private Long bytesTotal;

        SubsystemStats(String subsystem) {
            this.subsystem = subsystem;
        }

        void note(long dispatchNs, long errors, Long bytes) {
            ops++;
            this.dispatchNs += Math.max(0, dispatchNs);
            this.errors += errors;
            if (bytes != null) {
                bytesTotal = (bytesTotal == null ? 0 : bytesTotal) + bytes;
            }
        }

        public String subsystem() {
            return subsystem;
        }

        public long ops() {
            return ops;
        }

        /** Mean event-dispatch time in ms (NOT disk latency — see class header). */
        public double dispatchMeanMs() {
            return ops == 0 ? Double.NaN : dispatchNs / 1_000_000.0 / ops;
        }

        public long errors() {
            return errors;
        }

        /** Total bytes, or null when byte counts are not measured for this subsystem. */
        public Long bytesTotal() {
            return bytesTotal;
        }
    }

    public record Fingerprint(String normalised, long count, long firstSeenMs, long lastSeenMs) {
    }

    private final Map<String, SubsystemStats> subsystems = new LinkedHashMap<>();
    private final Map<String, long[]> rawCounts = new LinkedHashMap<>(); // hash -> [count, firstMs, lastMs]
    private final Map<String, Fingerprint> fingerprints = new LinkedHashMap<>();
    private long evictedFingerprints;

    public synchronized void noteIo(String subsystem, long dispatchNs, long errors, Long bytes) {
        subsystems.computeIfAbsent(subsystem, SubsystemStats::new)
                .note(dispatchNs, errors, bytes);
    }

    /**
     * Notes one log line. Only a hash + counts are kept until the line
     * repeats {@link #NORMALISE_AFTER} times; the normalised fingerprint
     * is then derived from the line itself (the caller must pass the same
     * line again — in practice the next repeat triggers normalisation).
     * Returns the fingerprint when one was (newly) created, else null.
     */
    public synchronized String noteLogLine(String line, long nowMs) {
        if (line == null || line.isEmpty()) {
            return null;
        }
        String hash = Integer.toHexString(line.hashCode());
        long[] c = rawCounts.get(hash);
        if (c == null) {
            rawCounts.put(hash, new long[]{1, nowMs, nowMs});
            return null;
        }
        c[0]++;
        c[2] = nowMs;
        if (c[0] == NORMALISE_AFTER) {
            String fp = normalise(line);
            fingerprints.put(fp, new Fingerprint(fp, c[0], c[1], c[2]));
            if (fingerprints.size() > MAX_FINGERPRINTS) {
                String oldest = fingerprints.keySet().iterator().next();
                fingerprints.remove(oldest);
                evictedFingerprints++;
            }
            return fp;
        }
        Fingerprint existing = fingerprints.get(normalise(line));
        if (existing != null) {
            fingerprints.put(existing.normalised(), new Fingerprint(
                    existing.normalised(), existing.count() + 1,
                    existing.firstSeenMs(), nowMs));
        }
        return null;
    }

    /** Normalises + redacts a log line for fingerprinting. Public for tests. */
    public static String normalise(String line) {
        String s = SECRET.matcher(line).replaceAll("$1=<redacted>");
        s = UUID.matcher(s).replaceAll("#UUID#");
        s = LONG_HEX.matcher(s).replaceAll("#HEX#");
        s = NUMBERS.matcher(s).replaceAll("#");
        return s.length() > 200 ? s.substring(0, 200) : s;
    }

    /** Top fingerprints by count (most repeated first). */
    public synchronized List<Fingerprint> topFingerprints(int limit) {
        List<Fingerprint> out = new ArrayList<>(fingerprints.values());
        out.sort((a, b) -> Long.compare(b.count(), a.count()));
        return out.subList(0, Math.min(limit, out.size()));
    }

    public synchronized List<SubsystemStats> snapshot() {
        return List.copyOf(subsystems.values());
    }

    public synchronized long evictedFingerprints() {
        return evictedFingerprints;
    }

    public synchronized Map<String, Object> summaryAttributes() {
        Map<String, Object> a = new LinkedHashMap<>();
        for (SubsystemStats s : subsystems.values()) {
            a.put("io." + s.subsystem() + ".ops", s.ops());
            a.put("io." + s.subsystem() + ".errors", s.errors());
            a.put("io." + s.subsystem() + ".bytes",
                    s.bytesTotal() == null ? "not measured" : s.bytesTotal());
        }
        a.put("logspam.fingerprints", fingerprints.size());
        a.put("logspam.evicted", evictedFingerprints);
        return a;
    }
}

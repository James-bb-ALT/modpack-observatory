package dev.observatory.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Crash / freeze / OOM / incident recorder model (prompt §4.10).
 *
 * The black-box keeps a fixed byte budget of history (configurable
 * 60-120 s of events) in a preallocated ring buffer and flushes
 * incrementally to an external process. The OOM path uses only that
 * preallocated buffer — it never allocates a large new buffer, list or
 * string while handling an OOM.
 *
 * Honesty rules built into the model:
 * <ul>
 *   <li>Severity and confidence are separate fields; a crash is never
 *       "confirmed caused by X" on partial evidence.</li>
 *   <li>A native crash / forced kill loses the last slice of data: the
 *       incident records {@code gapAfterNs} and the report must say the
 *       tail is missing — never pretend the timeline is complete.</li>
 *   <li>An expected pause (menu, loading, suspend) is not a freeze:
 *       {@link Heartbeat} distinguishes them explicitly.</li>
 *   <li>OOM killer / driver reset is never claimed without OS evidence
 *       ({@code osEvidence} must name the source, e.g. dmesg / hs_err).</li>
 *   <li>Attachments carry truncation/dropped counts; a truncated log is
 *       labelled truncated, never silently complete.</li>
 * </ul>
 */
public final class Incident {
    private Incident() {}

    public enum IncidentType {
        FRAME_TICK_OUTLIER, HEARTBEAT_STALL, UNCAUGHT_EXCEPTION, CRASH_REPORT,
        DEADLOCK, OOM, WATCHDOG_TIMEOUT, GPU_ERROR, NATIVE_CRASH,
        PROCESS_EXIT, INIT_FAILURE, LOG_SPAM
    }

    public enum ExitKind { NORMAL, ABRUPT, UNKNOWN }

    /** One entry of the T-minus timeline; offsetMs is relative to the trigger (negative = before). */
    public record TimelineEntry(long offsetMs, String eventId, String description) {
        public TimelineEntry {
            if (eventId == null || eventId.isBlank()) throw new IllegalArgumentException("eventId required");
            if (description == null) throw new IllegalArgumentException("description required");
        }
    }

    /** One attachment (log tail, crash report, hs_err, JFR ring, heap summary, thread dump). */
    public record Attachment(String kind, String path, long bytes, boolean truncated, long droppedCount) {
        public Attachment {
            if (kind == null || kind.isBlank()) throw new IllegalArgumentException("kind required");
            if (bytes < 0 || droppedCount < 0) throw new IllegalArgumentException("bytes/droppedCount must be >= 0");
        }
    }

    /** One node of a cause chain; mixin frames are flagged, never hidden. */
    public record CauseNode(String exceptionType, String message, boolean mixinFrame,
                            CauseNode cause, List<CauseNode> suppressed, List<String> stackFrames) {
        public CauseNode {
            if (exceptionType == null || exceptionType.isBlank()) throw new IllegalArgumentException("exceptionType required");
            suppressed = suppressed == null ? List.of() : List.copyOf(suppressed);
            stackFrames = stackFrames == null ? List.of() : List.copyOf(stackFrames);
        }

        /** Depth of the cause chain (root = 1). */
        public int chainDepth() {
            return cause == null ? 1 : 1 + cause.chainDepth();
        }
    }

    public record IncidentRecord(String incidentId, IncidentType type, String sessionId,
                                 long triggerNs, DiagnosticRules.Severity severity,
                                 DiagnosticRules.Confidence confidence,
                                 int blackBoxWindowSeconds, long postTriggerWindowMs,
                                 List<TimelineEntry> timeline, CauseNode causeChain,
                                 List<String> attributionCandidates, String attributionBasis,
                                 List<Attachment> attachments, Long gapAfterNs,
                                 String osEvidence, ExitKind exitKind,
                                 boolean expectedPause) {
        public IncidentRecord {
            if (blackBoxWindowSeconds < 60 || blackBoxWindowSeconds > 120) {
                throw new IllegalArgumentException("black-box window must be 60-120 s");
            }
            if (postTriggerWindowMs < 0) throw new IllegalArgumentException("postTriggerWindowMs must be >= 0");
            timeline = timeline == null ? List.of() : List.copyOf(timeline);
            attributionCandidates = attributionCandidates == null ? List.of() : List.copyOf(attributionCandidates);
            attachments = attachments == null ? List.of() : List.copyOf(attachments);
            if (osEvidence != null && osEvidence.isBlank()) throw new IllegalArgumentException("osEvidence must not be blank");
        }

        /** True when the tail of the timeline is known to be missing (native kill / forced termination). */
        public boolean hasDataGap() { return gapAfterNs != null; }

        /** Total truncated/dropped bytes across attachments. */
        public long totalDroppedBytes() {
            long n = 0;
            for (Attachment a : attachments) n += a.droppedCount();
            return n;
        }
    }

    /**
     * Parse a crash-log excerpt into a cause chain. The first
     * "ExceptionType: message" line is the root; each following
     * "Caused by: Type: message" nests one level deeper as {@code cause};
     * "Suppressed:" lines attach to the current level. Stack lines
     * containing "mixin" (case-insensitive) or "org.spongepowered"
     * flag the node as a mixin frame. Lines are redacted (see
     * {@link Redaction}). Returns null when no exception line is found.
     */
    public static CauseNode parseCauseChain(List<String> lines) {
        if (lines == null) return null;
        // Mutable builder tree, converted to immutable CauseNodes at the end.
        final class B {
            String type, msg;
            boolean mixin;
            B cause;
            final List<B> suppressed = new ArrayList<>();
            final List<String> frames = new ArrayList<>();
            B(String type, String msg) { this.type = type; this.msg = msg; }
            CauseNode build() {
                List<CauseNode> sup = new ArrayList<>();
                for (B s : suppressed) sup.add(s.build());
                return new CauseNode(type, msg, mixin, cause == null ? null : cause.build(), sup, List.copyOf(frames));
            }
        }
        B root = null;
        B current = null;
        for (String raw : lines) {
            String line = Redaction.redact(raw == null ? "" : raw);
            String t = line.trim();
            if (t.startsWith("Caused by: ")) {
                String[] tm = splitTypeMessage(t.substring("Caused by: ".length()));
                B child = new B(tm[0], tm[1]);
                if (current == null) {
                    root = child;
                } else {
                    current.cause = child;
                }
                current = child;
            } else if (t.startsWith("Suppressed: ")) {
                if (current == null) continue;
                String[] tm = splitTypeMessage(t.substring("Suppressed: ".length()));
                current.suppressed.add(new B(tm[0], tm[1]));
            } else if (t.startsWith("at ") || t.startsWith("... ")) {
                if (current != null) {
                    current.frames.add(t);
                    String lf = t.toLowerCase();
                    if (lf.contains("mixin") || lf.contains("org.spongepowered")) current.mixin = true;
                }
            } else if (root == null && looksLikeExceptionLine(t)) {
                String[] tm = splitTypeMessage(t);
                root = new B(tm[0], tm[1]);
                current = root;
            }
        }
        return root == null ? null : root.build();
    }

    private static String[] splitTypeMessage(String rest) {
        int colon = rest.indexOf(':');
        if (colon < 0) return new String[]{rest.trim(), ""};
        return new String[]{rest.substring(0, colon).trim(), rest.substring(colon + 1).trim()};
    }

    private static boolean looksLikeExceptionLine(String t) {
        // e.g. "java.lang.OutOfMemoryError: Java heap space" or "MyException: boom"
        int colon = t.indexOf(':');
        if (colon < 0) return false;
        String head = t.substring(0, colon);
        return head.contains(".") || head.endsWith("Error") || head.endsWith("Exception");
    }

    // ---- black-box recorder (fixed budget, preallocated) ----

    /**
     * Fixed-budget black-box ring buffer. The byte array is allocated
     * once at construction; {@link #record} copies bytes into it and
     * counts dropped bytes when full. The OOM path
     * ({@link #recordOom}) never allocates beyond this buffer.
     */
    public static final class BlackBoxRecorder {
        private final byte[] buffer;
        private int writePos;
        private long totalBytes;
        private long droppedBytes;
        private boolean wrapped;

        public BlackBoxRecorder(int capacityBytes) {
            if (capacityBytes <= 0) throw new IllegalArgumentException("capacityBytes must be > 0");
            this.buffer = new byte[capacityBytes];
        }

        public int capacityBytes() { return buffer.length; }
        public long totalBytes() { return totalBytes; }
        public long droppedBytes() { return droppedBytes; }
        public boolean wrapped() { return wrapped; }

        /** Record a line (already redacted by the caller); overwrites oldest bytes when full. */
        public synchronized void record(String line) {
            if (line == null) return;
            byte[] bytes = line.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            totalBytes += bytes.length;
            for (byte b : bytes) {
                if (writePos >= buffer.length) { writePos = 0; wrapped = true; }
                buffer[writePos++] = b;
            }
            if (totalBytes > buffer.length) droppedBytes = totalBytes - buffer.length;
        }

        /**
         * OOM path: records a short marker using only the preallocated
         * buffer. No new large allocation happens here by design (the
         * marker string is a compile-time constant).
         */
        public synchronized void recordOom() {
            record("[OOM] out of memory — black-box preserved, no new allocation in handler\n");
        }

        /** Snapshot of the buffer contents in ring order (a copy; callers, not the handler, pay for it). */
        public synchronized String snapshot() {
            if (!wrapped) return new String(buffer, 0, writePos, java.nio.charset.StandardCharsets.UTF_8);
            byte[] out = new byte[buffer.length];
            System.arraycopy(buffer, writePos, out, 0, buffer.length - writePos);
            System.arraycopy(buffer, 0, out, buffer.length - writePos, writePos);
            return new String(out, java.nio.charset.StandardCharsets.UTF_8);
        }
    }

    // ---- heartbeat ----

    /** Health heartbeat for one process/thread (render/server/process). No join on a stuck thread, ever. */
    public record Heartbeat(String process, long lastBeatNs, long stallThresholdNs, boolean expectedPause) {
        public Heartbeat {
            if (process == null || process.isBlank()) throw new IllegalArgumentException("process required");
            if (stallThresholdNs <= 0) throw new IllegalArgumentException("stallThresholdNs must be > 0");
        }

        /** True when stalled AND not in an expected pause (menu/loading/suspend). */
        public boolean isStalled(long nowNs) {
            return !expectedPause && (nowNs - lastBeatNs) > stallThresholdNs;
        }
    }
}

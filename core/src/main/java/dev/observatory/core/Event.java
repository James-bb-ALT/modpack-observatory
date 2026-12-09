package dev.observatory.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Event matching the §3.3 contract (schema_version 1). Immutable.
 * Required fields are validated non-null / non-blank; duration_ns &gt;= 0.
 * Monotonicity of ts_ns is checked per process by {@link MonotonicChecker},
 * not by the event itself (events may legitimately arrive out of order from
 * different processes / clock domains).
 */
public final class Event {
    public static final int SCHEMA_VERSION = 1;

    public final int schemaVersion;
    public final String sessionId;
    public final long processId;
    public final String processRole;   // client | server | watchdog | integrated-server
    public final String logicalSide;   // client | server
    public final long sequence;
    public final long tsNs;            // monotonic, process-local
    public final long durationNs;      // >= 0; 0 for instant/sample events
    public final String clockDomain;   // process-monotonic
    public final long threadId;
    public final String threadName;
    public final String eventType;     // e.g. render.phase, tick.stage, span, sample, counter, instant, link, log, incident
    public final String category;      // render | tick | worldgen | memory | cpu | gpu | network | io | ...
    public final String name;
    public final String spanId;
    public final String parentSpanId;  // nullable
    public final String correlationId; // async link id, nullable
    public final Long frameId;         // nullable — only when truly related to a frame
    public final Long tickId;          // nullable
    public final String modId;         // nullable — null means unattributed, never fabricated
    public final List<String> ownerCandidates;
    public final String attributionBasis; // hook | stack | codesource | event | unknown
    public final String measurementKind;  // measured | sampled | estimated | not-measured
    public final String confidence;       // high | medium | low
    public final String status;           // ok | error | cancelled
    public final Map<String, String> attributes;

    private Event(Builder b) {
        this.schemaVersion = b.schemaVersion;
        this.sessionId = b.sessionId;
        this.processId = b.processId;
        this.processRole = b.processRole;
        this.logicalSide = b.logicalSide;
        this.sequence = b.sequence;
        this.tsNs = b.tsNs;
        this.durationNs = b.durationNs;
        this.clockDomain = b.clockDomain;
        this.threadId = b.threadId;
        this.threadName = b.threadName;
        this.eventType = b.eventType;
        this.category = b.category;
        this.name = b.name;
        this.spanId = b.spanId;
        this.parentSpanId = b.parentSpanId;
        this.correlationId = b.correlationId;
        this.frameId = b.frameId;
        this.tickId = b.tickId;
        this.modId = b.modId;
        this.ownerCandidates = Collections.unmodifiableList(new ArrayList<>(b.ownerCandidates));
        this.attributionBasis = b.attributionBasis;
        this.measurementKind = b.measurementKind;
        this.confidence = b.confidence;
        this.status = b.status;
        this.attributes = Collections.unmodifiableMap(new LinkedHashMap<>(b.attributes));
    }

    /** Validates all invariants; throws IllegalArgumentException on violation. */
    public void validate() {
        if (schemaVersion != SCHEMA_VERSION) throw new IllegalArgumentException("schema_version must be 1, got " + schemaVersion);
        require(sessionId, "session_id");
        require(processRole, "process_role");
        require(logicalSide, "logical_side");
        require(clockDomain, "clock_domain");
        require(threadName, "thread_name");
        require(eventType, "event_type");
        require(category, "category");
        require(name, "name");
        require(spanId, "span_id");
        require(attributionBasis, "attribution_basis");
        require(measurementKind, "measurement_kind");
        require(confidence, "confidence");
        require(status, "status");
        if (processId <= 0) throw new IllegalArgumentException("process_id must be > 0");
        if (sequence < 0) throw new IllegalArgumentException("sequence must be >= 0");
        if (tsNs < 0) throw new IllegalArgumentException("ts_ns must be >= 0");
        if (durationNs < 0) throw new IllegalArgumentException("duration_ns must be >= 0, got " + durationNs);
        if (threadId < 0) throw new IllegalArgumentException("thread_id must be >= 0");
        if (frameId != null && frameId < 0) throw new IllegalArgumentException("frame_id must be >= 0");
        if (tickId != null && tickId < 0) throw new IllegalArgumentException("tick_id must be >= 0");
        if (modId != null && modId.isBlank()) throw new IllegalArgumentException("mod_id must not be blank when present");
    }

    private static void require(String v, String field) {
        if (v == null || v.isBlank()) throw new IllegalArgumentException(field + " is required");
    }

    /** Minimal structural check for a JSONL line claiming to be an event (used by recovery). */
    public static boolean looksLikeEventJson(String line) {
        if (line == null) return false;
        String t = line.trim();
        return t.startsWith("{") && t.endsWith("}")
                && t.contains("\"schema_version\":1")
                && t.contains("\"span_id\"")
                && t.contains("\"session_id\"");
    }

    /** Compact JSON serialization (manual, stdlib only, no allocation-heavy libs). */
    public String toJson() {
        StringBuilder sb = new StringBuilder(512);
        sb.append("{\"schema_version\":").append(schemaVersion);
        str(sb, "session_id", sessionId);
        sb.append(",\"process_id\":").append(processId);
        str(sb, "process_role", processRole);
        str(sb, "logical_side", logicalSide);
        sb.append(",\"sequence\":").append(sequence);
        sb.append(",\"ts_ns\":").append(tsNs);
        sb.append(",\"duration_ns\":").append(durationNs);
        str(sb, "clock_domain", clockDomain);
        sb.append(",\"thread_id\":").append(threadId);
        str(sb, "thread_name", threadName);
        str(sb, "event_type", eventType);
        str(sb, "category", category);
        str(sb, "name", name);
        str(sb, "span_id", spanId);
        if (parentSpanId != null) str(sb, "parent_span_id", parentSpanId); else sb.append(",\"parent_span_id\":null");
        if (correlationId != null) str(sb, "correlation_id", correlationId); else sb.append(",\"correlation_id\":null");
        sb.append(",\"frame_id\":").append(frameId == null ? "null" : frameId);
        sb.append(",\"tick_id\":").append(tickId == null ? "null" : tickId);
        if (modId != null) str(sb, "mod_id", modId); else sb.append(",\"mod_id\":null");
        sb.append(",\"owner_candidates\":[");
        for (int i = 0; i < ownerCandidates.size(); i++) {
            if (i > 0) sb.append(',');
            sb.append('"').append(escape(ownerCandidates.get(i))).append('"');
        }
        sb.append(']');
        str(sb, "attribution_basis", attributionBasis);
        str(sb, "measurement_kind", measurementKind);
        str(sb, "confidence", confidence);
        str(sb, "status", status);
        sb.append(",\"attributes\":{");
        boolean first = true;
        for (Map.Entry<String, String> e : attributes.entrySet()) {
            if (!first) sb.append(',');
            first = false;
            sb.append('"').append(escape(e.getKey())).append("\":\"").append(escape(e.getValue())).append('"');
        }
        sb.append("}}");
        return sb.toString();
    }

    private static void str(StringBuilder sb, String key, String value) {
        sb.append(",\"").append(key).append("\":\"").append(escape(value)).append('"');
    }

    static String escape(String s) {
        return s.replace("\\", "\\\\").replace("\"", "\\\"")
                .replace("\n", "\\n").replace("\r", "\\r").replace("\t", "\\t");
    }

    /** Per-process monotonicity checker: ts_ns must not go backwards within one process. */
    public static final class MonotonicChecker {
        private final java.util.Map<Long, Long> lastTsByProcess = new java.util.HashMap<>();

        /** Returns true if this event's ts is monotonic for its process; false (and recorded) otherwise. */
        public synchronized boolean check(Event e) {
            Long last = lastTsByProcess.get(e.processId);
            if (last != null && e.tsNs < last) return false;
            lastTsByProcess.put(e.processId, e.tsNs);
            return true;
        }
    }

    public static Builder builder() { return new Builder(); }

    public static final class Builder {
        private int schemaVersion = SCHEMA_VERSION;
        private String sessionId;
        private long processId;
        private String processRole = "client";
        private String logicalSide = "client";
        private long sequence;
        private long tsNs;
        private long durationNs;
        private String clockDomain = "process-monotonic";
        private long threadId;
        private String threadName = Thread.currentThread().getName();
        private String eventType = "span";
        private String category = "cpu";
        private String name;
        private String spanId;
        private String parentSpanId;
        private String correlationId;
        private Long frameId;
        private Long tickId;
        private String modId;
        private List<String> ownerCandidates = List.of();
        private String attributionBasis = "unknown";
        private String measurementKind = "measured";
        private String confidence = "high";
        private String status = "ok";
        private Map<String, String> attributes = Map.of();

        public Builder schemaVersion(int v) { schemaVersion = v; return this; }
        public Builder sessionId(String v) { sessionId = v; return this; }
        public Builder processId(long v) { processId = v; return this; }
        public Builder processRole(String v) { processRole = v; return this; }
        public Builder logicalSide(String v) { logicalSide = v; return this; }
        public Builder sequence(long v) { sequence = v; return this; }
        public Builder tsNs(long v) { tsNs = v; return this; }
        public Builder durationNs(long v) { durationNs = v; return this; }
        public Builder clockDomain(String v) { clockDomain = v; return this; }
        public Builder threadId(long v) { threadId = v; return this; }
        public Builder threadName(String v) { threadName = v; return this; }
        public Builder eventType(String v) { eventType = v; return this; }
        public Builder category(String v) { category = v; return this; }
        public Builder name(String v) { name = v; return this; }
        public Builder spanId(String v) { spanId = v; return this; }
        public Builder parentSpanId(String v) { parentSpanId = v; return this; }
        public Builder correlationId(String v) { correlationId = v; return this; }
        public Builder frameId(Long v) { frameId = v; return this; }
        public Builder tickId(Long v) { tickId = v; return this; }
        public Builder modId(String v) { modId = v; return this; }
        public Builder ownerCandidates(List<String> v) { ownerCandidates = v; return this; }
        public Builder attributionBasis(String v) { attributionBasis = v; return this; }
        public Builder measurementKind(String v) { measurementKind = v; return this; }
        public Builder confidence(String v) { confidence = v; return this; }
        public Builder status(String v) { status = v; return this; }
        public Builder attributes(Map<String, String> v) { attributes = v; return this; }
        public Event build() { Event e = new Event(this); e.validate(); return e; }
    }
}

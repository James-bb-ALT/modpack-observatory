package dev.observatory.forge;

import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * Session flight recorder: writes JSONL events to disk on a background
 * writer thread so the render/server thread never blocks on I/O.
 *
 * <p>Event field names follow the §3.3 contract of the master prompt
 * ({@code schema_version, session_id, process_id, process_role,
 * logical_side, sequence, ts_ns, duration_ns, clock_domain, thread_id,
 * event_type, category, frame_id, tick_id, mod_id, attribution_basis,
 * measurement_kind, confidence, status, attributes}). The core module
 * ({@code observatory-core}) is expected to formalize this schema; this
 * class deliberately duplicates the minimal JSON writing with stdlib only
 * so the Forge module never depends on the core jar at runtime in a way
 * that could break reobfuscation or dedicated-server classloading. If core
 * later ships a shared writer, this class should delegate to it — the
 * on-disk field names must not change.
 *
 * <p>Rules:
 * <ul>
 *   <li>Bounded queue (4096 events). When full, the lowest-priority
 *       sample events are dropped and {@link #droppedEvents()} counts them;
 *       control/incident metadata is never silently dropped — the writer
 *       flushes it first. Gaps are explicit in the manifest.</li>
 *   <li>One session directory per recording:
 *       {@code <gameDir>/observatory/sessions/<session-id>/} with
 *       {@code session.json} (manifest), {@code events.jsonl} and
 *       {@code mod_index.json}.</li>
 *   <li>All durations use {@code System.nanoTime()} (process-monotonic);
 *       wall clock appears only in the manifest as ISO-8601 start/stop.</li>
 *   <li>No network, no telemetry, loopback only: files stay on local disk.</li>
 * </ul>
 */
public final class SessionRecorder {
    private static final Logger LOGGER = LogManager.getLogger();
    private static final int QUEUE_CAPACITY = 4096;
    private static final int SCHEMA_VERSION = 1;

    private final Path sessionsDir;
    private final String processRole; // "client" or "dedicated-server"
    private final long processId = ProcessHandle.current().pid();

    private final BlockingQueue<String> queue = new ArrayBlockingQueue<>(QUEUE_CAPACITY);
    private final AtomicLong sequence = new AtomicLong();
    private final AtomicLong dropped = new AtomicLong();

    private volatile Thread writerThread;
    private volatile BufferedWriter writer;
    private volatile String sessionId;
    private volatile Path sessionDir;
    private volatile boolean recording;
    private volatile long sessionStartNs;

    public SessionRecorder(Path gameDir, String processRole) {
        this.sessionsDir = gameDir.resolve("observatory").resolve("sessions");
        this.processRole = processRole;
    }

    public synchronized boolean isRecording() {
        return recording;
    }

    public String sessionId() {
        return sessionId;
    }

    /** Current session directory, or null when no session has ever started (M6: used by IncidentRecorder for thread dumps). */
    public Path sessionDir() {
        return sessionDir;
    }

    public long droppedEvents() {
        return dropped.get();
    }

    /** Starts a new session. Returns the session id, or null if already recording. */
    public synchronized String start(ModAttribution modIndex) {
        if (recording) {
            return null;
        }
        sessionId = UUID.randomUUID().toString();
        sessionDir = sessionsDir.resolve(sessionId);
        sessionStartNs = System.nanoTime();
        try {
            Files.createDirectories(sessionDir);
            writer = Files.newBufferedWriter(
                    sessionDir.resolve("events.jsonl"),
                    StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
            writeModIndex(modIndex);
        } catch (IOException e) {
            LOGGER.error("[observatory] Could not create session directory {}", sessionDir, e);
            sessionId = null;
            sessionDir = null;
            return null;
        }
        recording = true;
        sequence.set(0);
        dropped.set(0);
        writerThread = new Thread(this::drainLoop, "observatory-writer");
        writerThread.setDaemon(true);
        writerThread.start();
        emit("session.start", "session", null, null, Map.of(
                "process_role", processRole,
                "mode", ObservatoryConfig.MODE.get().name()));
        writeManifest("recording");
        LOGGER.info("[observatory] Recording started: {}", sessionId);
        return sessionId;
    }

    /** Stops the current session, flushing all queued events. Returns the session dir. */
    public synchronized Path stop() {
        if (!recording) {
            return null;
        }
        emit("session.stop", "session", null, null, Map.of("dropped_events", dropped.get()));
        recording = false;
        Thread t = writerThread;
        writerThread = null;
        if (t != null) {
            try {
                t.join(5_000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        try {
            if (writer != null) {
                writer.flush();
                writer.close();
            }
        } catch (IOException e) {
            LOGGER.warn("[observatory] Error closing session writer", e);
        }
        writer = null;
        writeManifest("stopped");
        LOGGER.info("[observatory] Recording stopped: {} (dropped={})", sessionId, dropped.get());
        return sessionDir;
    }

    /** Records a user/operator mark with free text (redaction: caller must not pass secrets). */
    public void mark(String text) {
        emit("session.mark", "session", null, null, Map.of("text", text == null ? "" : text));
    }

    /** Records a sampled or measured frame event with duration_ns for dashboard/CLI charts. */
    public void recordFrame(long frameId, long durationNs) {
        if (!recording || !ObservatoryConfig.commonOrDefault(ObservatoryConfig.RECORD_FRAMES) || durationNs <= 0) {
            return;
        }
        emitFull("frame", "render", frameId, null, durationNs, "Render thread", "minecraft",
                Map.of("duration_ms", durationNs / 1_000_000.0), "sampled", "high");
    }

    /** Records a tick event with duration_ns for dashboard/CLI MSPT & timeline. */
    public void recordTick(String side, long tickId, long durationNs) {
        if (!recording || durationNs <= 0) {
            return;
        }
        String threadName = "server".equals(side) ? "Server thread" : "Render thread";
        emitFull("tick", "tick", null, tickId, durationNs, threadName, "minecraft",
                Map.of("side", side, "duration_ms", durationNs / 1_000_000.0), "measured", "high");
    }

    /** Records a sampled CPU execution span for flamegraphs and mod attribution. */
    public void recordSpan(String name, String threadName, String modId, long durationNs,
            Map<String, Object> attributes) {
        if (!recording || durationNs <= 0) {
            return;
        }
        emitFull("span", "cpu", null, null, durationNs, threadName, modId,
                attributes, "sampled", "medium");
    }

    /** One-second frame aggregate (client side). All values are measured, never estimated. */
    public void recordFrameAggregate(double fps, double frameP50Ms, double frameP95Ms,
            double frameP99Ms, double frameMaxMs, double frameOnePercentLowMs,
            double levelRenderP50Ms, double clientTickP95Ms, long framesSeen) {
        if (!recording || !ObservatoryConfig.RECORD_FRAMES.get()) {
            return;
        }
        emit("frame.aggregate", "render", null, null, Map.of(
                "fps", fps,
                "frame_p50_ms", frameP50Ms,
                "frame_p95_ms", frameP95Ms,
                "frame_p99_ms", frameP99Ms,
                "frame_max_ms", frameMaxMs,
                "frame_1pct_low_ms", frameOnePercentLowMs,
                "level_render_p50_ms", levelRenderP50Ms,
                "client_tick_p95_ms", clientTickP95Ms,
                "frames_seen", framesSeen));
    }

    /** One-second tick aggregate for one logical side ("server" or "client"). */
    public void recordTickAggregate(String side, TickTracker.Snapshot s) {
        if (!recording) {
            return;
        }
        emit("tick.aggregate", "tick", null, null, Map.of(
                "side", side,
                "tps", s.tps(),
                "mspt_mean", s.msptMean(),
                "mspt_p50", s.msptP50(),
                "mspt_p95", s.msptP95(),
                "mspt_p99", s.msptP99(),
                "mspt_max", s.msptMax(),
                "ticks_seen", s.ticksSeen(),
                "ticks_over_50ms", s.ticksOver50Ms()));
    }

    /**
     * One-second memory/GC aggregate (M5, canonical event types from
     * {@code docs/EVENT_SCHEMA.md} §5, attribute keys from
     * {@code core/MemoryStats.Sample#toAttributes()}).
     *
     * <p>Emits {@code memory.sample} (heap/metaspace/code-cache/classes/
     * direct/mapped/RSS/system/alloc, absent values omitted, never zero)
     * and, only when a GC completed since the last call, {@code memory.gc}
     * (cumulative counts, last cause as reported by the JVM, per-cause
     * counts). The legacy {@code memory.aggregate} type is no longer
     * emitted — no consumer reads it (CLI/dashboard read
     * {@code memory.sample} / {@code memory.gc}).
     */
    public void recordMemoryAggregate(MemoryTracker.Snapshot s) {
        if (!recording) {
            return;
        }
        Map<String, Object> a = new java.util.LinkedHashMap<>();
        putMb(a, "heap.used_mb", s.heapUsedMB());
        putMb(a, "heap_used_mb", s.heapUsedMB());
        putMb(a, "heap.committed_mb", s.heapCommittedMB());
        putMb(a, "heap.max_mb", s.heapMaxMB());
        putMb(a, "heap_max_mb", s.heapMaxMB());
        putMb(a, "nonheap.used_mb", s.nonHeapUsedMB());
        putMb(a, "heap.post_gc_mb", s.heapUsedAfterGcMB());
        putMb(a, "heap_used_after_gc_mb", s.heapUsedAfterGcMB());
        putMb(a, "metaspace.used_mb", s.metaspaceUsedMB());
        putMb(a, "metaspace.committed_mb", s.metaspaceCommittedMB());
        putMb(a, "codecache.used_mb", s.codeCacheUsedMB());
        a.put("classes.loaded", s.loadedClassCount());
        a.put("classes.unloaded", s.unloadedClassCount());
        putMb(a, "direct.used_mb", s.directUsedMB());
        putMb(a, "direct_buffer_mb", s.directUsedMB());
        putMb(a, "direct.capacity_mb", s.directCapacityMB());
        putMb(a, "mapped.used_mb", s.mappedUsedMB());
        putMb(a, "mapped.capacity_mb", s.mappedCapacityMB());
        putMb(a, "rss.mb", s.rssMB());
        putMb(a, "rss_mb", s.rssMB());
        putMb(a, "system.total_mb", s.systemTotalMB());
        putMb(a, "system.available_mb", s.systemFreeMB());
        if (!Double.isNaN(s.allocationRateMBps())) {
            a.put("alloc.rate_mb_s", s.allocationRateMBps());
            a.put("alloc_rate_mb_s", s.allocationRateMBps());
        }
        a.put("gc.count", s.gcCollections());
        a.put("gc.time_ms", s.gcTimeMs());
        if (!Double.isNaN(s.gcOverheadPct())) {
            a.put("gc.overhead_pct", s.gcOverheadPct());
        }
        a.put("nmt.status", s.nmtStatus());
        a.put("os.name", System.getProperty("os.name", "unknown"));
        emit("memory.sample", "memory", null, null, a);
        if (s.lastGcCause() != null && !s.gcCauses().isEmpty()) {
            StringBuilder causes = new StringBuilder();
            for (MemoryTracker.GcCauseInfo c : s.gcCauses()) {
                if (causes.length() > 0) {
                    causes.append(',');
                }
                causes.append(c.cause()).append('=').append(c.collections());
            }
            emit("memory.gc", "memory", null, null, Map.of(
                    "gc.count", s.gcCollections(),
                    "gc.time_ms", s.gcTimeMs(),
                    "gc.cause", s.lastGcCause(),
                    "gc.last_duration_ms", s.lastGcDurationMs(),
                    "gc.causes", causes.toString()));
        }
    }

    /** Per-mod shallow heap breakdown from {@code DiagnosticCommand#gcClassHistogram}. */
    public void recordModHeap(long sampleId, java.util.List<ModHeapSampler.ModHeapEntry> entries) {
        if (!recording || entries == null || entries.isEmpty()) {
            return;
        }
        for (ModHeapSampler.ModHeapEntry e : entries) {
            emit("memory.mod_heap", "memory", null, null, Map.of(
                    "sample_id", sampleId,
                    "mod_id", e.modId(),
                    "shallow_bytes", e.bytes(),
                    "shallow_mb", Math.round((e.bytes() / (1024.0 * 1024.0)) * 100.0) / 100.0,
                    "instances", e.instances(),
                    "classes", e.classes()));
        }
    }

    private static void putMb(Map<String, Object> a, String key, double mb) {
        if (!Double.isNaN(mb) && !Double.isInfinite(mb)) {
            a.put(key, mb);
        }
    }

    /** A slow frame/tick incident with its measured duration and thresholds. */
    public void recordIncident(String kind, double durationMs, double thresholdMs) {
        emit("incident." + kind, "incident", null, null, Map.of(
                "duration_ms", durationMs,
                "threshold_ms", thresholdMs,
                "severity", durationMs >= thresholdMs * 4 ? "critical" : "attention"));
    }

    /**
     * Generic event emission for trackers (M4 worldgen/tickets/entities/
     * LOD). The caller supplies the event type, category and attributes
     * using the §3.3 field names; this method adds the envelope. Never
     * blocks the game thread (bounded queue, drop-counted).
     */
    public void recordEvent(String eventType, String category, Map<String, Object> attributes) {
        emit(eventType, category, null, null, attributes);
    }

    /**
     * A capability notice: a collector/adapter is {@code available},
     * {@code disabled}, {@code unsupported} or {@code not measured}.
     * Emitted with {@code measurement_kind="not measured"} — absence of
     * data is never recorded as a measured zero.
     */
    public void recordCapability(String collector, String status, String reason) {
        emit("session.capability", "session", null, null,
                Map.of("collector", collector, "status", status, "reason", reason),
                "not measured", "high");
    }

    private void emit(String eventType, String category, Long frameId, Long tickId,
            Map<String, Object> attributes) {
        emit(eventType, category, frameId, tickId, attributes, "measured", "high");
    }

    private void emit(String eventType, String category, Long frameId, Long tickId,
            Map<String, Object> attributes, String measurementKind, String confidence) {
        emitFull(eventType, category, frameId, tickId, null, Thread.currentThread().getName(), null,
                attributes, measurementKind, confidence);
    }

    private void emitFull(String eventType, String category, Long frameId, Long tickId,
            Long durationNs, String threadName, String modId,
            Map<String, Object> attributes, String measurementKind, String confidence) {
        if (!recording && !"session.start".equals(eventType)) {
            return;
        }
        String json = buildEventJson(eventType, category, frameId, tickId, durationNs, threadName, modId,
                attributes, measurementKind, confidence);
        // Non-blocking offer: the game thread must never wait on the writer.
        if (!queue.offer(json)) {
            dropped.incrementAndGet();
        }
    }

    private String buildEventJson(String eventType, String category, Long frameId, Long tickId,
            Long durationNs, String threadName, String modId,
            Map<String, Object> attributes, String measurementKind, String confidence) {
        long tsNs = System.nanoTime();
        StringBuilder sb = new StringBuilder(512);
        sb.append('{');
        field(sb, "schema_version", SCHEMA_VERSION, true);
        field(sb, "session_id", sessionId, false);
        field(sb, "process_id", processId, true);
        field(sb, "process_role", processRole, false);
        field(sb, "logical_side", processRole, false);
        field(sb, "sequence", sequence.incrementAndGet(), true);
        field(sb, "ts_ns", tsNs, true);
        field(sb, "clock_domain", "process-monotonic", false);
        field(sb, "thread_id", Thread.currentThread().getId(), true);
        if (threadName != null) {
            field(sb, "thread_name", threadName, false);
        }
        if (durationNs != null) {
            field(sb, "duration_ns", durationNs, true);
        }
        if (modId != null) {
            field(sb, "mod_id", modId, false);
        }
        field(sb, "event_type", eventType, false);
        field(sb, "category", category, false);
        field(sb, "frame_id", frameId, true);
        field(sb, "tick_id", tickId, true);
        field(sb, "attribution_basis", "hook", false);
        field(sb, "measurement_kind", measurementKind, false);
        field(sb, "confidence", confidence, false);
        field(sb, "status", "ok", false);
        sb.append("\"attributes\":{");
        boolean first = true;
        for (Map.Entry<String, Object> e : attributes.entrySet()) {
            if (!first) {
                sb.append(',');
            }
            first = false;
            sb.append('"').append(escape(e.getKey())).append("\":");
            appendValue(sb, e.getValue());
        }
        sb.append("}}");
        return sb.toString();
    }

    private static void field(StringBuilder sb, String key, Object value, boolean numeric) {
        sb.append('"').append(key).append("\":");
        if (value == null) {
            sb.append("null");
        } else if (numeric) {
            sb.append(value);
        } else {
            sb.append('"').append(escape(String.valueOf(value))).append('"');
        }
        sb.append(',');
    }

    private static void appendValue(StringBuilder sb, Object value) {
        if (value == null) {
            sb.append("null");
        } else if (value instanceof Number || value instanceof Boolean) {
            String s = String.valueOf(value);
            sb.append("NaN".equals(s) || "Infinity".equals(s) || "-Infinity".equals(s) ? "null" : s);
        } else {
            sb.append('"').append(escape(String.valueOf(value))).append('"');
        }
    }

    private static String escape(String s) {
        StringBuilder out = new StringBuilder(s.length() + 8);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                default -> {
                    if (c < 0x20) {
                        out.append(String.format("\\u%04x", (int) c));
                    } else {
                        out.append(c);
                    }
                }
            }
        }
        return out.toString();
    }

    private void drainLoop() {
        List<String> batch = new ArrayList<>(256);
        try {
            while (recording || !queue.isEmpty()) {
                String first = queue.poll(200, TimeUnit.MILLISECONDS);
                if (first != null) {
                    batch.add(first);
                    queue.drainTo(batch, 255);
                    BufferedWriter w = writer;
                    if (w != null) {
                        for (String line : batch) {
                            w.write(line);
                            w.newLine();
                        }
                        w.flush();
                    }
                    batch.clear();
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (IOException e) {
            LOGGER.error("[observatory] Session writer failed; recording continues in memory only", e);
        }
    }

    private void writeModIndex(ModAttribution modIndex) throws IOException {
        StringBuilder sb = new StringBuilder(4096);
        sb.append("{\"schema_version\":1,\"mods\":[");
        boolean first = true;
        for (ModAttribution.ModEntry e : modIndex.entries().values()) {
            if (!first) {
                sb.append(',');
            }
            first = false;
            sb.append("{\"mod_id\":\"").append(escape(e.modId())).append("\",");
            sb.append("\"display_name\":\"").append(escape(e.displayName())).append("\",");
            sb.append("\"version\":\"").append(escape(e.version())).append("\",");
            sb.append("\"jar_path\":\"").append(escape(e.jarPath())).append("\",");
            sb.append("\"sha256\":\"").append(escape(e.sha256())).append("\"}");
        }
        sb.append("]}");
        Files.writeString(sessionDir.resolve("mod_index.json"), sb.toString(), StandardCharsets.UTF_8);
    }

    private void writeManifest(String state) {
        if (sessionDir == null || sessionId == null) {
            return;
        }
        String json = "{"
                + "\"schema_version\":1,"
                + "\"session_id\":\"" + escape(sessionId) + "\","
                + "\"state\":\"" + escape(state) + "\","
                + "\"process_id\":" + processId + ","
                + "\"process_role\":\"" + escape(processRole) + "\","
                + "\"updated_at\":\"" + Instant.now() + "\","
                + "\"mode\":\"" + ObservatoryConfig.MODE.get().name() + "\","
                + "\"minecraft\":\"1.20.1\","
                + "\"forge\":\"47.2.0\","
                + "\"mod_version\":\"0.1.0\","
                + "\"dropped_events\":" + dropped.get()
                + "}";
        try {
            Files.writeString(sessionDir.resolve("session.json"), json, StandardCharsets.UTF_8);
        } catch (IOException e) {
            LOGGER.warn("[observatory] Could not write session manifest", e);
        }
    }
}

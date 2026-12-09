package dev.observatory.core;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * Chrome Trace JSON export (Perfetto-compatible, prompt §3.3).
 * Timestamps/durations are converted ns -&gt; us. Complete events (ph "X"),
 * counter events (ph "C") and flow events (ph "b"/"e") are emitted.
 * Output is validated structurally in tests (parseable JSON object with a
 * "traceEvents" array; every event has pid/tid/ts/ph/name).
 */
public final class PerfettoExporter {
    private PerfettoExporter() {}

    public static final class Counter {
        public final String name;
        public final long tsNs;
        public final String argName;
        public final double value;
        public Counter(String name, long tsNs, String argName, double value) {
            this.name = name; this.tsNs = tsNs; this.argName = argName; this.value = value;
        }
    }

    public static String exportJson(List<Event> events, List<Counter> counters) {
        StringBuilder sb = new StringBuilder();
        sb.append("{\"traceEvents\":[");
        boolean first = true;
        for (Event e : events) {
            if (!first) sb.append(',');
            first = false;
            sb.append("{\"name\":\"").append(Event.escape(e.name)).append('"');
            sb.append(",\"cat\":\"").append(Event.escape(e.category)).append('"');
            sb.append(",\"ph\":\"X\"");
            sb.append(",\"ts\":").append(e.tsNs / 1000.0);
            sb.append(",\"dur\":").append(e.durationNs / 1000.0);
            sb.append(",\"pid\":").append(e.processId);
            sb.append(",\"tid\":").append(e.threadId);
            sb.append(",\"args\":{\"event_type\":\"").append(Event.escape(e.eventType)).append('"');
            if (e.modId != null) sb.append(",\"mod_id\":\"").append(Event.escape(e.modId)).append('"');
            if (e.spanId != null) sb.append(",\"span_id\":\"").append(Event.escape(e.spanId)).append('"');
            if (e.frameId != null) sb.append(",\"frame_id\":").append(e.frameId);
            if (e.tickId != null) sb.append(",\"tick_id\":").append(e.tickId);
            sb.append(",\"confidence\":\"").append(Event.escape(e.confidence)).append('"');
            sb.append(",\"status\":\"").append(Event.escape(e.status)).append('"');
            sb.append("}}");
            // Async flow: link parent -> child via correlation id (flow begin/end).
            if (e.correlationId != null && e.parentSpanId != null) {
                sb.append(",{\"name\":\"").append(Event.escape(e.name)).append('"');
                sb.append(",\"cat\":\"").append(Event.escape(e.category)).append('"');
                sb.append(",\"ph\":\"b\"");
                sb.append(",\"ts\":").append(e.tsNs / 1000.0);
                sb.append(",\"pid\":").append(e.processId);
                sb.append(",\"tid\":").append(e.threadId);
                sb.append(",\"id\":\"").append(Event.escape(e.correlationId)).append('"');
                sb.append(",\"args\":{}}");
                sb.append(",{\"name\":\"").append(Event.escape(e.name)).append('"');
                sb.append(",\"cat\":\"").append(Event.escape(e.category)).append('"');
                sb.append(",\"ph\":\"e\"");
                sb.append(",\"ts\":").append((e.tsNs + e.durationNs) / 1000.0);
                sb.append(",\"pid\":").append(e.processId);
                sb.append(",\"tid\":").append(e.threadId);
                sb.append(",\"id\":\"").append(Event.escape(e.correlationId)).append('"');
                sb.append(",\"args\":{}}");
            }
        }
        if (counters != null) {
            for (Counter c : counters) {
                if (!first) sb.append(',');
                first = false;
                sb.append("{\"name\":\"").append(Event.escape(c.name)).append('"');
                sb.append(",\"ph\":\"C\"");
                sb.append(",\"ts\":").append(c.tsNs / 1000.0);
                sb.append(",\"pid\":0,\"tid\":0");
                sb.append(",\"args\":{\"").append(Event.escape(c.argName)).append("\":").append(c.value).append("}}");
            }
        }
        sb.append("]}");
        return sb.toString();
    }

    public static String exportJson(List<Event> events) { return exportJson(events, List.of()); }

    public static void exportToFile(List<Event> events, List<Counter> counters, Path out) throws IOException {
        Files.writeString(out, exportJson(events, counters), StandardCharsets.UTF_8);
    }

    public static void exportToFile(List<Event> events, Path out) throws IOException {
        exportToFile(events, List.of(), out);
    }
}

package dev.observatory.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalLong;

/**
 * M5 retained-size analysis (prompt §4.4) — imported, never invented.
 *
 * <p>Retained size, dominator trees and paths to GC roots can only come
 * from a heap-dump analysis tool (Eclipse MAT, Jifa, or equivalent). This
 * class imports such a report; it never computes retained size from
 * histogram counts. When no report has been imported, every retained-size
 * accessor is empty and the UI must show {@code not measured}.
 *
 * <h2>Import format (minimal JSON, version 1)</h2>
 * <pre>{@code
 * {
 *   "format": "observatory-retained-v1",
 *   "tool": "MAT",
 *   "tool_version": "1.15.0",
 *   "generated_at": "2026-12-09T10:00:00Z",
 *   "heap_dump": "heap-2026-12-09.hprof",
 *   "dominators": [
 *     {"id": 1, "class_name": "com.example.Cache", "shallow_bytes": 48,
 *      "retained_bytes": 1932735284, "retained_instances": 18420,
 *      "gc_root_path": [
 *        {"class_name": "com.example.Main", "field": "cache", "kind": "static"},
 *        {"class_name": "com.example.Cache", "field": "entries", "kind": "field"}
 *      ]}
 *   ]
 * }
 * }</pre>
 * Rules: {@code format} must be exactly {@code observatory-retained-v1};
 * every dominator needs {@code class_name} and {@code retained_bytes};
 * {@code retained_bytes >= shallow_bytes} (when shallow is present);
 * {@code gc_root_path} may be absent (then the path is unknown, not
 * fabricated). Unknown extra fields are ignored. The parser is
 * {@link MiniJson} (stdlib only).
 */
public final class RetainedAnalysis {
    public static final String FORMAT = "observatory-retained-v1";

    public record GcRootFrame(String className, String field, String kind) {}
    public record Dominator(String className, long shallowBytes, long retainedBytes,
                            long retainedInstances, List<GcRootFrame> gcRootPath) {}

    public static final class Report {
        private final String tool;
        private final String toolVersion;
        private final String generatedAt;
        private final String heapDump;
        private final List<Dominator> dominators;

        private Report(String tool, String toolVersion, String generatedAt, String heapDump,
                       List<Dominator> dominators) {
            this.tool = tool;
            this.toolVersion = toolVersion;
            this.generatedAt = generatedAt;
            this.heapDump = heapDump;
            this.dominators = Collections.unmodifiableList(dominators);
        }

        public String tool() { return tool; }
        public String toolVersion() { return toolVersion; }
        public String generatedAt() { return generatedAt; }
        public String heapDump() { return heapDump; }
        public List<Dominator> dominators() { return dominators; }

        /** Retained bytes for a class, or empty when this report has no such dominator. */
        public OptionalLong retainedBytesFor(String className) {
            for (Dominator d : dominators) {
                if (d.className().equals(className)) return OptionalLong.of(d.retainedBytes());
            }
            return OptionalLong.empty();
        }

        /** Dominators with retained bytes >= threshold, largest first. */
        public List<Dominator> suspects(long minRetainedBytes) {
            List<Dominator> out = new ArrayList<>();
            for (Dominator d : dominators) if (d.retainedBytes() >= minRetainedBytes) out.add(d);
            out.sort((a, b) -> Long.compare(b.retainedBytes(), a.retainedBytes()));
            return out;
        }

        /** GC-root path for a class, or empty when unknown/absent in the report. */
        public List<GcRootFrame> gcRootPathFor(String className) {
            for (Dominator d : dominators) {
                if (d.className().equals(className)) return d.gcRootPath();
            }
            return List.of();
        }

        public long totalRetainedBytes() {
            long total = 0;
            for (Dominator d : dominators) total = Math.addExact(total, d.retainedBytes());
            return total;
        }
    }

    /** An empty report: no import has happened; every retained accessor is empty. */
    public static Report empty() {
        return new Report(null, null, null, null, List.of());
    }

    /** Parse and validate a retained report in the format documented above. */
    public static Report parse(String json) {
        Object root = MiniJson.parse(json);
        Map<String, Object> obj = MiniJson.asObject(root, "report");
        String format = MiniJson.optString(obj, "format", null);
        if (!FORMAT.equals(format)) {
            throw new IllegalArgumentException("unsupported retained format: " + format
                    + " (expected " + FORMAT + ")");
        }
        String tool = MiniJson.optString(obj, "tool", null);
        if (tool == null || tool.isBlank()) throw new IllegalArgumentException("tool is required");
        List<Object> doms = MiniJson.asArray(obj.get("dominators"), "dominators");
        List<Dominator> out = new ArrayList<>();
        for (Object raw : doms) {
            Map<String, Object> d = MiniJson.asObject(raw, "dominator");
            String className = MiniJson.optString(d, "class_name", null);
            if (className == null || className.isBlank()) {
                throw new IllegalArgumentException("dominator class_name is required");
            }
            if (!d.containsKey("retained_bytes")) {
                throw new IllegalArgumentException("dominator " + className + " is missing retained_bytes");
            }
            long retained = MiniJson.asLong(d.get("retained_bytes"), "retained_bytes");
            long shallow = MiniJson.optLong(d, "shallow_bytes", 0);
            if (retained < 0 || shallow < 0) {
                throw new IllegalArgumentException("dominator " + className + " has negative sizes");
            }
            if (retained < shallow) {
                throw new IllegalArgumentException("dominator " + className
                        + ": retained_bytes (" + retained + ") < shallow_bytes (" + shallow + ")");
            }
            long instances = MiniJson.optLong(d, "retained_instances", 0);
            List<GcRootFrame> path = new ArrayList<>();
            if (d.containsKey("gc_root_path")) {
                for (Object f : MiniJson.asArray(d.get("gc_root_path"), "gc_root_path")) {
                    Map<String, Object> fm = MiniJson.asObject(f, "gc_root frame");
                    path.add(new GcRootFrame(
                            MiniJson.optString(fm, "class_name", "?"),
                            MiniJson.optString(fm, "field", "?"),
                            MiniJson.optString(fm, "kind", "?")));
                }
            }
            out.add(new Dominator(className, shallow, retained, instances, List.copyOf(path)));
        }
        return new Report(tool, MiniJson.optString(obj, "tool_version", null),
                MiniJson.optString(obj, "generated_at", null),
                MiniJson.optString(obj, "heap_dump", null), out);
    }

    /** Human-readable one-line summary of a dominator for findings/exports. */
    public static String describe(Dominator d) {
        Map<String, String> parts = new LinkedHashMap<>();
        parts.put("class", d.className());
        parts.put("retained_bytes", Long.toString(d.retainedBytes()));
        parts.put("shallow_bytes", Long.toString(d.shallowBytes()));
        parts.put("retained_instances", Long.toString(d.retainedInstances()));
        if (!d.gcRootPath().isEmpty()) {
            StringBuilder path = new StringBuilder();
            for (GcRootFrame f : d.gcRootPath()) {
                if (path.length() > 0) path.append(" -> ");
                path.append(f.className()).append('.').append(f.field());
            }
            parts.put("gc_root_path", path.toString());
        }
        return parts.toString();
    }
}

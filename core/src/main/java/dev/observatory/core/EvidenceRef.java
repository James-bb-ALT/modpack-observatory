package dev.observatory.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Typed, resolvable evidence references for findings (prompt §4.11).
 * Every finding must carry references a reader can follow: event ids,
 * span ids, chunk coordinates, threads, heap paths, log fingerprints,
 * methods. Canonical wire format is {@code kind:value}:
 *
 * <ul>
 *   <li>{@code event:<spanId>} — a concrete event (its span id)</li>
 *   <li>{@code span:<spanId>} — a span (parent/child navigation)</li>
 *   <li>{@code chunk:<dimension>:<x>,<z>} — e.g. {@code chunk:minecraft:overworld:12,-4}</li>
 *   <li>{@code thread:<threadName>} — e.g. {@code thread:Render thread}</li>
 *   <li>{@code heap:<path>} — a path to a GC root, e.g. {@code heap:example.Cache->items}</li>
 *   <li>{@code log:<fingerprint>} — a redacted log fingerprint</li>
 *   <li>{@code method:<class>#<method>} — e.g. {@code method:com.example.Foo#bar}</li>
 *   <li>{@code session:<sessionId>}</li>
 * </ul>
 *
 * Resolution: {@code event:} and {@code span:} refs resolve only when
 * the id exists in the session's known event/span ids. Other kinds are
 * descriptive (a chunk coord or a heap path cannot "resolve" against an
 * id set) and are validated for shape only. A finding whose event refs
 * do not resolve is incomplete evidence — {@link #unresolved} lists
 * them so the UI can show the gap instead of a dead link.
 */
public final class EvidenceRef {
    private EvidenceRef() {}

    public enum Kind { EVENT, SPAN, CHUNK, THREAD, HEAP_PATH, LOG, METHOD, SESSION }

    public record Ref(Kind kind, String value) {
        public Ref {
            if (kind == null) throw new IllegalArgumentException("kind required");
            if (value == null || value.isBlank()) throw new IllegalArgumentException("value required");
            switch (kind) {
                case CHUNK -> {
                    if (value.split(":").length < 3 || !value.contains(",")) {
                        throw new IllegalArgumentException("chunk ref must be dimension:x,z, got '" + value + "'");
                    }
                }
                case METHOD -> {
                    if (!value.contains("#")) {
                        throw new IllegalArgumentException("method ref must be class#method, got '" + value + "'");
                    }
                }
                default -> { }
            }
        }

        @Override
        public String toString() {
            return switch (kind) {
                case HEAP_PATH -> "heap:" + value;
                default -> kind.name().toLowerCase() + ":" + value;
            };
        }
    }

    public static Ref event(String spanId) { return new Ref(Kind.EVENT, spanId); }
    public static Ref span(String spanId) { return new Ref(Kind.SPAN, spanId); }
    public static Ref chunk(String dimension, int x, int z) { return new Ref(Kind.CHUNK, dimension + ":" + x + "," + z); }
    public static Ref thread(String threadName) { return new Ref(Kind.THREAD, threadName); }
    public static Ref heapPath(String path) { return new Ref(Kind.HEAP_PATH, path); }
    public static Ref log(String fingerprint) { return new Ref(Kind.LOG, fingerprint); }
    public static Ref method(String clazz, String method) { return new Ref(Kind.METHOD, clazz + "#" + method); }
    public static Ref session(String sessionId) { return new Ref(Kind.SESSION, sessionId); }

    /** Parse a canonical "kind:value" string; returns null when the string is not a canonical ref. */
    public static Ref parse(String s) {
        if (s == null) return null;
        int colon = s.indexOf(':');
        if (colon <= 0) return null;
        String kindName = s.substring(0, colon);
        String value = s.substring(colon + 1);
        if (value.isBlank()) return null;
        try {
            return switch (kindName) {
                case "event" -> new Ref(Kind.EVENT, value);
                case "span" -> new Ref(Kind.SPAN, value);
                case "chunk" -> new Ref(Kind.CHUNK, value);
                case "thread" -> new Ref(Kind.THREAD, value);
                case "heap" -> new Ref(Kind.HEAP_PATH, value);
                case "log" -> new Ref(Kind.LOG, value);
                case "method" -> new Ref(Kind.METHOD, value);
                case "session" -> new Ref(Kind.SESSION, value);
                default -> null;
            };
        } catch (IllegalArgumentException e) {
            return null; // malformed shape: not a usable ref
        }
    }

    /** All canonical refs carried by a finding's evidenceRefs (non-canonical entries are skipped). */
    public static List<Ref> fromFinding(DiagnosticRules.Finding f) {
        List<Ref> out = new ArrayList<>();
        for (String e : f.evidenceRefs()) {
            Ref r = parse(e);
            if (r != null) out.add(r);
        }
        return out;
    }

    /**
     * Refs in the finding that do not resolve against the session's
     * known event/span ids. Only EVENT and SPAN kinds are checked;
     * descriptive kinds (chunk/thread/heap/log/method/session) are
     * shape-validated by {@link Ref} and never listed here.
     */
    public static List<Ref> unresolved(DiagnosticRules.Finding f, Set<String> knownEventIds, Set<String> knownSpanIds) {
        List<Ref> out = new ArrayList<>();
        Set<String> events = knownEventIds == null ? Set.of() : knownEventIds;
        Set<String> spans = knownSpanIds == null ? Set.of() : knownSpanIds;
        for (Ref r : fromFinding(f)) {
            if (r.kind() == Kind.EVENT && !events.contains(r.value())) out.add(r);
            if (r.kind() == Kind.SPAN && !spans.contains(r.value())) out.add(r);
        }
        return out;
    }
}

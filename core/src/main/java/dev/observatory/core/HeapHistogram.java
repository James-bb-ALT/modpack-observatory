package dev.observatory.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * M5 heap histogram (prompt §4.4): classes / instances / shallow bytes.
 *
 * <p>Retained size is NEVER derived here: a histogram only has shallow
 * sizes. Retained size comes exclusively from a {@link RetainedAnalysis}
 * import (MAT/Jifa dominator report). Any code that reports "retained"
 * from histogram counts alone is wrong by construction.
 *
 * <p>Cardinality is bounded: only the top {@code maxClasses} entries are
 * kept individually; the rest fold into {@code __other__} and are counted
 * in {@link Histogram#otherClasses()}.
 */
public final class HeapHistogram {
    public static final int DEFAULT_MAX_CLASSES = 512;
    public static final String OTHER = "__other__";

    public record Entry(String className, long instances, long shallowBytes) {
        public Entry {
            if (className == null || className.isBlank()) throw new IllegalArgumentException("className required");
            if (instances < 0 || shallowBytes < 0) throw new IllegalArgumentException("counts must be >= 0");
        }
    }

    public record DiffEntry(String className, long deltaInstances, long deltaBytes,
                            long baselineInstances, long currentInstances) {}

    public static final class Histogram {
        private final Map<String, Entry> entries; // insertion order = rank order
        private final int otherClasses;
        private final long totalInstances;
        private final long totalBytes;
        private final long malformedLines;

        private Histogram(Map<String, Entry> entries, int otherClasses,
                          long totalInstances, long totalBytes, long malformedLines) {
            this.entries = Collections.unmodifiableMap(entries);
            this.otherClasses = otherClasses;
            this.totalInstances = totalInstances;
            this.totalBytes = totalBytes;
            this.malformedLines = malformedLines;
        }

        public Map<String, Entry> entries() { return entries; }
        public int otherClasses() { return otherClasses; }
        public long totalInstances() { return totalInstances; }
        public long totalBytes() { return totalBytes; }
        public long malformedLines() { return malformedLines; }

        /** Top-N entries by shallow bytes (already rank-ordered). */
        public List<Entry> topByBytes(int n) {
            List<Entry> all = new ArrayList<>(entries.values());
            return all.subList(0, Math.min(n, all.size()));
        }

        /** Diff against a baseline: per-class delta, sorted by delta bytes desc. */
        public List<DiffEntry> diff(Histogram baseline) {
            Map<String, DiffEntry> out = new LinkedHashMap<>();
            for (Entry e : entries.values()) {
                Entry b = baseline.entries.get(e.className());
                long bi = b == null ? 0 : b.instances();
                out.put(e.className(), new DiffEntry(e.className(), e.instances() - bi,
                        e.shallowBytes() - (b == null ? 0 : b.shallowBytes()), bi, e.instances()));
            }
            for (Entry b : baseline.entries.values()) {
                if (!entries.containsKey(b.className())) {
                    out.put(b.className(), new DiffEntry(b.className(), -b.instances(), -b.shallowBytes(),
                            b.instances(), 0));
                }
            }
            List<DiffEntry> list = new ArrayList<>(out.values());
            list.sort((x, y) -> Long.compare(y.deltaBytes(), x.deltaBytes()));
            return list;
        }

        /** Classes whose shallow bytes grew by at least {@code minDeltaBytes} vs baseline. */
        public List<DiffEntry> topGrowers(Histogram baseline, long minDeltaBytes) {
            List<DiffEntry> growers = new ArrayList<>();
            for (DiffEntry d : diff(baseline)) if (d.deltaBytes() >= minDeltaBytes) growers.add(d);
            return growers;
        }
    }

    /** Build from raw entries (unsorted input is ranked by shallow bytes desc, then folded). */
    public static Histogram of(List<Entry> entries, int maxClasses) {
        if (entries == null) throw new IllegalArgumentException("entries must not be null");
        if (maxClasses < 1) throw new IllegalArgumentException("maxClasses must be >= 1");
        List<Entry> sorted = new ArrayList<>(entries);
        sorted.sort((a, b) -> {
            int c = Long.compare(b.shallowBytes(), a.shallowBytes());
            return c != 0 ? c : a.className().compareTo(b.className());
        });
        Map<String, Entry> kept = new LinkedHashMap<>();
        long otherInstances = 0, otherBytes = 0;
        int otherCount = 0;
        long totalInstances = 0, totalBytes = 0;
        for (Entry e : sorted) {
            totalInstances += e.instances();
            totalBytes += e.shallowBytes();
            if (kept.size() < maxClasses) kept.put(e.className(), e);
            else { otherInstances += e.instances(); otherBytes += e.shallowBytes(); otherCount++; }
        }
        if (otherCount > 0) kept.put(OTHER, new Entry(OTHER, otherInstances, otherBytes));
        return new Histogram(kept, otherCount, totalInstances, totalBytes, 0);
    }

    public static Histogram of(List<Entry> entries) { return of(entries, DEFAULT_MAX_CLASSES); }

    /**
     * Parse {@code jcmd <pid> GC.class_histogram} output. Real format:
     * <pre>
     *  num     #instances         #bytes  class name (module)
     * -------------------------------------------------------
     *    1:        123456      123456789  java.lang.String
     *    2:          2345        1234567  [B (java.base@17.0.1)
     * Total        1234567      123456789
     * </pre>
     * Header/separator/total lines are skipped. Malformed data lines are
     * counted in {@link Histogram#malformedLines()} and skipped, never fatal.
     * The "(module)" suffix is stripped; array class names like {@code [B}
     * are kept verbatim.
     */
    public static Histogram parseJcmdHistogram(String text) {
        return parseJcmdHistogram(text, DEFAULT_MAX_CLASSES);
    }

    public static Histogram parseJcmdHistogram(String text, int maxClasses) {
        if (text == null) throw new IllegalArgumentException("text must not be null");
        List<Entry> entries = new ArrayList<>();
        long malformed = 0;
        for (String raw : text.split("\n")) {
            String line = raw.trim();
            if (line.isEmpty() || line.startsWith("num") || line.startsWith("---") || line.startsWith("Total")) continue;
            // "1:  123  456  java.lang.String" or "1: 123 456 [B (java.base@17)"
            String[] parts = line.split("\\s+", 4);
            if (parts.length < 4 || !parts[0].endsWith(":")) { malformed++; continue; }
            try {
                long instances = Long.parseLong(parts[1]);
                long bytes = Long.parseLong(parts[2]);
                String cls = parts[3].trim();
                int paren = cls.indexOf(" (");
                if (paren > 0) cls = cls.substring(0, paren);
                if (cls.isEmpty()) { malformed++; continue; }
                entries.add(new Entry(cls, instances, bytes));
            } catch (NumberFormatException e) {
                malformed++;
            }
        }
        Histogram h = of(entries, maxClasses);
        return new Histogram(h.entries, h.otherClasses, h.totalInstances, h.totalBytes, malformed);
    }

    /**
     * Parse a simple CSV histogram: {@code class,instances,bytes} per line,
     * optional header line starting with "class". Malformed lines counted
     * and skipped, as in the jcmd parser.
     */
    public static Histogram parseCsvHistogram(String text) {
        return parseCsvHistogram(text, DEFAULT_MAX_CLASSES);
    }

    public static Histogram parseCsvHistogram(String text, int maxClasses) {
        if (text == null) throw new IllegalArgumentException("text must not be null");
        List<Entry> entries = new ArrayList<>();
        long malformed = 0;
        for (String raw : text.split("\n")) {
            String line = raw.trim();
            if (line.isEmpty() || line.startsWith("class,")) continue;
            String[] parts = line.split(",", -1);
            if (parts.length != 3) { malformed++; continue; }
            try {
                entries.add(new Entry(parts[0].trim(),
                        Long.parseLong(parts[1].trim()), Long.parseLong(parts[2].trim())));
            } catch (IllegalArgumentException e) {
                malformed++;
            }
        }
        Histogram h = of(entries, maxClasses);
        return new Histogram(h.entries, h.otherClasses, h.totalInstances, h.totalBytes, malformed);
    }
}

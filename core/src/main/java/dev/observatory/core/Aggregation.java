package dev.observatory.core;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Per-mod / per-thread / per-category aggregation of self vs inclusive time.
 *
 * Self time = inclusive time minus the inclusive time of direct children.
 * Callers supply inclusive time and the sum of direct children's inclusive
 * time; {@link #addSpan} derives self time. This keeps the core honest:
 * it never invents a child breakdown it was not given.
 *
 * Parallel spans are NEVER summed as sequential time: {@link Stats#coveragePct}
 * is computed against the sum of self time across keys (the observed work),
 * not against wall-clock window time. A {@link #wallWindowNs} may be recorded
 * for reference, and {@link Stats#parallelismFactor} (= total self / wall
 * window, when a window is set) makes oversubscription visible instead of
 * hiding it as a &gt;100% "coverage". See prompt §3.3: "Não some intervalos
 * concorrentes como tempo sequencial".
 */
public final class Aggregation {
    public static final class Stats {
        public long calls;
        public long samples;
        public long selfNs;
        public long inclusiveNs;
        public double coveragePct; // share of total self time across all keys in this dimension

        public double selfMs() { return selfNs / 1_000_000.0; }
        public double inclusiveMs() { return inclusiveNs / 1_000_000.0; }
        public double avgSelfMs() { return calls == 0 ? 0 : selfMs() / calls; }
    }

    private final Map<String, Stats> byMod = new ConcurrentHashMap<>();
    private final Map<String, Stats> byThread = new ConcurrentHashMap<>();
    private final Map<String, Stats> byCategory = new ConcurrentHashMap<>();
    private volatile long wallWindowNs = -1; // -1 = unset

    public void setWallWindowNs(long wallWindowNs) {
        if (wallWindowNs < 0) throw new IllegalArgumentException("wallWindowNs must be >= 0");
        this.wallWindowNs = wallWindowNs;
    }

    public long wallWindowNs() { return wallWindowNs; }

    /**
     * Adds one span. {@code childInclusiveNs} is the sum of direct children's
     * inclusive time (0 if leaf / unknown). Self = inclusive - children,
     * clamped at 0 (children must never exceed parent; a negative result
     * indicates bad input and is clamped + counted via the returned flag —
     * callers should treat repeated clamping as a data-quality signal).
     */
    public boolean addSpan(String modId, String threadName, String category,
                           long inclusiveNs, long childInclusiveNs) {
        if (inclusiveNs < 0 || childInclusiveNs < 0) throw new IllegalArgumentException("times must be >= 0");
        boolean clamped = childInclusiveNs > inclusiveNs;
        long selfNs = Math.max(0, inclusiveNs - childInclusiveNs);
        String mod = modId == null ? "unknown" : modId;
        addTo(byMod, mod, selfNs, inclusiveNs);
        addTo(byThread, threadName == null ? "unknown" : threadName, selfNs, inclusiveNs);
        addTo(byCategory, category == null ? "unknown" : category, selfNs, inclusiveNs);
        return clamped;
    }

    /** Adds a sampled observation (no span): counts as a sample, not a call. */
    public void addSample(String modId, String threadName, String category, long selfNs) {
        if (selfNs < 0) throw new IllegalArgumentException("selfNs must be >= 0");
        String mod = modId == null ? "unknown" : modId;
        Stats m = byMod.computeIfAbsent(mod, k -> new Stats());
        synchronized (m) { m.samples++; m.selfNs += selfNs; }
        Stats t = byThread.computeIfAbsent(threadName == null ? "unknown" : threadName, k -> new Stats());
        synchronized (t) { t.samples++; t.selfNs += selfNs; }
        Stats c = byCategory.computeIfAbsent(category == null ? "unknown" : category, k -> new Stats());
        synchronized (c) { c.samples++; c.selfNs += selfNs; }
    }

    private static void addTo(Map<String, Stats> map, String key, long selfNs, long inclusiveNs) {
        Stats s = map.computeIfAbsent(key, k -> new Stats());
        synchronized (s) { s.calls++; s.selfNs += selfNs; s.inclusiveNs += inclusiveNs; }
    }

    private static Map<String, Stats> snapshotWithCoverage(Map<String, Stats> map) {
        long totalSelf = 0;
        for (Stats s : map.values()) { synchronized (s) { totalSelf += s.selfNs; } }
        Map<String, Stats> out = new HashMap<>();
        for (Map.Entry<String, Stats> e : map.entrySet()) {
            Stats copy = new Stats();
            synchronized (e.getValue()) {
                copy.calls = e.getValue().calls;
                copy.samples = e.getValue().samples;
                copy.selfNs = e.getValue().selfNs;
                copy.inclusiveNs = e.getValue().inclusiveNs;
            }
            copy.coveragePct = totalSelf == 0 ? 0 : 100.0 * copy.selfNs / totalSelf;
            out.put(e.getKey(), copy);
        }
        return Collections.unmodifiableMap(out);
    }

    public Map<String, Stats> byMod() { return snapshotWithCoverage(byMod); }
    public Map<String, Stats> byThread() { return snapshotWithCoverage(byThread); }
    public Map<String, Stats> byCategory() { return snapshotWithCoverage(byCategory); }

    /** Total self time across all mods (observed work, not wall time). */
    public long totalSelfNs() {
        long t = 0;
        for (Stats s : byMod.values()) { synchronized (s) { t += s.selfNs; } }
        return t;
    }

    /**
     * Parallelism factor = total self time / wall window. &gt;1 means parallel
     * spans overlapped (expected with worker pools); it is reported, never
     * folded into a per-mod percentage. -1 when no window was set.
     */
    public double parallelismFactor() {
        if (wallWindowNs <= 0) return -1;
        return (double) totalSelfNs() / wallWindowNs;
    }

    public void reset() {
        byMod.clear(); byThread.clear(); byCategory.clear(); wallWindowNs = -1;
    }
}

package dev.observatory.core;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * M5 GPU metrics (prompt §4.2, §4.1): OpenGL timer queries, render-pass
 * breakdown, hardware sensors.
 *
 * <p>Hard rules enforced by this model:
 * <ul>
 *   <li>Timer-query results are NEVER read blocking and NEVER in the same
 *       frame: a query completes only after {@code resultDelayFrames}
 *       frames. Reading early returns empty. No {@code glFinish()}.</li>
 *   <li>CPU submit time and GPU duration are kept separate. They run in
 *       parallel; they are never summed as a wall-clock decomposition.</li>
 *   <li>CPU time is never used as a proxy for GPU time.</li>
 *   <li>Sensor values that are not available are {@code null} (not 0, not
 *       guessed). NVML is optional; on Windows WDDM per-process VRAM is
 *       generally not available — the sensor records that honestly.</li>
 *   <li>VRAM "used" is global device memory unless the source proves it is
 *       the process's own; the two are never conflated.</li>
 * </ul>
 */
public final class GpuMetrics {

    /** Render passes from §4.1 (plus waits / FPS limiter, which are not GPU work). */
    public enum RenderPass {
        TERRAIN, CULLING, CHUNK_REBUILD, BATCHING, UPLOAD,
        OPAQUE, CUTOUT, TRANSLUCENT, SKY, CLOUDS,
        ENTITIES, BLOCK_ENTITIES, ANIMATIONS, PARTICLES,
        DYNAMIC_LIGHTS, SHADOWS, POST_PROCESSING, SHADER_COMPILATION,
        TEXTURES_ATLAS, GUI_HUD, SWAP_PRESENT, FPS_LIMITER, WAITS
    }

    /** Per-pass counters. GPU duration is null when no timer query covered the pass. */
    public record PassStats(RenderPass pass, Double cpuMs, Double gpuMs,
                            Long rendered, Long candidates, Long culled,
                            Long drawCalls, Long triangles, Long vertices,
                            Long uploadBytes, Long rebuilds,
                            Map<String, Long> rebuildReasons) {}

    /** One frame's CPU-vs-GPU view. gpuMs is null when no query covered the frame. */
    public record FrameGpu(long frameId, double cpuSubmitMs, Double gpuMs,
                           MeasurementKind gpuKind, int timerQueriesUsed, int timerQueriesDropped) {}

    // ---- timer query pool ----

    /** One in-flight timer query. resultNs is null until available. */
    public record TimerQuery(int id, long frameId, long issuedFrame, Long resultNs) {}

    public static final class TimerQueryPool {
        private final int capacity;
        private final int resultDelayFrames;
        private final Map<Integer, TimerQuery> inflight = new LinkedHashMap<>();
        private int nextId = 1;
        private long dropped = 0;
        private long completed = 0;

        public TimerQueryPool(int capacity, int resultDelayFrames) {
            if (capacity < 1) throw new IllegalArgumentException("capacity must be >= 1");
            if (resultDelayFrames < 0) throw new IllegalArgumentException("resultDelayFrames must be >= 0");
            this.capacity = capacity;
            this.resultDelayFrames = resultDelayFrames;
        }

        public int capacity() { return capacity; }
        public int resultDelayFrames() { return resultDelayFrames; }
        public synchronized long dropped() { return dropped; }
        public synchronized long completed() { return completed; }
        public synchronized int inflightCount() { return inflight.size(); }

        /** Begin a query for a frame. Empty when the pool is full (dropped, counted). */
        public synchronized java.util.Optional<TimerQuery> begin(long frameId) {
            if (inflight.size() >= capacity) { dropped++; return java.util.Optional.empty(); }
            TimerQuery q = new TimerQuery(nextId++, frameId, frameId, null);
            inflight.put(q.id(), q);
            return java.util.Optional.of(q);
        }

        /**
         * Complete a query with its measured duration. The result only
         * becomes visible once {@code currentFrame >= issuedFrame + delay}.
         * Completing an unknown id returns false (e.g. after context teardown).
         */
        public synchronized boolean complete(int id, long resultNs, long currentFrame) {
            TimerQuery q = inflight.get(id);
            if (q == null) return false;
            if (currentFrame < q.issuedFrame() + resultDelayFrames) return false; // not yet available
            inflight.remove(id);
            completed++;
            return true;
        }

        /** Results available at currentFrame (ids whose delay has elapsed). */
        public synchronized List<TimerQuery> available(long currentFrame) {
            List<TimerQuery> out = new ArrayList<>();
            for (TimerQuery q : inflight.values()) {
                if (currentFrame >= q.issuedFrame() + resultDelayFrames) out.add(q);
            }
            return out;
        }

        /** Context teardown: invalidate every in-flight query (they will never complete). */
        public synchronized List<TimerQuery> destroyContext() {
            List<TimerQuery> dead = new ArrayList<>(inflight.values());
            dropped += dead.size();
            inflight.clear();
            return dead;
        }

        /** Backlog: in-flight queries older than {@code maxAgeFrames} frames. */
        public synchronized int backlog(long currentFrame, int maxAgeFrames) {
            int n = 0;
            for (TimerQuery q : inflight.values()) {
                if (currentFrame - q.issuedFrame() > maxAgeFrames) n++;
            }
            return n;
        }
    }

    // ---- render pass aggregation ----

    public static final class RenderPassAggregation {
        private final Map<RenderPass, List<PassStats>> samples = new LinkedHashMap<>();

        public synchronized void add(PassStats s) {
            samples.computeIfAbsent(s.pass(), k -> new ArrayList<>()).add(s);
        }

        /** Mean CPU ms for a pass, NaN when no samples. */
        public synchronized double meanCpuMs(RenderPass pass) {
            List<PassStats> list = samples.get(pass);
            if (list == null || list.isEmpty()) return Double.NaN;
            double sum = 0; int n = 0;
            for (PassStats s : list) if (s.cpuMs() != null) { sum += s.cpuMs(); n++; }
            return n == 0 ? Double.NaN : sum / n;
        }

        /** Mean GPU ms for a pass, NaN when no timer-query coverage (never falls back to CPU). */
        public synchronized double meanGpuMs(RenderPass pass) {
            List<PassStats> list = samples.get(pass);
            if (list == null || list.isEmpty()) return Double.NaN;
            double sum = 0; int n = 0;
            for (PassStats s : list) if (s.gpuMs() != null) { sum += s.gpuMs(); n++; }
            return n == 0 ? Double.NaN : sum / n;
        }

        /** Fraction of samples with GPU coverage (0..1); NaN when no samples at all. */
        public synchronized double gpuCoverage(RenderPass pass) {
            List<PassStats> list = samples.get(pass);
            if (list == null || list.isEmpty()) return Double.NaN;
            int covered = 0;
            for (PassStats s : list) if (s.gpuMs() != null) covered++;
            return (double) covered / list.size();
        }

        public synchronized long totalDrawCalls(RenderPass pass) {
            List<PassStats> list = samples.get(pass);
            if (list == null) return 0;
            long total = 0;
            for (PassStats s : list) if (s.drawCalls() != null) total += s.drawCalls();
            return total;
        }

        public synchronized long totalUploadBytes(RenderPass pass) {
            List<PassStats> list = samples.get(pass);
            if (list == null) return 0;
            long total = 0;
            for (PassStats s : list) if (s.uploadBytes() != null) total += s.uploadBytes();
            return total;
        }
    }

    // ---- hardware sensors ----

    /** Hardware sensor snapshot. Every value is nullable = not available on this platform/API. */
    public record Sensors(
            Double gpuUtilPct, Double clockMHz, Double tempC, Double powerW,
            Long vramUsedMB, Long vramTotalMB, Long processMemoryMB,
            Double pcieUtilPct, String source, String vramScope) {
        /** Metrics that actually have a value in this snapshot. */
        public List<String> availableMetrics() {
            List<String> out = new ArrayList<>();
            if (gpuUtilPct != null) out.add("gpu.util_pct");
            if (clockMHz != null) out.add("gpu.clock_mhz");
            if (tempC != null) out.add("gpu.temp_c");
            if (powerW != null) out.add("gpu.power_w");
            if (vramUsedMB != null) out.add("vram.used_mb");
            if (vramTotalMB != null) out.add("vram.total_mb");
            if (processMemoryMB != null) out.add("process.memory_mb");
            if (pcieUtilPct != null) out.add("pcie.util_pct");
            return out;
        }
    }

    /** A sensor snapshot with nothing available (e.g. headless server, no NVML, no GL). */
    public static Sensors unavailable(String source) {
        return new Sensors(null, null, null, null, null, null, null, null, source, null);
    }

    /**
     * GPU-bottleneck evidence check (prompt §4.11 GPU_BOTTLENECK): a GPU
     * bottleneck needs timer-query GPU time on the critical path, not GPU
     * utilisation alone. Returns true only when gpuMs is present, the GPU
     * is busy for most of the frame, and CPU submit is well below the frame
     * budget (so the CPU is not the limiter). Otherwise false — inconclusive,
     * not "CPU bottleneck".
     */
    public static boolean gpuBottleneckEvidence(FrameGpu frame, double frameBudgetMs) {
        if (frame.gpuMs() == null || frame.gpuKind() != MeasurementKind.MEASURED) return false;
        if (frameBudgetMs <= 0) return false;
        return frame.gpuMs() > frameBudgetMs * 0.8 && frame.cpuSubmitMs() < frameBudgetMs * 0.5;
    }
}

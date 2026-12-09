package dev.observatory.forge.client;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL33;
import org.lwjgl.opengl.KHRDebug;

import com.mojang.blaze3d.systems.RenderSystem;

import net.minecraft.client.Minecraft;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;

/**
 * OpenGL timer queries (M5, prompt §4.2). Client-only.
 *
 * <p>Measures <b>GPU</b> time for the level render (from
 * {@code RenderLevelStageEvent.AFTER_SKY} to {@code AFTER_LEVEL}) with
 * {@code GL_TIME_ELAPSED} queries — never {@code glFinish()}, never a
 * blocking read per frame, never a CPU call as a GPU proxy. Results are
 * read with {@code GL_QUERY_RESULT_AVAILABLE} (non-blocking) at least one
 * frame after the query ends, so the read never stalls the render thread.
 * CPU submit time and GPU time are reported separately and are never
 * summed as a wall-clock decomposition — the GPU works in parallel with
 * the CPU.
 *
 * <p>Pool: a bounded ring of query ids (default 8, configurable). When
 * the pool is full the frame is skipped and counted as dropped — a
 * dropped query is a measurement gap, never a zero. Context teardown
 * (level becoming null after having been non-null, or an explicit
 * cleanup) deletes all query ids and re-initialises lazily on the next
 * frame.
 *
 * <p>Symbols verified against LWJGL 3.3.1 (the version shipped with
 * Minecraft 1.20.1, per {@code v1.20.1.json}): {@code GL15.glGenQueries /
 * glDeleteQueries / glBeginQuery / glEndQuery / glGetQueryObjecti},
 * {@code GL33.GL_TIME_ELAPSED / GL_TIMESTAMP / glGetQueryObjectui64},
 * {@code GL.getCapabilities().OpenGL33}, {@code KHRDebug.glPushDebugGroup /
 * glPopDebugGroup} (optional labels, off by default). Timer queries need
 * an OpenGL 3.3 context; if {@code OpenGL33} is false the collector
 * reports {@code unsupported} and measures nothing.
 */
public final class GpuTimerQueries {
    private static final Logger LOGGER = LogManager.getLogger();

    /** Minimal GL surface so the pool state machine is unit-testable without a GL context. */
    public interface GlOps {
        int[] genQueries(int n);

        void deleteQueries(int[] ids);

        void beginQuery(int target, int id);

        void endQuery(int target);

        boolean queryAvailable(int id);

        long queryResult(int id);

        void pushDebugGroup(String label);

        void popDebugGroup();
    }

    /** Production GL calls (LWJGL 3.3.1, verified symbols only). */
    public static final class RealGlOps implements GlOps {
        private final boolean debugLabels;

        public RealGlOps(boolean debugLabels) {
            this.debugLabels = debugLabels;
        }

        @Override
        public int[] genQueries(int n) {
            int[] ids = new int[n];
            for (int i = 0; i < n; i++) {
                ids[i] = GL15.glGenQueries();
            }
            return ids;
        }

        @Override
        public void deleteQueries(int[] ids) {
            for (int id : ids) {
                GL15.glDeleteQueries(id);
            }
        }

        @Override
        public void beginQuery(int target, int id) {
            GL15.glBeginQuery(target, id);
        }

        @Override
        public void endQuery(int target) {
            GL15.glEndQuery(target);
        }

        @Override
        public boolean queryAvailable(int id) {
            return GL15.glGetQueryObjecti(id, GL15.GL_QUERY_RESULT_AVAILABLE) != 0;
        }

        @Override
        public long queryResult(int id) {
            return GL33.glGetQueryObjectui64(id, GL15.GL_QUERY_RESULT);
        }

        @Override
        public void pushDebugGroup(String label) {
            if (!debugLabels) {
                return;
            }
            try {
                if (GL.getCapabilities() != null && GL.getCapabilities().GL_KHR_debug) {
                    KHRDebug.glPushDebugGroup(KHRDebug.GL_DEBUG_SOURCE_APPLICATION, 0, label);
                }
            } catch (RuntimeException e) {
                LOGGER.debug("[observatory] KHR_debug push failed", e);
            }
        }

        @Override
        public void popDebugGroup() {
            if (!debugLabels) {
                return;
            }
            try {
                if (GL.getCapabilities() != null && GL.getCapabilities().GL_KHR_debug) {
                    KHRDebug.glPopDebugGroup();
                }
            } catch (RuntimeException e) {
                LOGGER.debug("[observatory] KHR_debug pop failed", e);
            }
        }
    }

    /** One completed GPU measurement: elapsed nanoseconds for one frame's level render. */
    public record GpuSample(long frameIndex, String label, long gpuNs) {
    }

    /**
     * Bounded timer-query pool. Pure state machine over {@link GlOps} —
     * unit-tested with a fake. A slot is only polled once at least one
     * frame has passed since it ended, so availability checks almost never
     * find a pending query.
     */
    public static final class TimerPool {
        private static final int TIME_ELAPSED = 0x88BF; // GL_TIME_ELAPSED (GL33, verified)

        private final GlOps gl;
        private final int capacity;
        private final int[] ids;
        private final long[] beginFrame;
        private final String[] labels;
        private final boolean[] inFlight;
        private final boolean[] ended;
        private int nextSlot = 0;
        private int activeSlot = -1;
        private long created = 0;
        private long dropped = 0;

        public TimerPool(GlOps gl, int capacity) {
            if (capacity < 1) {
                throw new IllegalArgumentException("timer query pool capacity must be >= 1");
            }
            this.gl = gl;
            this.capacity = capacity;
            this.ids = gl.genQueries(capacity);
            this.beginFrame = new long[capacity];
            this.labels = new String[capacity];
            this.inFlight = new boolean[capacity];
            this.ended = new boolean[capacity];
            created = capacity;
        }

        /** Begin a timed span on the next free slot. False = pool full, frame skipped and counted. */
        public synchronized boolean begin(String label, long frameIndex) {
            if (activeSlot >= 0) {
                dropped++;
                return false;
            }
            for (int i = 0; i < capacity; i++) {
                int slot = (nextSlot + i) % capacity;
                if (!inFlight[slot]) {
                    gl.pushDebugGroup(label);
                    gl.beginQuery(TIME_ELAPSED, ids[slot]);
                    inFlight[slot] = true;
                    ended[slot] = false;
                    beginFrame[slot] = frameIndex;
                    labels[slot] = label;
                    activeSlot = slot;
                    nextSlot = (slot + 1) % capacity;
                    return true;
                }
            }
            dropped++;
            return false;
        }

        /** End the active timed span. */
        public synchronized void end() {
            if (activeSlot < 0) {
                return;
            }
            gl.endQuery(TIME_ELAPSED);
            gl.popDebugGroup();
            ended[activeSlot] = true;
            activeSlot = -1;
        }

        /** Collect results for ended slots at least one frame old. Non-blocking. */
        public synchronized List<GpuSample> poll(long frameIndex) {
            List<GpuSample> out = new ArrayList<>();
            for (int slot = 0; slot < capacity; slot++) {
                if (!inFlight[slot] || !ended[slot] || beginFrame[slot] >= frameIndex) {
                    continue;
                }
                if (!gl.queryAvailable(ids[slot])) {
                    continue;
                }
                long ns = gl.queryResult(ids[slot]);
                out.add(new GpuSample(beginFrame[slot], labels[slot], ns));
                inFlight[slot] = false;
                ended[slot] = false;
                labels[slot] = null;
            }
            return out;
        }

        /** Backlog: ended slots still waiting for a result. */
        public synchronized int backlog() {
            int n = 0;
            for (int slot = 0; slot < capacity; slot++) {
                if (inFlight[slot] && ended[slot]) {
                    n++;
                }
            }
            return n;
        }

        public synchronized void cleanup() {
            if (activeSlot >= 0) {
                try {
                    gl.endQuery(TIME_ELAPSED);
                } catch (RuntimeException ignored) {
                    // Best effort on teardown.
                }
                activeSlot = -1;
            }
            gl.deleteQueries(ids.clone());
            for (int i = 0; i < capacity; i++) {
                inFlight[i] = false;
                ended[i] = false;
            }
        }

        public long created() {
            return created;
        }

        public long dropped() {
            return dropped;
        }
    }

    public record Snapshot(
            boolean supported,
            String supportedReason,
            double lastGpuMs,
            double gpuP50Ms,
            double gpuP95Ms,
            double gpuMaxMs,
            long samplesSeen,
            int backlog,
            long dropped,
            long queriesCreated) {
    }

    private static final int RECENT_SAMPLES = 120;

    private final int poolSize;
    private final boolean debugLabels;
    private TimerPool pool = null;
    private boolean supported = false;
    private String supportedReason = "not initialised yet";
    private final Deque<GpuSample> recent = new ArrayDeque<>();
    private final Deque<GpuSample> unemitted = new ArrayDeque<>();
    private long frameIndex = 0;
    private long samplesSeen = 0;
    private boolean hadLevel = false;

    public GpuTimerQueries(int poolSize, boolean debugLabels) {
        this.poolSize = poolSize;
        this.debugLabels = debugLabels;
    }

    /** Lazy initialisation on the render thread; reports unsupported when the context cannot do timer queries. */
    private synchronized boolean ensurePool() {
        if (pool != null) {
            return true;
        }
        if (!RenderSystem.isOnRenderThread()) {
            supportedReason = "not measured: not on the render thread";
            return false;
        }
        try {
            var caps = GL.getCapabilities();
            if (caps == null) {
                supported = false;
                supportedReason = "unsupported: no GL capabilities (no GL context)";
                return false;
            }
            if (!caps.OpenGL33) {
                supported = false;
                supportedReason = "unsupported: OpenGL 3.3 required for GL_TIME_ELAPSED, context reports OpenGL33=false";
                return false;
            }
            pool = new TimerPool(new RealGlOps(debugLabels), poolSize);
            supported = true;
            supportedReason = "measured";
            LOGGER.info("[observatory] GPU timer queries initialised (pool={}, GL 3.3)", poolSize);
            return true;
        } catch (RuntimeException e) {
            supported = false;
            supportedReason = "unsupported: timer query init failed (" + e.getClass().getSimpleName() + ")";
            LOGGER.warn("[observatory] GPU timer query init failed; GPU time not measured", e);
            return false;
        }
    }

    @SubscribeEvent
    public void onRenderLevelStage(RenderLevelStageEvent event) {
        if (event.getStage() == RenderLevelStageEvent.Stage.AFTER_SKY) {
            if (ensurePool() && pool != null) {
                pool.begin("level_render", frameIndex);
            }
        } else if (event.getStage() == RenderLevelStageEvent.Stage.AFTER_LEVEL) {
            if (pool != null) {
                pool.end();
            }
            frameIndex++;
        }
    }

    /** 1 Hz poll on the client tick: collect delayed results, detect context teardown. */
    @SubscribeEvent
    public void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        boolean hasLevel = mc != null && mc.level != null;
        if (!hasLevel && hadLevel) {
            cleanup();
        }
        hadLevel = hasLevel;
        if (pool == null || !hasLevel) {
            return;
        }
        List<GpuSample> done = pool.poll(frameIndex);
        synchronized (this) {
            for (GpuSample s : done) {
                recent.addLast(s);
                unemitted.addLast(s);
                if (recent.size() > RECENT_SAMPLES) {
                    recent.removeFirst();
                }
                samplesSeen++;
            }
        }
    }

    /** Delete all query ids (context teardown). The pool re-initialises lazily on the next frame. */
    public synchronized void cleanup() {
        if (pool != null) {
            try {
                pool.cleanup();
            } catch (RuntimeException e) {
                LOGGER.debug("[observatory] GPU timer query cleanup failed", e);
            }
            pool = null;
        }
    }

    public synchronized Snapshot snapshot() {
        if (recent.isEmpty()) {
            return new Snapshot(supported, supportedReason, Double.NaN, Double.NaN, Double.NaN,
                    Double.NaN, samplesSeen, pool == null ? 0 : pool.backlog(),
                    pool == null ? 0 : pool.dropped(), pool == null ? 0 : pool.created());
        }
        List<Double> ms = new ArrayList<>();
        for (GpuSample s : recent) {
            ms.add(s.gpuNs() / 1_000_000.0);
        }
        ms.sort(Double::compareTo);
        double p50 = ms.get(ms.size() / 2);
        double p95 = ms.get((int) Math.ceil(ms.size() * 0.95) - 1);
        double max = ms.get(ms.size() - 1);
        return new Snapshot(supported, supportedReason, ms.get(ms.size() - 1), p50, p95, max,
                samplesSeen, pool == null ? 0 : pool.backlog(),
                pool == null ? 0 : pool.dropped(), pool == null ? 0 : pool.created());
    }

    /** GPU samples not yet emitted as events (drains the unemitted queue; the snapshot history is kept). */
    public synchronized List<GpuSample> drainRecent() {
        List<GpuSample> out = new ArrayList<>(unemitted);
        unemitted.clear();
        return out;
    }
}

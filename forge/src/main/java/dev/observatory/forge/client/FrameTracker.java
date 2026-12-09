package dev.observatory.forge.client;

import dev.observatory.forge.Stats;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;

/**
 * Client-side frame and client-tick timing.
 *
 * <p>CLIENT ONLY — this class references {@code RenderLevelStageEvent} and
 * must never be loaded on a dedicated server. It is registered only from
 * {@link ObservatoryClient}.
 *
 * <p>How frames are measured (no mixins, event-based only):
 * <ul>
 *   <li>Frame interval: {@code nanoTime} between successive
 *       {@code RenderLevelStageEvent.Stage.AFTER_LEVEL} events — that stage
 *       fires once per rendered frame, after the level has rendered
 *       (verified against Forge 1.20.1 javadoc; the stage was added in
 *       46.0.13 and exists in 47.2.0).</li>
 *   <li>Level-render work: {@code nanoTime} between {@code AFTER_SKY} and
 *       {@code AFTER_LEVEL} within the same frame. This is CPU wall time
 *       spent inside level rendering, not GPU time — GPU time is
 *       {@code not measured} here (see §4.2 of the prompt; timer queries
 *       are a later milestone, not faked).</li>
 *   <li>Client tick: {@code TickEvent.ClientTickEvent} START/END wall time.</li>
 * </ul>
 *
 * <p>FPS is frames per elapsed second (never {@code 1000 / p99}); 1% low is
 * the mean of the slowest 1% of frametimes (see {@link Stats}).
 */
public final class FrameTracker {
    private static final int RING_CAPACITY = 600; // 10 s at 60 FPS

    private final Stats frametimesMs = new Stats(RING_CAPACITY);
    private final Stats levelRenderMs = new Stats(RING_CAPACITY);
    private final Stats clientTickMs = new Stats(RING_CAPACITY);

    private long lastAfterLevelNs = -1;
    private long afterSkyNs = -1;
    private long clientTickStartNs = -1;

    private long framesSeen;
    private long framesOverBudget;
    private long slowFramesRecorded;
    private long lastFrameNs = -1;
    private double lastFrameIntervalMs = Double.NaN;

    /** Frames in the current 1-second window, for FPS. */
    private long windowFrames;
    private long windowStartNs = -1;
    private double fps;

    @SubscribeEvent
    public void onRenderLevelStage(RenderLevelStageEvent event) {
        long now = System.nanoTime();
        if (event.getStage() == RenderLevelStageEvent.Stage.AFTER_SKY) {
            afterSkyNs = now;
            return;
        }
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_LEVEL) {
            return;
        }
        if (afterSkyNs > 0) {
            levelRenderMs.add((now - afterSkyNs) / 1_000_000.0);
            afterSkyNs = -1;
        }
        if (lastAfterLevelNs > 0) {
            double intervalMs = (now - lastAfterLevelNs) / 1_000_000.0;
            lastFrameIntervalMs = intervalMs;
            frametimesMs.add(intervalMs);
            framesSeen++;
            lastFrameNs = now;
            windowFrames++;
            if (windowStartNs < 0) {
                windowStartNs = now;
            } else if (now - windowStartNs >= 1_000_000_000L) {
                fps = windowFrames * 1_000_000_000.0 / (now - windowStartNs);
                windowFrames = 0;
                windowStartNs = now;
            }
        }
        lastAfterLevelNs = now;
    }

    @SubscribeEvent
    public void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase == TickEvent.Phase.START) {
            clientTickStartNs = System.nanoTime();
        } else if (event.phase == TickEvent.Phase.END && clientTickStartNs > 0) {
            clientTickMs.add((System.nanoTime() - clientTickStartNs) / 1_000_000.0);
            clientTickStartNs = -1;
        }
    }

    /** Last frame interval in ms, or NaN before the second frame (M6: incident heartbeat). */
    public double lastFrameIntervalMs() {
        return lastFrameIntervalMs;
    }

    /** Called by the recorder/HUD when a frame exceeds the slow threshold. */
    public void noteSlowFrame() {
        slowFramesRecorded++;
    }

    public void noteFrameOverBudget() {
        framesOverBudget++;
    }

    public Snapshot snapshot() {
        return new Snapshot(
                fps,
                frametimesMs.percentile(50),
                frametimesMs.percentile(95),
                frametimesMs.percentile(99),
                frametimesMs.max(),
                frametimesMs.worstTailMean(0.01),
                levelRenderMs.percentile(50),
                clientTickMs.percentile(95),
                framesSeen,
                framesOverBudget,
                slowFramesRecorded,
                frametimesMs.size(),
                lastFrameNs);
    }

    /** Immutable 1 Hz-friendly view of the current frame statistics. */
    public record Snapshot(
            double fps,
            double frameP50Ms,
            double frameP95Ms,
            double frameP99Ms,
            double frameMaxMs,
            double frameOnePercentLowMs,
            double levelRenderP50Ms,
            double clientTickP95Ms,
            long framesSeen,
            long framesOverBudget,
            long slowFramesRecorded,
            int samplesInWindow,
            long lastFrameNs) {
    }
}

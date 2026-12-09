package dev.observatory.forge.client;

import dev.observatory.forge.ObservatoryConfig;
import dev.observatory.forge.ObservatoryMod;
import net.minecraftforge.client.event.RegisterKeyMappingsEvent;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;

/**
 * Client-only bootstrap. Loaded exclusively via {@code DistExecutor} from
 * {@link ObservatoryMod}, so a dedicated server never touches this class
 * (or any class it references: {@link FrameTracker}, {@link ObservatoryHud},
 * {@link ObservatoryKeybinds}, {@link GpuTimerQueries},
 * {@link GlLedgerTracker}, {@code net.minecraft.client} APIs).
 */
public final class ObservatoryClient {
    private static FrameTracker frameTracker;
    private static ObservatoryHud hud;
    private static ObservatoryKeybinds keybinds;
    private static ObservatoryMod mod;
    private static GpuTimerQueries gpuTimerQueries;
    private static GlLedgerTracker glLedger;
    private static int clientTickCounter;
    private static boolean menuReadyMarked;
    private static boolean firstPlayableMarked;
    private static boolean firstStableMarked;
    private static long firstPlayableNs = -1;

    private ObservatoryClient() {
    }

    public static void init(ObservatoryMod modInstance) {
        mod = modInstance;
        frameTracker = new FrameTracker();
        hud = new ObservatoryHud(modInstance, frameTracker);
        keybinds = new ObservatoryKeybinds(modInstance);
        gpuTimerQueries = new GpuTimerQueries(
                ObservatoryConfig.clientOrDefault(ObservatoryConfig.TIMER_QUERY_POOL_SIZE),
                ObservatoryConfig.clientOrDefault(ObservatoryConfig.GL_DEBUG_LABELS_ENABLED));
        glLedger = new GlLedgerTracker();
        MinecraftForge.EVENT_BUS.register(frameTracker);
        MinecraftForge.EVENT_BUS.register(hud);
        MinecraftForge.EVENT_BUS.register(keybinds);
        if (ObservatoryConfig.clientOrDefault(ObservatoryConfig.TIMER_QUERIES_ENABLED)) {
            MinecraftForge.EVENT_BUS.register(gpuTimerQueries);
        }
        if (ObservatoryConfig.clientOrDefault(ObservatoryConfig.GL_LEDGER_ENABLED)) {
            MinecraftForge.EVENT_BUS.register(glLedger);
        }
        MinecraftForge.EVENT_BUS.register(ObservatoryClient.class);
        FMLJavaModLoadingContext.get().getModEventBus().addListener(
                (RegisterKeyMappingsEvent event) -> keybinds.register(event));
    }

    public static FrameTracker frameTracker() {
        return frameTracker;
    }

    public static GpuTimerQueries gpuTimerQueries() {
        return gpuTimerQueries;
    }

    public static GlLedgerTracker glLedger() {
        return glLedger;
    }

    /**
     * M6 — expected game state for freeze classification + startup
     * markers. Menu-ready = first client tick with no level loaded;
     * first-playable-frame = first tick with a level loaded;
     * first-stable-interval = 5 s after the first playable frame while
     * the level stays loaded. All three are approximations, labelled as
     * markers in the waterfall — the mod has no earlier hook into the
     * main-menu lifecycle.
     */
    private static void updateExpectedStateAndMarkers(long nowNs) {
        net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
        boolean hasLevel = mc.level != null;
        if (!menuReadyMarked && !hasLevel) {
            menuReadyMarked = true;
            mod.startupTracker().markMenuReady(nowNs);
        }
        if (hasLevel && !firstPlayableMarked) {
            firstPlayableMarked = true;
            firstPlayableNs = nowNs;
            mod.startupTracker().markFirstPlayableFrame(nowNs);
        }
        if (firstPlayableMarked && !firstStableMarked && firstPlayableNs > 0
                && nowNs - firstPlayableNs >= 5_000_000_000L && hasLevel) {
            firstStableMarked = true;
            mod.startupTracker().markFirstStableInterval(nowNs);
        }
        dev.observatory.forge.IncidentRing.ExpectedState state;
        if (mc.screen != null) {
            state = dev.observatory.forge.IncidentRing.ExpectedState.MENU;
        } else if (!hasLevel) {
            state = dev.observatory.forge.IncidentRing.ExpectedState.LOADING;
        } else if (mc.isPaused()) {
            state = dev.observatory.forge.IncidentRing.ExpectedState.PAUSED;
        } else {
            state = dev.observatory.forge.IncidentRing.ExpectedState.PLAYING;
        }
        mod.incidentRecorder().setExpectedState(state);
    }

    /** 1 Hz client-side aggregation: frame + client-tick records. */
    @SubscribeEvent
    public static void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END || mod == null || !ObservatoryConfig.isEnabled()) {
            return;
        }
        // M6 — render heartbeat + expected state + startup markers (every tick, cheap).
        long nowNs = System.nanoTime();
        double lastFrameMs = frameTracker.lastFrameIntervalMs();
        mod.incidentRecorder().noteRenderTick(nowNs,
                Double.isNaN(lastFrameMs) ? 0 : (long) (lastFrameMs * 1_000_000));
        updateExpectedStateAndMarkers(nowNs);
        if (mod.recorder().isRecording() && !Double.isNaN(lastFrameMs) && lastFrameMs > 0) {
            mod.recorder().recordFrame(frameTracker.snapshot().framesSeen(),
                    (long) (lastFrameMs * 1_000_000.0));
        }
        if (++clientTickCounter % 20 != 0) {
            return;
        }
        if (!mod.recorder().isRecording()) {
            return;
        }
        FrameTracker.Snapshot frame = frameTracker.snapshot();
        double slowThreshold = ObservatoryConfig.SLOW_FRAME_THRESHOLD_MS.get();
        if (!Double.isNaN(frame.frameMaxMs()) && frame.frameMaxMs() > slowThreshold) {
            mod.recorder().recordIncident("frame_spike", frame.frameMaxMs(), slowThreshold);
        }
        // GPU timer results (delayed, non-blocking) + GL ledger aggregate, 1 Hz.
        if (gpuTimerQueries != null) {
            for (GpuTimerQueries.GpuSample s : gpuTimerQueries.drainRecent()) {
                double gpuMs = s.gpuNs() / 1_000_000.0;
                mod.recorder().recordEvent("gpu.query", "gpu", java.util.Map.of(
                        "label", s.label(),
                        "pass", s.label(),
                        "frame_index", s.frameIndex(),
                        "gpu_ns", s.gpuNs(),
                        "gpu_ms", gpuMs,
                        "duration_ms", gpuMs));
            }
        }
        if (glLedger != null) {
            glLedger.sample();
            GlLedgerTracker.Snapshot gl = glLedger.snapshot();
            mod.recorder().recordEvent("gpu.resource", "gpu", java.util.Map.of(
                    "total_estimated_bytes", gl.totalEstimatedBytes(),
                    "peak_estimated_bytes", gl.peakEstimatedBytes(),
                    "created_total", gl.createdTotal(),
                    "deleted_total", gl.deletedTotal(),
                    "orphan_count", gl.orphanCount(),
                    "epoch", gl.epoch(),
                    "registered_textures", gl.registeredTextureCount() == null ? -1 : gl.registeredTextureCount(),
                    "measurement_note", gl.measurementNote()));
        }
        // Primitives only — the recorder (common code) must never reference
        // the client-only FrameTracker type, not even in a method signature.
        mod.recorder().recordFrameAggregate(
                frame.fps(), frame.frameP50Ms(), frame.frameP95Ms(), frame.frameP99Ms(),
                frame.frameMaxMs(), frame.frameOnePercentLowMs(), frame.levelRenderP50Ms(),
                frame.clientTickP95Ms(), frame.framesSeen());
        mod.recorder().recordTickAggregate("client", mod.tickTracker().clientSnapshot());
    }
}

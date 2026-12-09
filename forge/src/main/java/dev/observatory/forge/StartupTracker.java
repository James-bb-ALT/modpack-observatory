package dev.observatory.forge;

import net.minecraftforge.event.AddReloadListenerEvent;
import net.minecraftforge.event.GameShuttingDownEvent;
import net.minecraftforge.event.server.ServerAboutToStartEvent;
import net.minecraftforge.event.server.ServerStartedEvent;
import net.minecraftforge.event.server.ServerStoppedEvent;
import net.minecraftforge.event.level.LevelEvent;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.event.lifecycle.FMLClientSetupEvent;
import net.minecraftforge.fml.event.lifecycle.FMLCommonSetupEvent;
import net.minecraftforge.fml.event.lifecycle.FMLDedicatedServerSetupEvent;
import net.minecraftforge.fml.event.lifecycle.FMLLoadCompleteEvent;
import net.minecraftforge.fml.event.lifecycle.InterModEnqueueEvent;
import net.minecraftforge.fml.event.lifecycle.InterModProcessEvent;
import net.minecraftforge.registries.RegisterEvent;

/**
 * Startup phase tracker (M6, prompt §4.8). Event-based, zero mixins.
 *
 * <p>What it can measure — phases on this mod's own mod bus and on the
 * Forge bus: {@code construct} (from this mod's constructor timestamp),
 * {@code registry-init} (RegisterEvent counts + registry keys; per-
 * registry init <i>duration</i> is not measurable from the event, so
 * only counts are recorded), {@code common-setup}, {@code client-setup}
 * / {@code dedicated-server-setup}, {@code intermod-enqueue} /
 * {@code intermod-process}, {@code load-complete},
 * {@code resource-reload} (listener registration markers; reload
 * duration is not measurable from AddReloadListenerEvent),
 * {@code world-create-load} (ServerAboutToStart → ServerStarted),
 * {@code menu-ready} / {@code first-playable-frame} /
 * {@code first-stable-interval} (client markers, set by
 * {@code client/ObservatoryClient}).
 *
 * <p>What it cannot measure — phases before this mod's entrypoint
 * (mod discovery, dependency resolution, class loading, mixin/
 * transformer application): recorded in the waterfall as
 * {@code unobserved} with the reason, never invented. Per-mod timings
 * for <i>other</i> mods are not available from this mod's bus and are
 * reported as {@code not measured}.
 *
 * <p>Emits {@code startup.phase} events (start/end) and one
 * {@code startup.waterfall} summary at ServerStarted, via
 * {@link SessionRecorder#recordEvent}.
 */
public final class StartupTracker {
    private final SessionRecorder recorder;
    private final StartupWaterfall waterfall;
    private volatile boolean enabled = true;
    private volatile boolean reloadSeen;

    public StartupTracker(SessionRecorder recorder, long constructStartNs) {
        this.recorder = recorder;
        this.waterfall = new StartupWaterfall(constructStartNs);
        waterfall.startPhase("construct", constructStartNs, "observatory");
    }

    public StartupWaterfall waterfall() {
        return waterfall;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public void setWarm(boolean warm, String basis) {
        waterfall.setWarm(warm, basis);
    }

    /**
     * Registers mod-bus lifecycle handlers explicitly via {@code addListener}
     * because {@link net.minecraftforge.eventbus.api.BusBuilder} on the mod
     * bus rejects {@code register(this)} when the same class also holds
     * Forge-bus {@code @SubscribeEvent} methods such as {@link #onLevelLoad}.
     */
    public void registerModBus(IEventBus modBus) {
        modBus.addListener(this::onCommonSetup);
        modBus.addListener(this::onClientSetup);
        modBus.addListener(this::onDedicatedServerSetup);
        modBus.addListener(this::onInterModEnqueue);
        modBus.addListener(this::onInterModProcess);
        modBus.addListener(this::onLoadComplete);
        modBus.addListener(this::onRegister);
    }

    // ---- mod-bus lifecycle (own mod only) ----

    public void onCommonSetup(FMLCommonSetupEvent event) {
        long now = System.nanoTime();
        waterfall.endPhase("construct", now, "ok");
        waterfall.startPhase("common-setup", now, "observatory");
        emitPhaseStart("common-setup", now);
    }

    public void onClientSetup(FMLClientSetupEvent event) {
        long now = System.nanoTime();
        waterfall.endPhase("common-setup", now, "ok");
        emitPhaseEnd("common-setup", now, "ok");
        waterfall.startPhase("client-setup", now, "observatory");
        emitPhaseStart("client-setup", now);
    }

    public void onDedicatedServerSetup(FMLDedicatedServerSetupEvent event) {
        long now = System.nanoTime();
        waterfall.endPhase("common-setup", now, "ok");
        emitPhaseEnd("common-setup", now, "ok");
        waterfall.startPhase("dedicated-server-setup", now, "observatory");
        emitPhaseStart("dedicated-server-setup", now);
    }

    public void onInterModEnqueue(InterModEnqueueEvent event) {
        long now = System.nanoTime();
        endSetupPhase(now);
        waterfall.startPhase("intermod-enqueue", now, "observatory");
        emitPhaseStart("intermod-enqueue", now);
    }

    public void onInterModProcess(InterModProcessEvent event) {
        long now = System.nanoTime();
        waterfall.endPhase("intermod-enqueue", now, "ok");
        emitPhaseEnd("intermod-enqueue", now, "ok");
        waterfall.startPhase("intermod-process", now, "observatory");
        emitPhaseStart("intermod-process", now);
    }

    public void onLoadComplete(FMLLoadCompleteEvent event) {
        long now = System.nanoTime();
        waterfall.endPhase("intermod-process", now, "ok");
        emitPhaseEnd("intermod-process", now, "ok");
        waterfall.startPhase("load-complete", now, "observatory");
        emitPhaseStart("load-complete", now);
        waterfall.endPhase("load-complete", now, "ok");
        emitPhaseEnd("load-complete", now, "ok");
    }

    public void onRegister(RegisterEvent event) {
        // Registry init duration is not measurable from this event; only
        // the registry key + count are recorded (see class header).
        if (enabled) {
            recorder.recordEvent("startup.registry", "startup", java.util.Map.of(
                    "registry", String.valueOf(event.getRegistryKey().location()),
                    "phase", "registry-init"));
        }
    }

    // ---- Forge-bus lifecycle ----

    @SubscribeEvent
    public void onAddReloadListener(AddReloadListenerEvent event) {
        long now = System.nanoTime();
        reloadSeen = true;
        if (!enabled) {
            return;
        }
        waterfall.startPhase("resource-reload", now, "observatory");
        recorder.recordEvent("startup.phase", "startup", java.util.Map.of(
                "phase", "resource-reload",
                "event", "start",
                "listeners", event.getListeners().size(),
                "note", "reload duration is not measured from this event"));
    }

    @SubscribeEvent
    public void onServerAboutToStart(ServerAboutToStartEvent event) {
        long now = System.nanoTime();
        waterfall.startPhase("world-create-load", now, "observatory");
        emitPhaseStart("world-create-load", now);
    }

    @SubscribeEvent
    public void onServerStarted(ServerStartedEvent event) {
        long now = System.nanoTime();
        waterfall.endPhase("world-create-load", now, "ok");
        emitPhaseEnd("world-create-load", now, "ok");
        if (enabled) {
            recorder.recordEvent("startup.waterfall", "startup", waterfall.summaryAttributes());
        }
    }

    @SubscribeEvent
    public void onServerStopped(ServerStoppedEvent event) {
        // Server stop is not a startup phase; recorded as a lifecycle marker only.
        if (enabled) {
            recorder.recordEvent("startup.phase", "startup", java.util.Map.of(
                    "phase", "server-stopped", "event", "marker"));
        }
    }

    @SubscribeEvent
    public void onLevelLoad(LevelEvent.Load event) {
        // First level load after startup is the world-create/load completion
        // signal on an integrated server; the phase itself is timed by the
        // server lifecycle events above.
    }

    @SubscribeEvent
    public void onGameShuttingDown(GameShuttingDownEvent event) {
        if (enabled) {
            recorder.recordEvent("startup.phase", "startup", java.util.Map.of(
                    "phase", "game-shutting-down", "event", "marker"));
        }
    }

    // ---- client markers (called from client/ObservatoryClient) ----

    public void markMenuReady(long nowNs) {
        waterfall.mark("menu-ready", nowNs);
        emitMarker("menu-ready", nowNs);
    }

    public void markFirstPlayableFrame(long nowNs) {
        waterfall.mark("first-playable-frame", nowNs);
        emitMarker("first-playable-frame", nowNs);
    }

    public void markFirstStableInterval(long nowNs) {
        waterfall.mark("first-stable-interval", nowNs);
        emitMarker("first-stable-interval", nowNs);
    }

    public boolean reloadSeen() {
        return reloadSeen;
    }

    /** Capability summary for README/commands. */
    public static String capabilityGap() {
        return "phases before mod entrypoint (mod discovery, dependency resolution, class loading, "
                + "mixins/transformers) are unobserved — needs prelaunch/JFR integration; "
                + "per-mod timings for other mods are not measured; per-registry init duration "
                + "and resource-reload duration are not measured from the available events";
    }

    private void endSetupPhase(long now) {
        if (waterfall.phase("client-setup") != null && waterfall.phase("client-setup").endNs() == null) {
            waterfall.endPhase("client-setup", now, "ok");
            emitPhaseEnd("client-setup", now, "ok");
        } else if (waterfall.phase("dedicated-server-setup") != null
                && waterfall.phase("dedicated-server-setup").endNs() == null) {
            waterfall.endPhase("dedicated-server-setup", now, "ok");
            emitPhaseEnd("dedicated-server-setup", now, "ok");
        }
    }

    private void emitPhaseStart(String phase, long nowNs) {
        if (enabled) {
            recorder.recordEvent("startup.phase", "startup", java.util.Map.of(
                    "phase", phase, "event", "start", "mod_id", "observatory"));
        }
    }

    private void emitPhaseEnd(String phase, long nowNs, String status) {
        if (!enabled) {
            return;
        }
        StartupWaterfall.Phase p = waterfall.phase(phase);
        recorder.recordEvent("startup.phase", "startup", java.util.Map.of(
                "phase", phase, "event", "end", "status", status,
                "duration_ms", p == null || p.endNs() == null ? -1 : p.durationMs(),
                "mod_id", "observatory"));
    }

    private void emitMarker(String phase, long nowNs) {
        if (enabled) {
            recorder.recordEvent("startup.phase", "startup", java.util.Map.of(
                    "phase", phase, "event", "marker", "mod_id", "observatory"));
        }
    }
}

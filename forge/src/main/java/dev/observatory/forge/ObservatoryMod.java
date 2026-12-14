package dev.observatory.forge;

import java.nio.file.Files;
import java.nio.file.Path;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import dev.observatory.forge.adapters.LodAdapters;
import dev.observatory.forge.adapters.RenderAdapters;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.server.ServerStartingEvent;
import net.minecraftforge.event.server.ServerStoppingEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.fml.ModLoadingContext;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.config.ModConfig;
import net.minecraftforge.fml.event.lifecycle.FMLCommonSetupEvent;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;
import net.minecraftforge.fml.loading.FMLEnvironment;
import net.minecraftforge.fml.loading.FMLPaths;

/**
 * Modpack Observatory — Forge 1.20.1 entry point (modId {@code observatory}).
 *
 * <p>Common (both sides) setup only. Client-only code lives in
 * {@code dev.observatory.forge.client} and is loaded exclusively through
 * {@link DistExecutor} — this class never references a client class
 * directly, so a dedicated server never loads client code. See
 * forge/README.md ("Dedicated-server safety") for the verification.
 *
 * <p>What this mod does: observe. It records frame/tick/memory metrics,
 * indexes the mod list with jar SHA-256 hashes, and writes session files
 * to {@code <gameDir>/observatory/sessions/}. It never applies fixes,
 * never mutates another mod's config, never touches the network, and never
 * uploads anything.
 */
@Mod(ObservatoryMod.MOD_ID)
public final class ObservatoryMod {
    public static final String MOD_ID = "observatory";
    public static final String VERSION = "0.1.0";

    private static final Logger LOGGER = LogManager.getLogger();

    private final TickTracker tickTracker = new TickTracker();
    private final MemoryTracker memoryTracker = new MemoryTracker();
    private final ModHeapSampler modHeapSampler = new ModHeapSampler();
    private final SessionRecorder recorder;
    private ModAttribution modIndex = new ModAttribution();
    private final Path gameDir;

    // M4 — worldgen / tickets / entities / LOD.
    private final FeatureTracker featureTracker = new FeatureTracker();
    private final TicketTracker ticketTracker = new TicketTracker();
    private final WorldgenTracker worldgenTracker;
    private final EntityTracker entityTracker = new EntityTracker();
    private final LodAdapters lodAdapters = new LodAdapters();

    // M5 — memory lifecycle / render adapters.
    private final LifecycleWatcher lifecycleWatcher = LifecycleWatcher.fromConfig();
    private final RenderAdapters renderAdapters = new RenderAdapters();

    // M6 — startup / network / I/O / EventBus / mixins / incidents.
    private final StartupTracker startupTracker;
    private final NetworkTracker networkTracker;
    private final IoTracker ioTracker;
    private final EventBusProfiler eventBusProfiler = new EventBusProfiler();
    private final MixinIndexCollector mixinIndexCollector = new MixinIndexCollector();
    private final IncidentRecorder incidentRecorder;
    private final CpuSampler cpuSampler;

    private int serverTickCounter;

    public ObservatoryMod() {
        long constructStartNs = System.nanoTime();
        this.gameDir = FMLPaths.GAMEDIR.get();
        String role = FMLEnvironment.dist.isDedicatedServer() ? "dedicated-server" : "client";
        this.recorder = new SessionRecorder(gameDir, role);
        this.cpuSampler = new CpuSampler(recorder);
        this.startupTracker = new StartupTracker(recorder, constructStartNs);
        this.startupTracker.setWarm(false, "no warm-cache detection in this slice");
        this.networkTracker = new NetworkTracker(recorder);
        this.networkTracker.setDedicatedServer(FMLEnvironment.dist.isDedicatedServer());
        this.ioTracker = new IoTracker(recorder);
        // Ring capacity from the config *default* (120 s): like WorldgenStats,
        // the config file is only loaded after mod construction, so the
        // constructor sees defaults. The capacity is fixed for the session.
        this.incidentRecorder = new IncidentRecorder(recorder,
                Math.min(20_000, Math.max(800, ObservatoryConfig.commonOrDefault(ObservatoryConfig.INCIDENT_RING_SECONDS) * 80)));
        // WorldgenStats is built with spec defaults here and reconfigured
        // from the loaded config in onCommonSetup — Forge only loads the
        // config file after mod construction, so reading config values
        // in the constructor would silently ignore the user's file.
        this.worldgenTracker = new WorldgenTracker(recorder, featureTracker, ticketTracker,
                new WorldgenStats(
                        ObservatoryConfig.commonOrDefault(ObservatoryConfig.WORLDGEN_MAX_TRACKED_CHUNKS),
                        ObservatoryConfig.commonOrDefault(ObservatoryConfig.HEATMAP_TILE_SIZE_CHUNKS)));

        ModLoadingContext.get().registerConfig(ModConfig.Type.COMMON, ObservatoryConfig.COMMON_SPEC);
        ModLoadingContext.get().registerConfig(ModConfig.Type.CLIENT, ObservatoryConfig.CLIENT_SPEC);
        ModLoadingContext.get().registerConfig(ModConfig.Type.SERVER, ObservatoryConfig.SERVER_SPEC);

        FMLJavaModLoadingContext.get().getModEventBus().addListener(this::onCommonSetup);
        startupTracker.registerModBus(FMLJavaModLoadingContext.get().getModEventBus());
        MinecraftForge.EVENT_BUS.register(tickTracker);
        MinecraftForge.EVENT_BUS.register(worldgenTracker);
        MinecraftForge.EVENT_BUS.register(entityTracker);
        MinecraftForge.EVENT_BUS.register(lifecycleWatcher);
        MinecraftForge.EVENT_BUS.register(startupTracker);
        MinecraftForge.EVENT_BUS.register(networkTracker);
        MinecraftForge.EVENT_BUS.register(ioTracker);
        MinecraftForge.EVENT_BUS.register(this);
        MinecraftForge.EVENT_BUS.register(new ObservatoryCommands(this));

        // Client-only init (HUD, frame tracker, keybinds). The lambda body
        // referencing the client class is only executed on Dist.CLIENT.
        DistExecutor.unsafeRunWhenOn(net.minecraftforge.api.distmarker.Dist.CLIENT,
                () -> () -> dev.observatory.forge.client.ObservatoryClient.init(this));
    }

    private void onCommonSetup(FMLCommonSetupEvent event) {
        event.enqueueWork(() -> {
            modIndex = ModAttribution.build();
            LOGGER.info("[observatory] Indexed {} mods (mode={}, role={})",
                    modIndex.size(), ObservatoryConfig.MODE.get(), recorderSessionRole());
            LOGGER.info("[observatory] Capabilities: spark={} distant_horizons={} oculus={} embeddium={} jfr={}",
                    modIndex.isPresent("spark"),
                    modIndex.isPresent("distanthorizons"),
                    modIndex.isPresent("oculus"),
                    modIndex.isPresent("embeddium"),
                    jfrAvailable());
            if (!ObservatoryConfig.isEnabled()) {
                LOGGER.info("[observatory] Mode is OFF — hooks registered but no sampling will run.");
            }
            if (ObservatoryConfig.LOD_ADAPTERS_ENABLED.get()) {
                lodAdapters.probeAll(modIndex, ObservatoryConfig.LOD_DISABLED_ADAPTERS.get());
            }
            if (ObservatoryConfig.RENDER_ADAPTERS_ENABLED.get()) {
                renderAdapters.probeAll(modIndex, ObservatoryConfig.RENDER_DISABLED_ADAPTERS.get());
                LOGGER.info("[observatory] Active renderer: {} ({})",
                        renderAdapters.activeRenderer(), renderAdapters.statusLine());
            }
            worldgenTracker.reconfigure(
                    ObservatoryConfig.WORLDGEN_MAX_TRACKED_CHUNKS.get(),
                    ObservatoryConfig.HEATMAP_TILE_SIZE_CHUNKS.get());
            lifecycleWatcher.reconfigure(
                    ObservatoryConfig.LIFECYCLE_GRACE_PERIOD_SECONDS.get() * 1000L,
                    ObservatoryConfig.LIFECYCLE_GC_THRESHOLD.get());
            LOGGER.info("[observatory] M4 capability gaps: feature-timing: {}; ticket-enumeration: {}; entity-tick-cost: {}",
                    FeatureTracker.capabilityGap(),
                    TicketTracker.capabilityGap(),
                    EntityTracker.capabilityGap());
            // M6 — startup / network / I/O / EventBus / mixins / incidents.
            startupTracker.setEnabled(ObservatoryConfig.STARTUP_TRACKING_ENABLED.get());
            networkTracker.setEnabled(ObservatoryConfig.NETWORK_TRACKING_ENABLED.get());
            networkTracker.setSamplingRate(ObservatoryConfig.NETWORK_SAMPLING_RATE.get());
            ioTracker.setEnabled(ObservatoryConfig.IO_TRACKING_ENABLED.get());
            incidentRecorder.setEnabled(true);
            incidentRecorder.setFreezeThresholdMs(ObservatoryConfig.INCIDENT_FREEZE_THRESHOLD_MS.get());
            incidentRecorder.setDumpLimits(
                    ObservatoryConfig.INCIDENT_DUMP_COOLDOWN_SECONDS.get() * 1000L,
                    ObservatoryConfig.INCIDENT_DUMP_MAX_PER_HOUR.get());
            incidentRecorder.installHandler();
            eventBusProfiler.probe(MinecraftForge.EVENT_BUS);
            LOGGER.info("[observatory] M6 EventBus probe: {} ({})",
                    eventBusProfiler.probeStatus(), eventBusProfiler.probeDetail());
            if (ObservatoryConfig.MIXIN_INDEX_ENABLED.get()) {
                mixinIndexCollector.collect(modIndex);
                LOGGER.info("[observatory] Mixin index: {} configs, {} mixin classes, {} overlaps, {} skipped",
                        mixinIndexCollector.index().configs().size(),
                        mixinIndexCollector.index().totalMixinClasses(),
                        mixinIndexCollector.index().overlaps().size(),
                        mixinIndexCollector.index().skipped().size());
            }
            cpuSampler.configureAttribution(modIndex, mixinIndexCollector.index());
            LOGGER.info("[observatory] M6 capability gaps: network: {}; io: {}; eventbus: {}; mixin: {}; incident: {}",
                    NetworkTracker.capabilityGap(), IoTracker.capabilityGap(),
                    EventBusProfiler.capabilityGap(),
                    "injection-level detail unsupported (no verified ASM API)",
                    IncidentRecorder.capabilityGap());
        });
    }

    private String recorderSessionRole() {
        return FMLEnvironment.dist.isDedicatedServer() ? "dedicated-server" : "client";
    }

    private static boolean jfrAvailable() {
        try {
            Class.forName("jdk.jfr.FlightRecorder");
            return true;
        } catch (ClassNotFoundException | LinkageError e) {
            return false;
        }
    }

    @SubscribeEvent
    public void onServerStarting(ServerStartingEvent event) {
        if (ObservatoryConfig.serverOrDefault(ObservatoryConfig.AUTO_RECORD_ON_WORLD_LOAD)
                && ObservatoryConfig.isEnabled()) {
            if (recorder.start(modIndex) != null) {
                emitCapabilities();
                flushStartupPhases();
                flushMixinIndex();
                cpuSampler.start();
            }
        }
        incidentRecorder.startMonitor();
        if (ObservatoryConfig.EVENTBUS_PROFILE_ENABLED.get()) {
            eventBusProfiler.startWindow(ObservatoryConfig.EVENTBUS_PROFILE_MAX_SECONDS.get());
        }
    }

    private void flushStartupPhases() {
        java.util.List<StartupWaterfall.Phase> phases = startupTracker.waterfall().phases();
        if (phases.isEmpty()) {
            return;
        }
        long originNs = phases.get(0).startNs();
        for (StartupWaterfall.Phase p : phases) {
            java.util.Map<String, Object> attrs = new java.util.LinkedHashMap<>();
            attrs.put("phase", p.name());
            attrs.put("start_offset_s", Math.max(0.0, (p.startNs() - originNs) / 1_000_000_000.0));
            attrs.put("mod_id", p.modId());
            attrs.put("status", p.status());
            attrs.put("cache_hit", false);
            if (!Double.isNaN(p.durationMs())) {
                attrs.put("duration_ms", p.durationMs());
            }
            if (p.note() != null && !p.note().isEmpty()) {
                attrs.put("note", p.note());
            }
            recorder.recordEvent("startup.phase", "startup", attrs);
        }
    }

    private void flushMixinIndex() {
        int emitted = 0;
        for (MixinIndex.MixinConfig cfg : mixinIndexCollector.index().configs()) {
            if (emitted >= 200) {
                break;
            }
            java.util.Map<String, Object> attrs = new java.util.LinkedHashMap<>();
            attrs.put("mod_id", cfg.modId());
            attrs.put("config", cfg.configFile());
            attrs.put("package", cfg.pkg());
            attrs.put("side", cfg.side());
            attrs.put("mixin_count", cfg.mixinClasses().size()
                    + cfg.clientMixins().size() + cfg.serverMixins().size());
            attrs.put("refmap", cfg.refmap());
            attrs.put("status", "indexed");
            recorder.recordEvent("mixin.transform", "mixin", attrs);
            emitted++;
        }
    }

    /**
     * M5 capability notices. Emitted here — after a recording has started —
     * and NOT in common setup: the recorder drops events while no session
     * is recording, so setup-time capability events would be silently lost.
     * Called from {@link ObservatoryCommands} on a manual start as well.
     */
    public void emitCapabilities() {
        recorder.recordCapability("memory.lifecycle", "available",
                "weak-ref lifecycle watcher, grace="
                        + ObservatoryConfig.LIFECYCLE_GRACE_PERIOD_SECONDS.get()
                        + "s gcThreshold=" + ObservatoryConfig.LIFECYCLE_GC_THRESHOLD.get());
        recorder.recordCapability("memory.histogram", "not measured", MemoryTracker.capabilityGap());
        recorder.recordCapability("gpu.vram", "not measured",
                "no NVML / WDDM per-process VRAM API bundled; ledger totals are estimates, never VRAM");
        recorder.recordCapability("render.pipeline", "available",
                "active renderer=" + renderAdapters.activeRenderer());
        // M6 — startup / network / I/O / EventBus / mixins / incidents.
        recorder.recordCapability("startup.phases", ObservatoryConfig.STARTUP_TRACKING_ENABLED.get()
                ? "available" : "disabled",
                "phases before mod entrypoint are unobserved: " + StartupTracker.capabilityGap());
        recorder.recordCapability("network.packets", ObservatoryConfig.NETWORK_TRACKING_ENABLED.get()
                ? "available" : "disabled", NetworkTracker.capabilityGap());
        recorder.recordCapability("io.subsystems", ObservatoryConfig.IO_TRACKING_ENABLED.get()
                ? "available" : "disabled", IoTracker.capabilityGap());
        recorder.recordCapability("eventbus.profiling", ObservatoryConfig.EVENTBUS_PROFILE_ENABLED.get()
                ? "available" : "disabled", EventBusProfiler.capabilityGap()
                + " | probe=" + eventBusProfiler.probeStatus());
        recorder.recordCapability("mixin.index", ObservatoryConfig.MIXIN_INDEX_ENABLED.get()
                ? "available" : "disabled",
                "configs=" + mixinIndexCollector.index().configs().size()
                        + " classes=" + mixinIndexCollector.index().totalMixinClasses()
                        + " overlaps=" + mixinIndexCollector.index().overlaps().size()
                        + " (indicator only); injection-level detail unsupported");
        recorder.recordCapability("incident.recorder", "available",
                "uncaught handler chained; freeze threshold="
                        + ObservatoryConfig.INCIDENT_FREEZE_THRESHOLD_MS.get()
                        + "ms; crash-report hook: " + IncidentRecorder.capabilityGap());
    }

    @SubscribeEvent
    public void onServerStopping(ServerStoppingEvent event) {
        cpuSampler.stop();
        incidentRecorder.stopMonitor();
        eventBusProfiler.stopWindow();
        if (recorder.isRecording()) {
            recorder.stop();
        }
    }

    /** 1 Hz aggregation: memory sample + per-second aggregates, on the server tick. */
    @SubscribeEvent
    public void onServerTick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END || !ObservatoryConfig.isEnabled()) {
            return;
        }
        long tickStartNs = System.nanoTime();
        // Heartbeat for the incident monitor (every tick, not just 1 Hz).
        double lastMs = tickTracker.lastServerTickMs();
        incidentRecorder.noteServerTick(System.nanoTime(),
                Double.isNaN(lastMs) ? 0 : (long) (lastMs * 1_000_000));
        int tickSeq = ++serverTickCounter;
        if (recorder.isRecording() && !Double.isNaN(lastMs) && lastMs > 0) {
            recorder.recordTick("server", tickSeq, (long) (lastMs * 1_000_000.0));
        }
        if (tickSeq % 20 != 0) {
            recordTickProfile(tickStartNs);
            return;
        }
        memoryTracker.sample();
        long gcCount = memoryTracker.snapshot().gcCollections();
        java.util.List<LifecycleWatcher.Suspect> suspects =
                lifecycleWatcher.sample(gcCount, System.currentTimeMillis());
        if (!recorder.isRecording()) {
            return;
        }
        recorder.recordTickAggregate("server", tickTracker.serverSnapshot());
        recorder.recordMemoryAggregate(memoryTracker.snapshot());
        modHeapSampler.maybeSampleAsync(cpuSampler::resolveModId,
                entries -> recorder.recordModHeap(modHeapSampler.nextSampleId(), entries));
        worldgenTracker.recordAggregate();
        networkTracker.recordAggregate();
        ioTracker.recordAggregate();
        for (LifecycleWatcher.Suspect s : suspects) {
            recorder.recordEvent("memory.leak-suspect", "memory", java.util.Map.of(
                    "category", s.category().name().toLowerCase(),
                    "label", s.label(),
                    "dimension", s.dimension(),
                    "age_ms", s.ageMs(),
                    "gcs_since_unload", s.gcsSinceWatch(),
                    "confidence", "suspected",
                    "evidence", s.evidence()));
        }
        recordTickProfile(tickStartNs);
    }

    /** Self-reported timing of this mod's server-tick handler (EventBus profiler, M6). */
    private void recordTickProfile(long tickStartNs) {
        if (!ObservatoryConfig.EVENTBUS_PROFILE_ENABLED.get()) {
            return;
        }
        String allowlist = ObservatoryConfig.EVENTBUS_PROFILE_ALLOWLIST.get();
        if (allowlist != null && !allowlist.isBlank()
                && !allowlist.contains("TickEvent.ServerTickEvent")) {
            return;
        }
        eventBusProfiler.record("observatory", "TickEvent.ServerTickEvent",
                System.nanoTime() - tickStartNs, false);
    }

    /** Writes a human/machine-readable snapshot into the active session dir. */
    public Path writeSnapshot() {
        if (!recorder.isRecording() || recorder.sessionId() == null) {
            return null;
        }
        Path dir = gameDir.resolve("observatory").resolve("sessions").resolve(recorder.sessionId());
        Path file = dir.resolve("snapshot-" + System.currentTimeMillis() + ".json");
        TickTracker.Snapshot server = tickTracker.serverSnapshot();
        MemoryTracker.Snapshot mem = memoryTracker.snapshot();
        WorldgenStats.Snapshot wg = worldgenTracker.snapshot();
        String json = "{"
                + "\"schema_version\":1,"
                + "\"session_id\":\"" + recorder.sessionId() + "\","
                + "\"mode\":\"" + ObservatoryConfig.MODE.get().name() + "\","
                + "\"server_mspt_mean\":" + num(server.msptMean()) + ","
                + "\"server_mspt_p95\":" + num(server.msptP95()) + ","
                + "\"server_mspt_p99\":" + num(server.msptP99()) + ","
                + "\"server_tps\":" + num(server.tps()) + ","
                + "\"heap_used_mb\":" + num(mem.heapUsedMB()) + ","
                + "\"heap_max_mb\":" + num(mem.heapMaxMB()) + ","
                + "\"gc_collections\":" + mem.gcCollections() + ","
                + "\"worldgen_loaded_now\":" + wg.loadedNow() + ","
                + "\"worldgen_generated_total\":" + wg.generatedTotal() + ","
                + "\"worldgen_chunks_per_second\":" + num(wg.chunksPerSecond()) + ","
                + "\"worldgen_duplicate_loads\":" + wg.duplicateLoads() + ","
                + "\"worldgen_chunks_at_full\":" + wg.chunksAtFull() + ","
                + "\"lod_adapters\":\"" + lodAdapters.statusLine() + "\","
                + "\"network_packets\":" + networkTracker.stats().totalPackets() + ","
                + "\"network_bytes\":" + networkTracker.stats().totalBytes() + ","
                + "\"incidents\":" + incidentRecorder.ring().incidents().size() + ","
                + "\"mixin_configs\":" + mixinIndexCollector.index().configs().size() + ","
                + "\"mixin_overlaps\":" + mixinIndexCollector.index().overlaps().size() + ","
                + "\"dropped_events\":" + recorder.droppedEvents()
                + "}";
        try {
            Files.writeString(file, json);
            return file;
        } catch (Exception e) {
            LOGGER.warn("[observatory] Could not write snapshot", e);
            return null;
        }
    }

    private static String num(double v) {
        return Double.isNaN(v) || Double.isInfinite(v) ? "null" : Double.toString(v);
    }

    public TickTracker tickTracker() {
        return tickTracker;
    }

    public MemoryTracker memoryTracker() {
        return memoryTracker;
    }

    public SessionRecorder recorder() {
        return recorder;
    }

    public ModAttribution modIndex() {
        return modIndex;
    }

    public WorldgenTracker worldgenTracker() {
        return worldgenTracker;
    }

    public FeatureTracker featureTracker() {
        return featureTracker;
    }

    public TicketTracker ticketTracker() {
        return ticketTracker;
    }

    public EntityTracker entityTracker() {
        return entityTracker;
    }

    public LodAdapters lodAdapters() {
        return lodAdapters;
    }

    public LifecycleWatcher lifecycleWatcher() {
        return lifecycleWatcher;
    }

    public RenderAdapters renderAdapters() {
        return renderAdapters;
    }

    public StartupTracker startupTracker() {
        return startupTracker;
    }

    public NetworkTracker networkTracker() {
        return networkTracker;
    }

    public IoTracker ioTracker() {
        return ioTracker;
    }

    public EventBusProfiler eventBusProfiler() {
        return eventBusProfiler;
    }

    public MixinIndexCollector mixinIndexCollector() {
        return mixinIndexCollector;
    }

    public IncidentRecorder incidentRecorder() {
        return incidentRecorder;
    }

    /** Current session directory, or null when no session has ever started. */
    public Path sessionDir() {
        if (recorder.sessionId() == null) {
            return null;
        }
        return gameDir.resolve("observatory").resolve("sessions").resolve(recorder.sessionId());
    }

    public Path gameDir() {
        return gameDir;
    }
}

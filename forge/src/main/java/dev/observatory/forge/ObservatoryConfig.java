package dev.observatory.forge;

import net.minecraftforge.common.ForgeConfigSpec;

/**
 * Forge configuration for Modpack Observatory.
 *
 * <p>Modes (see PROMPT_ORIGINAL §6):
 * <ul>
 *   <li>{@code OFF} — hooks disabled, no sampler, practically baseline.</li>
 *   <li>{@code PASSIVE} (default) — frame/tick counters, GC, memory,
 *       heartbeat, compact black-box. Target overhead &lt; 1%.</li>
 *   <li>{@code STANDARD} — adds CPU sampling aggregates and subsystem
 *       aggregates. Target overhead &lt; 3%.</li>
 *   <li>{@code INVESTIGATION} — finer sampling, selected traces.
 *       Target overhead &lt; 10%.</li>
 * </ul>
 *
 * <p>The mod never mutates other mods' configs and never applies fixes;
 * these values only tune its own observation.
 */
public final class ObservatoryConfig {
    public enum Mode {
        OFF,
        PASSIVE,
        STANDARD,
        INVESTIGATION
    }

    /**
     * Worldgen completeness policy (M4, prompt §4.6). A chunk that never
     * reaches {@code ChunkStatus.FULL} is incomplete; whether that is an
     * error depends on the policy: {@code STRICT} counts every incomplete
     * chunk, {@code LOD_APPROXIMATION} excuses chunks produced by a
     * declared LOD approximation (DH-style LOD data is not full vanilla
     * generation and must not be judged block-for-block), {@code LENIENT}
     * only counts chunks that stopped before {@code FEATURES}.
     */
    public enum CompletenessPolicy {
        STRICT,
        LOD_APPROXIMATION,
        LENIENT
    }

    public static final ForgeConfigSpec COMMON_SPEC;
    public static final ForgeConfigSpec CLIENT_SPEC;
    public static final ForgeConfigSpec SERVER_SPEC;

    public static final ForgeConfigSpec.EnumValue<Mode> MODE;
    public static final ForgeConfigSpec.IntValue SLOW_FRAME_THRESHOLD_MS;
    public static final ForgeConfigSpec.IntValue SLOW_TICK_THRESHOLD_MS;
    public static final ForgeConfigSpec.IntValue FRAME_BUDGET_MS;
    public static final ForgeConfigSpec.IntValue MAX_SESSION_MB;
    public static final ForgeConfigSpec.BooleanValue RECORD_FRAMES;
    public static final ForgeConfigSpec.IntValue BLACK_BOX_SECONDS;

    public static final ForgeConfigSpec.BooleanValue HUD_ENABLED;
    public static final ForgeConfigSpec.IntValue HUD_UPDATE_HZ;

    public static final ForgeConfigSpec.BooleanValue AUTO_RECORD_ON_WORLD_LOAD;

    // M4 — worldgen / tickets / entities / LOD (prompt §4.5–§4.6).
    public static final ForgeConfigSpec.IntValue WORLDGEN_MAX_TRACKED_CHUNKS;
    public static final ForgeConfigSpec.IntValue WORLDGEN_MAX_EVENTS_PER_SECOND;
    public static final ForgeConfigSpec.BooleanValue WORLDGEN_DEEP_TRACE;
    public static final ForgeConfigSpec.IntValue TICKET_GRACE_PERIOD_SECONDS;
    public static final ForgeConfigSpec.EnumValue<CompletenessPolicy> COMPLETENESS_POLICY;
    public static final ForgeConfigSpec.BooleanValue LOD_ADAPTERS_ENABLED;
    /** ConfigValue<String> — Forge 47.2.0 has no StringValue class; define(String, String) returns ConfigValue<String>. */
    public static final ForgeConfigSpec.ConfigValue<String> LOD_DISABLED_ADAPTERS;
    public static final ForgeConfigSpec.IntValue HEATMAP_TILE_SIZE_CHUNKS;
    public static final ForgeConfigSpec.BooleanValue EXPORT_ENTITY_POSITIONS;

    // M5 — memory / lifecycle / heap dumps (prompt §4.4).
    public static final ForgeConfigSpec.IntValue LIFECYCLE_GRACE_PERIOD_SECONDS;
    public static final ForgeConfigSpec.IntValue LIFECYCLE_GC_THRESHOLD;
    public static final ForgeConfigSpec.BooleanValue HEAP_DUMP_OPT_IN;
    public static final ForgeConfigSpec.IntValue HEAP_DUMP_MAX_MB;
    public static final ForgeConfigSpec.IntValue HEAP_DUMP_COOLDOWN_SECONDS;

    // M5 — GPU / GL / render adapters (prompt §4.2, client side).
    public static final ForgeConfigSpec.BooleanValue GL_LEDGER_ENABLED;
    public static final ForgeConfigSpec.BooleanValue TIMER_QUERIES_ENABLED;
    public static final ForgeConfigSpec.IntValue TIMER_QUERY_POOL_SIZE;
    public static final ForgeConfigSpec.BooleanValue GL_DEBUG_LABELS_ENABLED;
    public static final ForgeConfigSpec.BooleanValue RENDER_ADAPTERS_ENABLED;
    /** ConfigValue<String> — see LOD_DISABLED_ADAPTERS above. */
    public static final ForgeConfigSpec.ConfigValue<String> RENDER_DISABLED_ADAPTERS;

    // M6 — startup / network / I/O / EventBus / mixins / incidents (prompt §4.7–§4.10).
    public static final ForgeConfigSpec.BooleanValue STARTUP_TRACKING_ENABLED;
    public static final ForgeConfigSpec.BooleanValue NETWORK_TRACKING_ENABLED;
    public static final ForgeConfigSpec.IntValue NETWORK_SAMPLING_RATE;
    /** ConfigValue<String> — channel allowlist; currently has no effect because Forge's NetworkEvent exposes no channel (see NetworkTracker). Kept so the setting exists when attribution becomes available. */
    public static final ForgeConfigSpec.ConfigValue<String> NETWORK_CHANNEL_ALLOWLIST;
    public static final ForgeConfigSpec.BooleanValue IO_TRACKING_ENABLED;
    public static final ForgeConfigSpec.BooleanValue IO_LOG_SPAM_ENABLED;
    public static final ForgeConfigSpec.BooleanValue EVENTBUS_PROFILE_ENABLED;
    /** ConfigValue<String> — event types to profile (comma-separated, e.g. "TickEvent.ServerTickEvent"); empty = all self-reported. */
    public static final ForgeConfigSpec.ConfigValue<String> EVENTBUS_PROFILE_ALLOWLIST;
    public static final ForgeConfigSpec.IntValue EVENTBUS_PROFILE_MAX_SECONDS;
    public static final ForgeConfigSpec.BooleanValue MIXIN_INDEX_ENABLED;
    public static final ForgeConfigSpec.IntValue INCIDENT_FREEZE_THRESHOLD_MS;
    public static final ForgeConfigSpec.IntValue INCIDENT_RING_SECONDS;
    public static final ForgeConfigSpec.IntValue INCIDENT_DUMP_COOLDOWN_SECONDS;
    public static final ForgeConfigSpec.IntValue INCIDENT_DUMP_MAX_PER_HOUR;

    static {
        ForgeConfigSpec.Builder common = new ForgeConfigSpec.Builder();
        common.comment("Modpack Observatory — common settings (both sides)");
        MODE = common.comment("Observation mode: OFF, PASSIVE, STANDARD, INVESTIGATION. Default PASSIVE.")
                .defineEnum("mode", Mode.PASSIVE);
        SLOW_FRAME_THRESHOLD_MS = common.comment("Frames slower than this (ms) are recorded as incidents.")
                .defineInRange("slowFrameThresholdMs", 50, 1, 10_000);
        SLOW_TICK_THRESHOLD_MS = common.comment("Ticks slower than this (ms) are recorded as incidents.")
                .defineInRange("slowTickThresholdMs", 50, 1, 10_000);
        FRAME_BUDGET_MS = common.comment("Frame budget in ms used for HUD budget lines (16 = 60 FPS, 8 = 120 FPS).")
                .defineInRange("frameBudgetMs", 16, 1, 1_000);
        MAX_SESSION_MB = common.comment("Maximum on-disk size of one recorded session (MiB). Recording stops, never deletes, past this.")
                .defineInRange("maxSessionMb", 512, 16, 8_192);
        RECORD_FRAMES = common.comment("Record per-second frame aggregates and slow-frame incidents to the session file.")
                .define("recordFrames", true);
        BLACK_BOX_SECONDS = common.comment("Seconds of compact black-box history kept in memory (60-120 recommended).")
                .defineInRange("blackBoxSeconds", 120, 10, 3_600);
        // M4 — worldgen / tickets / entities / LOD. All safe defaults: Passive-compatible.
        WORLDGEN_MAX_TRACKED_CHUNKS = common.comment("Max chunks tracked for worldgen lifecycle/retention (oldest evicted past this, counted).")
                .defineInRange("worldgenMaxTrackedChunks", 8192, 1024, 65_536);
        WORLDGEN_MAX_EVENTS_PER_SECOND = common.comment("Cap on per-chunk worldgen events emitted per second in deep trace (0 disables per-chunk events).")
                .defineInRange("worldgenMaxEventsPerSecond", 100, 0, 1_000);
        WORLDGEN_DEEP_TRACE = common.comment("Emit per-chunk worldgen lifecycle events (STANDARD mode or above only). Off in Passive: only 1 Hz aggregates.")
                .define("worldgenDeepTrace", false);
        TICKET_GRACE_PERIOD_SECONDS = common.comment("Seconds a chunk may stay loaded before it is listed as a retention suspect (suspect only, never a confirmed leak).")
                .defineInRange("ticketGracePeriodSeconds", 600, 60, 86_400);
        COMPLETENESS_POLICY = common.comment("Worldgen completeness policy: STRICT, LOD_APPROXIMATION, LENIENT.")
                .defineEnum("completenessPolicy", CompletenessPolicy.STRICT);
        LOD_ADAPTERS_ENABLED = common.comment("Probe LOD/custom-generator adapters (Distant Horizons, SuperChunk, C2ME, ...) at setup. Adapters never call unverified APIs.")
                .define("lodAdaptersEnabled", true);
        LOD_DISABLED_ADAPTERS = common.comment("Comma-separated mod ids of LOD adapters to skip (e.g. \"distanthorizons,superchunk\"). Empty = none disabled.")
                .define("lodDisabledAdapters", "");
        HEATMAP_TILE_SIZE_CHUNKS = common.comment("Heatmap tile size in chunks (one tile = N x N chunks).")
                .defineInRange("heatmapTileSizeChunks", 32, 16, 128);
        EXPORT_ENTITY_POSITIONS = common.comment("Record chunk coordinates of joined entities (off by default; exact block positions are never recorded).")
                .define("exportEntityPositions", false);
        // M5 — memory / lifecycle / heap dumps. All safe defaults: Passive-compatible, dumps off.
        LIFECYCLE_GRACE_PERIOD_SECONDS = common.comment("Seconds an unloaded level/chunk/entity may stay reachable before it is listed as a retention SUSPECT (suspect only, never a confirmed leak).")
                .defineInRange("lifecycleGracePeriodSeconds", 300, 0, 86_400);
        LIFECYCLE_GC_THRESHOLD = common.comment("GC cycles that must pass after an unload before a still-reachable object becomes a suspect (combined with the grace period).")
                .defineInRange("lifecycleGcThreshold", 3, 0, 1_000);
        HEAP_DUMP_OPT_IN = common.comment("Allow manual heap dumps via /observatory memory dump (operator only, preflight + cooldown apply). Dumps are never automatic. WARNING: a raw .hprof is not reliably anonymisable.")
                .define("heapDumpOptIn", false);
        HEAP_DUMP_MAX_MB = common.comment("Maximum heap-dump size in MiB (quota; a larger estimated dump is refused).")
                .defineInRange("heapDumpMaxMb", 2048, 64, 65_536);
        HEAP_DUMP_COOLDOWN_SECONDS = common.comment("Minimum seconds between heap dumps.")
                .defineInRange("heapDumpCooldownSeconds", 3600, 60, 86_400);
        // M6 — startup / network / I/O / EventBus / mixins / incidents. All safe defaults: Passive-compatible.
        STARTUP_TRACKING_ENABLED = common.comment("Record startup phase timings (own mod bus + Forge bus). Phases before the mod's entrypoint stay unobserved.")
                .define("startupTrackingEnabled", true);
        NETWORK_TRACKING_ENABLED = common.comment("Count custom-payload packets (counts + bytes only, never payload content).")
                .define("networkTrackingEnabled", true);
        NETWORK_SAMPLING_RATE = common.comment("Packet sampling: 1 = count every packet; N = count every Nth packet (labelled sampled). Counting is cheap; sampling exists for very busy servers.")
                .defineInRange("networkSamplingRate", 1, 1, 1000);
        NETWORK_CHANNEL_ALLOWLIST = common.comment("Comma-separated channel ResourceLocations to track (e.g. \"mymod:channel\"). Empty = all. NOTE: currently has no effect — Forge's NetworkEvent exposes no channel, so all traffic is attributed to \"unknown\" until a verified attribution hook exists.")
                .define("networkChannelAllowlist", "");
        IO_TRACKING_ENABLED = common.comment("Count chunk/level I/O events (counts + dispatch time only; disk latency and bytes are not measured).")
                .define("ioTrackingEnabled", true);
        IO_LOG_SPAM_ENABLED = common.comment("Enable log-spam fingerprinting on lines fed explicitly to the tracker (no live Log4j hook is installed — its API is unverified on this VM; analysis runs on exported logs via the CLI).")
                .define("ioLogSpamEnabled", false);
        EVENTBUS_PROFILE_ENABLED = common.comment("Profile Observatory's own EventBus handlers (self-reported timings only; other mods' listeners are not enumerated).")
                .define("eventbusProfileEnabled", true);
        EVENTBUS_PROFILE_ALLOWLIST = common.comment("Event types to profile, comma-separated (e.g. \"TickEvent.ServerTickEvent\"). Empty = all self-reported handlers.")
                .define("eventbusProfileAllowlist", "");
        EVENTBUS_PROFILE_MAX_SECONDS = common.comment("Maximum seconds a profiling window runs after a recording starts (0 = unlimited for the session).")
                .defineInRange("eventbusProfileMaxSeconds", 0, 0, 86_400);
        MIXIN_INDEX_ENABLED = common.comment("Build the mixin/transformer index at setup (config declarations only; no Mixin classes are loaded).")
                .define("mixinIndexEnabled", true);
        INCIDENT_FREEZE_THRESHOLD_MS = common.comment("Heartbeat stall in ms that counts as a freeze while playing (stalls in menu/loading/paused are expected, never incidents).")
                .defineInRange("incidentFreezeThresholdMs", 5000, 500, 60_000);
        INCIDENT_RING_SECONDS = common.comment("Seconds of frame/tick history kept in the incident ring (bounded bytes).")
                .defineInRange("incidentRingSeconds", 120, 10, 3600);
        INCIDENT_DUMP_COOLDOWN_SECONDS = common.comment("Minimum seconds between incident thread dumps.")
                .defineInRange("incidentDumpCooldownSeconds", 300, 60, 86_400);
        INCIDENT_DUMP_MAX_PER_HOUR = common.comment("Maximum incident thread dumps per rolling hour.")
                .defineInRange("incidentDumpMaxPerHour", 6, 1, 60);
        COMMON_SPEC = common.build();

        ForgeConfigSpec.Builder client = new ForgeConfigSpec.Builder();
        client.comment("Modpack Observatory — client settings");
        HUD_ENABLED = client.comment("Show the in-game Observatory HUD.")
                .define("hudEnabled", true);
        HUD_UPDATE_HZ = client.comment("HUD refresh rate in Hz (2-5 recommended; the HUD never re-renders tables every frame).")
                .defineInRange("hudUpdateHz", 4, 1, 10);
        // M5 — GPU / GL / render adapters (client only).
        GL_LEDGER_ENABLED = client.comment("Enable the GL resource ledger (counts + estimated bytes + orphan suspects; per-object GL create/delete is not measured without a mixin — see README).")
                .define("glLedgerEnabled", true);
        TIMER_QUERIES_ENABLED = client.comment("Enable OpenGL timer queries for GPU level-render time (needs OpenGL 3.3; non-blocking, delayed reads; never glFinish).")
                .define("timerQueriesEnabled", true);
        TIMER_QUERY_POOL_SIZE = client.comment("Timer-query pool size (frames in flight). When full, frames are skipped and counted as dropped, never zero-filled.")
                .defineInRange("timerQueryPoolSize", 8, 2, 64);
        GL_DEBUG_LABELS_ENABLED = client.comment("Push KHR_debug labels around timed render spans (RenderDoc/Nsight). Off by default; needs GL_KHR_debug.")
                .define("glDebugLabelsEnabled", false);
        RENDER_ADAPTERS_ENABLED = client.comment("Probe render adapters (Embeddium, Oculus) at setup. Adapters never call unverified APIs.")
                .define("renderAdaptersEnabled", true);
        RENDER_DISABLED_ADAPTERS = client.comment("Comma-separated mod ids of render adapters to skip (e.g. \"oculus\"). Empty = none disabled.")
                .define("renderDisabledAdapters", "");
        CLIENT_SPEC = client.build();

        ForgeConfigSpec.Builder server = new ForgeConfigSpec.Builder();
        server.comment("Modpack Observatory — server settings");
        AUTO_RECORD_ON_WORLD_LOAD = server.comment("Start a recording session automatically when the server finishes loading a world.")
                .define("autoRecordOnWorldLoad", true);
        SERVER_SPEC = server.build();
    }

    private ObservatoryConfig() {
    }

    public static <T> T safeGet(ForgeConfigSpec spec, ForgeConfigSpec.ConfigValue<T> val) {
        return spec.isLoaded() ? val.get() : val.getDefault();
    }

    public static <T> T commonOrDefault(ForgeConfigSpec.ConfigValue<T> val) {
        return safeGet(COMMON_SPEC, val);
    }

    public static <T> T clientOrDefault(ForgeConfigSpec.ConfigValue<T> val) {
        return safeGet(CLIENT_SPEC, val);
    }

    public static <T> T serverOrDefault(ForgeConfigSpec.ConfigValue<T> val) {
        return safeGet(SERVER_SPEC, val);
    }

    public static boolean isEnabled() {
        return commonOrDefault(MODE) != Mode.OFF;
    }

    /** True when the current mode collects at least the given level. */
    public static boolean atLeast(Mode minimum) {
        return commonOrDefault(MODE).ordinal() >= minimum.ordinal();
    }
}

package dev.observatory.forge;

import java.nio.file.Files;
import java.nio.file.Path;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraftforge.event.RegisterCommandsEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;

/**
 * {@code /observatory} commands (see §5.1 of the master prompt).
 *
 * <p>Server-side commands, registered through
 * {@code RegisterCommandsEvent} — they run on the logical server, so they
 * work on a dedicated server, on an integrated server, and (for status/help)
 * for any player. Mutating commands ({@code start}, {@code stop},
 * {@code snapshot}, {@code export}) require operator permission level 2;
 * {@code status}, {@code mark} and {@code help} require level 0. On a
 * single-player world without cheats enabled the mutating commands will
 * correctly refuse with a permission message — that is intended, not a bug.
 *
 * <p>{@code open} cannot open a browser from the server; it prints the
 * local session path so the player can open it with the dashboard/CLI.
 * There is intentionally no {@code profile} / {@code incident} subcommand
 * yet — the prompt lists them as suggested, and unimplemented commands
 * must not be promised (see forge/README.md).
 *
 * <p>M5 commands: {@code /observatory memory status|histogram|leaks|dump}
 * and {@code /observatory gpu status|ledger}. {@code dump} is opt-in
 * (config {@code heapDumpOptIn}, default off), operator-only, and runs a
 * disk-space preflight plus a cooldown — a raw {@code .hprof} is not
 * reliably anonymisable, so the command says so before writing anything.
 *
 * <p>M6 commands: {@code /observatory startup} (waterfall),
 * {@code /observatory network} (packet aggregates, counts + bytes only),
 * {@code /observatory mixins [target]} (config-level index, overlap is
 * an indicator, never a confirmed conflict) and
 * {@code /observatory incidents [list|show <id>]} (ring + T-minus
 * context; thread dumps are taken automatically on freeze triggers,
 * rate-limited, and written into the session directory).
 */
public final class ObservatoryCommands {
    private static final int OP_LEVEL = 2;

    private static volatile long lastHeapDumpMs = -1;

    private final ObservatoryMod mod;

    public ObservatoryCommands(ObservatoryMod mod) {
        this.mod = mod;
    }

    @SubscribeEvent
    public void onRegisterCommands(RegisterCommandsEvent event) {
        CommandDispatcher<CommandSourceStack> dispatcher = event.getDispatcher();
        dispatcher.register(Commands.literal("observatory")
                .then(Commands.literal("status").executes(this::status))
                .then(Commands.literal("help").executes(this::help))
                .then(Commands.literal("start")
                        .requires(s -> s.hasPermission(OP_LEVEL))
                        .executes(this::start))
                .then(Commands.literal("stop")
                        .requires(s -> s.hasPermission(OP_LEVEL))
                        .executes(this::stop))
                .then(Commands.literal("mark")
                        .then(Commands.argument("text", StringArgumentType.greedyString())
                                .executes(this::mark)))
                .then(Commands.literal("snapshot")
                        .requires(s -> s.hasPermission(OP_LEVEL))
                        .executes(this::snapshot))
                .then(Commands.literal("export")
                        .requires(s -> s.hasPermission(OP_LEVEL))
                        .executes(this::exportSession))
                .then(Commands.literal("worldgen")
                        .then(Commands.literal("status").executes(this::worldgenStatus))
                        .then(Commands.literal("heatmap").executes(this::worldgenHeatmap))
                        .then(Commands.literal("tickets").executes(this::worldgenTickets))
                        .then(Commands.literal("completeness").executes(this::worldgenCompleteness)))
                .then(Commands.literal("memory")
                        .then(Commands.literal("status").executes(this::memoryStatus))
                        .then(Commands.literal("histogram").executes(this::memoryHistogram))
                        .then(Commands.literal("leaks").executes(this::memoryLeaks))
                        .then(Commands.literal("dump")
                                .requires(s -> s.hasPermission(OP_LEVEL))
                                .executes(this::memoryDump)))
                .then(Commands.literal("gpu")
                        .then(Commands.literal("status").executes(this::gpuStatus))
                        .then(Commands.literal("ledger").executes(this::gpuLedger)))
                .then(Commands.literal("startup").executes(this::startup))
                .then(Commands.literal("network").executes(this::network))
                .then(Commands.literal("mixins")
                        .executes(this::mixinsAll)
                        .then(Commands.argument("target", StringArgumentType.string())
                                .executes(this::mixinsTarget)))
                .then(Commands.literal("incidents")
                        .executes(this::incidentsList)
                        .then(Commands.literal("list").executes(this::incidentsList))
                        .then(Commands.literal("show")
                                .then(Commands.argument("id", StringArgumentType.string())
                                        .executes(this::incidentsShow))))
                .then(Commands.literal("open").executes(this::open)));
    }

    private int status(CommandContext<CommandSourceStack> ctx) {
        SessionRecorder recorder = mod.recorder();
        TickTracker.Snapshot server = mod.tickTracker().serverSnapshot();
        MemoryTracker.Snapshot mem = mod.memoryTracker().snapshot();
        CommandSourceStack src = ctx.getSource();
        src.sendSuccess(() -> Component.translatable("observatory.command.status"), false);
        src.sendSuccess(() -> Component.literal(String.format(
                "mode=%s recording=%s session=%s dropped=%d",
                ObservatoryConfig.MODE.get().name(),
                recorder.isRecording(),
                recorder.sessionId(),
                recorder.droppedEvents())), false);
        src.sendSuccess(() -> Component.literal(String.format(
                "server: MSPT mean=%.2f p95=%.2f p99=%.2f max=%.2f TPS=%.1f ticks=%d over50ms=%d",
                server.msptMean(), server.msptP95(), server.msptP99(), server.msptMax(),
                server.tps(), server.ticksSeen(), server.ticksOver50Ms())), false);
        src.sendSuccess(() -> Component.literal(String.format(
                "memory: heap=%.0f/%.0f MB (max %.0f), GC collections=%d time=%d ms, alloc=%.2f MB/s",
                mem.heapUsedMB(), mem.heapCommittedMB(), mem.heapMaxMB(),
                mem.gcCollections(), mem.gcTimeMs(), mem.allocationRateMBps())), false);
        src.sendSuccess(() -> Component.literal(String.format(
                "mods indexed: %d (spark=%s, distant_horizons=%s, oculus=%s, embeddium=%s)",
                mod.modIndex().size(),
                mod.modIndex().isPresent("spark"),
                mod.modIndex().isPresent("distanthorizons"),
                mod.modIndex().isPresent("oculus"),
                mod.modIndex().isPresent("embeddium"))), false);
        return 1;
    }

    private int help(CommandContext<CommandSourceStack> ctx) {
        ctx.getSource().sendSuccess(
                () -> Component.translatable("observatory.command.help"), false);
        return 1;
    }

    private int start(CommandContext<CommandSourceStack> ctx) {
        SessionRecorder recorder = mod.recorder();
        if (recorder.isRecording()) {
            ctx.getSource().sendFailure(Component.translatable("observatory.command.alreadyRecording"));
            return 0;
        }
        String id = recorder.start(mod.modIndex());
        if (id == null) {
            ctx.getSource().sendFailure(Component.literal("Observatory: could not start recording (see log)."));
            return 0;
        }
        mod.emitCapabilities();
        ctx.getSource().sendSuccess(
                () -> Component.translatable("observatory.command.started", id), true);
        return 1;
    }

    private int stop(CommandContext<CommandSourceStack> ctx) {
        SessionRecorder recorder = mod.recorder();
        if (!recorder.isRecording()) {
            ctx.getSource().sendFailure(Component.translatable("observatory.command.notRecording"));
            return 0;
        }
        Path dir = recorder.stop();
        ctx.getSource().sendSuccess(
                () -> Component.translatable("observatory.command.stopped",
                        dir == null ? "?" : dir.toString()), true);
        return 1;
    }

    private int mark(CommandContext<CommandSourceStack> ctx) {
        String text = StringArgumentType.getString(ctx, "text");
        mod.recorder().mark(text);
        ctx.getSource().sendSuccess(
                () -> Component.translatable("observatory.command.marked", text), false);
        return 1;
    }

    private int snapshot(CommandContext<CommandSourceStack> ctx) {
        Path dir = mod.writeSnapshot();
        if (dir == null) {
            ctx.getSource().sendFailure(Component.literal("Observatory: no active session to snapshot."));
            return 0;
        }
        ctx.getSource().sendSuccess(
                () -> Component.translatable("observatory.command.snapshot", dir.toString()), false);
        return 1;
    }

    private int exportSession(CommandContext<CommandSourceStack> ctx) {
        Path dir = mod.recorder().sessionId() == null ? null : mod.sessionDir();
        if (dir == null) {
            ctx.getSource().sendFailure(Component.translatable("observatory.command.notRecording"));
            return 0;
        }
        ctx.getSource().sendSuccess(
                () -> Component.translatable("observatory.command.exported", dir.toString()), false);
        return 1;
    }

    private int worldgenStatus(CommandContext<CommandSourceStack> ctx) {
        WorldgenStats.Snapshot s = mod.worldgenTracker().snapshot();
        FeatureTracker.Snapshot f = mod.featureTracker().snapshot();
        CommandSourceStack src = ctx.getSource();
        src.sendSuccess(() -> Component.translatable("observatory.command.worldgenStatus"), false);
        src.sendSuccess(() -> Component.literal(String.format(
                "worldgen: loaded now=%d total=%d unloaded=%d generated=%d chunks/s=%.1f",
                s.loadedNow(), s.loadedTotal(), s.unloadedTotal(), s.generatedTotal(),
                s.chunksPerSecond())), false);
        src.sendSuccess(() -> Component.literal(String.format(
                "duplicates: duplicate loads=%d executions=%d requests=%d | data loads=%d saves=%d watched=%d unwatched=%d",
                s.duplicateLoads(), f.duplicateExecutions(), f.totalRequests(),
                s.dataLoads(), s.dataSaves(), s.watchedTotal(), s.unwatchedTotal())), false);
        src.sendSuccess(() -> Component.literal(String.format(
                "per-status: %s | evicted chunks=%d dropped tiles=%d",
                s.perStatus(), s.evictedChunks(), s.droppedTiles())), false);
        src.sendSuccess(() -> Component.literal(
                "per-feature timing: not measured (" + FeatureTracker.capabilityGap() + ")"), false);
        src.sendSuccess(() -> Component.literal("LOD adapters: " + mod.lodAdapters().statusLine()), false);
        return 1;
    }

    private int worldgenHeatmap(CommandContext<CommandSourceStack> ctx) {
        WorldgenStats.Snapshot s = mod.worldgenTracker().snapshot();
        CommandSourceStack src = ctx.getSource();
        src.sendSuccess(() -> Component.translatable("observatory.command.worldgenHeatmap"), false);
        if (s.topTiles().isEmpty()) {
            src.sendSuccess(() -> Component.literal("no chunks loaded yet in this session."), false);
            return 1;
        }
        src.sendSuccess(() -> Component.literal(String.format(
                "heatmap tiles (%d-chunk tiles, top 10 by loads):",
                ObservatoryConfig.HEATMAP_TILE_SIZE_CHUNKS.get())), false);
        for (WorldgenStats.TileSummary tile : s.topTiles()) {
            src.sendSuccess(() -> Component.literal(String.format(
                    "  tile (%d, %d): %d loads",
                    tile.tileX(), tile.tileZ(), tile.loads())), false);
        }
        return 1;
    }

    private int worldgenTickets(CommandContext<CommandSourceStack> ctx) {
        long graceMs = ObservatoryConfig.TICKET_GRACE_PERIOD_SECONDS.get() * 1000L;
        TicketTracker.Snapshot s = mod.ticketTracker().snapshot(
                graceMs, System.currentTimeMillis());
        CommandSourceStack src = ctx.getSource();
        src.sendSuccess(() -> Component.translatable("observatory.command.worldgenTickets"), false);
        src.sendSuccess(() -> Component.literal(String.format(
                "tickets: loaded chunks=%d retained past grace (%ds)=%d oldest retained=%.1fs | total loaded=%d unloaded=%d evicted=%d",
                s.loadedChunks(), s.retainedCount(),
                ObservatoryConfig.TICKET_GRACE_PERIOD_SECONDS.get(),
                s.oldestRetainedAgeMs() / 1000.0,
                s.totalLoaded(), s.totalUnloaded(), s.evicted())), false);
        src.sendSuccess(() -> Component.literal(
                "retained chunks are SUSPECTS, not confirmed leaks — owner/type is unknown: "
                        + TicketTracker.capabilityGap()), false);
        for (TicketTracker.RetainedChunk r : s.oldestRetained()) {
            src.sendSuccess(() -> Component.literal(String.format(
                    "  %s chunk (%d, %d): retained %.1fs, owner=%s",
                    r.dimension(), r.chunkX(), r.chunkZ(), r.ageMs() / 1000.0, r.owner())), false);
        }
        return 1;
    }

    private int worldgenCompleteness(CommandContext<CommandSourceStack> ctx) {
        WorldgenStats.Snapshot s = mod.worldgenTracker().snapshot();
        ObservatoryConfig.CompletenessPolicy policy = ObservatoryConfig.COMPLETENESS_POLICY.get();
        CommandSourceStack src = ctx.getSource();
        src.sendSuccess(() -> Component.translatable("observatory.command.worldgenCompleteness"), false);
        src.sendSuccess(() -> Component.literal(String.format(
                "completeness (policy=%s): chunks at FULL=%d of %d loaded now; expected stages=%d (%s)",
                policy.name(), s.chunksAtFull(), s.loadedNow(),
                WorldgenStats.EXPECTED_STAGES.size(), WorldgenStats.EXPECTED_STAGES)), false);
        src.sendSuccess(() -> Component.literal(String.format(
                "highest status reached per tracked chunk: %s",
                mod.worldgenTracker().statusDistribution())), false);
        if (policy == ObservatoryConfig.CompletenessPolicy.LOD_APPROXIMATION) {
            src.sendSuccess(() -> Component.literal(
                    "LOD_APPROXIMATION: chunks produced by a declared LOD approximation are excused — "
                            + "LOD data is not full vanilla generation and is not judged block-for-block."), false);
        }
        src.sendSuccess(() -> Component.literal(
                "per-stage timing is not measured in this slice (no Forge event reports stage durations)."), false);
        return 1;
    }

    // ---- M5: memory / GPU ----

    private int memoryStatus(CommandContext<CommandSourceStack> ctx) {
        MemoryTracker.Snapshot mem = mod.memoryTracker().snapshot();
        CommandSourceStack src = ctx.getSource();
        src.sendSuccess(() -> Component.translatable("observatory.command.memoryStatus"), false);
        src.sendSuccess(() -> Component.literal(String.format(
                "heap: used=%.0f MB committed=%.0f MB max=%.0f MB | post-GC live set=%s MB | alloc=%s MB/s",
                mem.heapUsedMB(), mem.heapCommittedMB(), mem.heapMaxMB(),
                fmt(mem.heapUsedAfterGcMB()), fmtAlloc(mem.allocationRateMBps()))), false);
        src.sendSuccess(() -> Component.literal(String.format(
                "non-heap: %.0f MB | metaspace %.0f/%.0f MB | code cache %s MB | classes loaded=%d unloaded=%d",
                mem.nonHeapUsedMB(), mem.metaspaceUsedMB(), mem.metaspaceCommittedMB(),
                fmt(mem.codeCacheUsedMB()), mem.loadedClassCount(), mem.unloadedClassCount())), false);
        src.sendSuccess(() -> Component.literal(String.format(
                "direct %.0f MB | mapped %s MB | RSS %s MB (Linux /proc only) | system total %.0f MB free %s MB | NMT=%s",
                mem.directUsedMB(), fmt(mem.mappedUsedMB()), fmt(mem.rssMB()),
                mem.systemTotalMB(), fmt(mem.systemFreeMB()), mem.nmtStatus())), false);
        src.sendSuccess(() -> Component.literal(String.format(
                "GC: collections=%d time=%d ms overhead=%s%% last cause=%s (%d ms)",
                mem.gcCollections(), mem.gcTimeMs(), fmt(mem.gcOverheadPct()),
                mem.lastGcCause() == null ? "none yet" : mem.lastGcCause(), mem.lastGcDurationMs())), false);
        if (!mem.gcCauses().isEmpty()) {
            StringBuilder causes = new StringBuilder("GC causes: ");
            for (MemoryTracker.GcCauseInfo c : mem.gcCauses()) {
                causes.append(c.cause()).append('=').append(c.collections()).append(' ');
            }
            src.sendSuccess(() -> Component.literal(causes.toString()), false);
        }
        src.sendSuccess(() -> Component.literal(
                "heap committed is NOT RSS; heap used is NOT retained size. Retained size needs MAT/Jifa on a heap dump."), false);
        return 1;
    }

    private int memoryHistogram(CommandContext<CommandSourceStack> ctx) {
        MemoryTracker.Snapshot mem = mod.memoryTracker().snapshot();
        CommandSourceStack src = ctx.getSource();
        src.sendSuccess(() -> Component.translatable("observatory.command.memoryHistogram"), false);
        src.sendSuccess(() -> Component.literal(String.format(
                "memory-pool histogram (MiB): heap used %.0f | heap committed %.0f | non-heap %.0f | metaspace %.0f | code cache %s | direct %.0f | mapped %s | RSS %s",
                mem.heapUsedMB(), mem.heapCommittedMB(), mem.nonHeapUsedMB(),
                mem.metaspaceUsedMB(), fmt(mem.codeCacheUsedMB()), mem.directUsedMB(),
                fmt(mem.mappedUsedMB()), fmt(mem.rssMB()))), false);
        src.sendSuccess(() -> Component.literal(
                "This is a POOL histogram, not a class histogram. A per-class histogram needs a heap walk: "
                        + "run `jcmd <pid> GC.class_histogram` (live JVM, pauses briefly) or import a heap dump in MAT/Jifa. "
                        + "Retained size / dominator tree are not computed here — see " + MemoryTracker.capabilityGap()), false);
        return 1;
    }

    private int memoryLeaks(CommandContext<CommandSourceStack> ctx) {
        LifecycleWatcher.Snapshot snap = mod.lifecycleWatcher().snapshot();
        CommandSourceStack src = ctx.getSource();
        src.sendSuccess(() -> Component.translatable("observatory.command.memoryLeaks"), false);
        src.sendSuccess(() -> Component.literal(String.format(
                "lifecycle: watched=%d collected=%d suspects=%d dropped=%d reloads=%d (grace=%ds, GC threshold=%d)",
                snap.watched(), snap.collected(), snap.suspects(), snap.dropped(), snap.reloads(),
                ObservatoryConfig.LIFECYCLE_GRACE_PERIOD_SECONDS.get(),
                ObservatoryConfig.LIFECYCLE_GC_THRESHOLD.get())), false);
        if (snap.suspects() == 0) {
            src.sendSuccess(() -> Component.literal("no retention suspects right now."), false);
            return 1;
        }
        long gcCount = mod.memoryTracker().snapshot().gcCollections();
        for (LifecycleWatcher.Suspect s : mod.lifecycleWatcher().sample(gcCount, System.currentTimeMillis())) {
            src.sendSuccess(() -> Component.literal(String.format(
                    "  SUSPECT (not confirmed): %s %s [%s] — %s",
                    s.category().name().toLowerCase(), s.label(), s.dimension(), s.evidence())), false);
        }
        src.sendSuccess(() -> Component.literal(
                "A suspect is evidence for a heap dump + MAT path-to-GC-roots, not a leak diagnosis on its own."), false);
        return 1;
    }

    private int memoryDump(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack src = ctx.getSource();
        MemoryTracker.Snapshot mem = mod.memoryTracker().snapshot();
        Path dir = mod.gameDir().resolve("observatory").resolve("diagnostics");
        try {
            Files.createDirectories(dir);
            long freeBytes = Files.getFileStore(dir).getUsableSpace();
            long heapMaxBytes = (long) (mem.heapMaxMB() * 1024 * 1024);
            HeapDumpGate.Verdict v = HeapDumpGate.check(
                    ObservatoryConfig.HEAP_DUMP_OPT_IN.get(), heapMaxBytes,
                    ObservatoryConfig.HEAP_DUMP_MAX_MB.get() * 1024L * 1024L,
                    freeBytes, System.currentTimeMillis(), lastHeapDumpMs,
                    ObservatoryConfig.HEAP_DUMP_COOLDOWN_SECONDS.get() * 1000L);
            if (!v.allowed()) {
                src.sendFailure(Component.literal("Observatory heap dump refused: " + v.reason()));
                return 0;
            }
            src.sendSuccess(() -> Component.literal(
                    "WARNING: writing a heap dump now — the JVM will pause briefly and the raw .hprof "
                            + "is not reliably anonymisable (it can contain names, chat and coordinates)."), false);
            Path file = dir.resolve("heap-" + System.currentTimeMillis() + ".hprof");
            com.sun.management.HotSpotDiagnosticMXBean hs =
                    java.lang.management.ManagementFactory.getPlatformMXBean(
                            com.sun.management.HotSpotDiagnosticMXBean.class);
            hs.dumpHeap(file.toString(), true);
            lastHeapDumpMs = System.currentTimeMillis();
            src.sendSuccess(() -> Component.translatable("observatory.command.memoryDumped", file.toString()), false);
            return 1;
        } catch (Exception e) {
            src.sendFailure(Component.literal("Observatory heap dump failed: " + e.getMessage()));
            return 0;
        }
    }

    private int gpuStatus(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack src = ctx.getSource();
        src.sendSuccess(() -> Component.translatable("observatory.command.gpuStatus"), false);
        src.sendSuccess(() -> Component.literal(
                "active renderer: " + mod.renderAdapters().activeRenderer()
                        + " (" + mod.renderAdapters().statusLine() + ")"), false);
        src.sendSuccess(() -> Component.literal(
                "GPU time: see the client HUD / gpu.query events (timer queries run on the client only; "
                        + "a dedicated server has no GL context and reports not measured)."), false);
        src.sendSuccess(() -> Component.literal(
                "VRAM: not measured — no NVML / WDDM per-process VRAM API is bundled; "
                        + "global VRAM is not Minecraft's VRAM. GL ledger totals are estimates, never VRAM."), false);
        return 1;
    }

    private int gpuLedger(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack src = ctx.getSource();
        src.sendSuccess(() -> Component.translatable("observatory.command.gpuLedger"), false);
        src.sendSuccess(() -> Component.literal(
                "GL ledger runs on the client only (no GL context on a dedicated server). "
                        + "Use this command on the client, or read the gpu.resource events in the session file."), false);
        return 1;
    }

    // ---- M6 ----

    private int startup(CommandContext<CommandSourceStack> ctx) {
        dev.observatory.forge.StartupWaterfall w = mod.startupTracker().waterfall();
        double total = w.totalObservedMs(System.nanoTime());
        StringBuilder sb = new StringBuilder("Startup (observed ")
                .append(Double.isNaN(total) ? "n/a" : String.format("%.0f", total)).append("ms, ")
                .append(w.isWarm() ? "warm start" : "cold start").append(")");
        for (dev.observatory.forge.StartupWaterfall.Phase p : w.phases()) {
            if (p.unobserved()) {
                sb.append("\n  ").append(p.name()).append(": unobserved (before mod entrypoint)");
            } else if (p.endNs() == null) {
                sb.append("\n  ").append(p.name()).append(": running…");
            } else {
                sb.append("\n  ").append(p.name()).append(": ")
                        .append(String.format("%.1f", p.durationMs())).append("ms");
            }
        }
        reply(ctx, sb.toString());
        return 1;
    }

    private int network(CommandContext<CommandSourceStack> ctx) {
        dev.observatory.forge.PacketStats s = mod.networkTracker().stats();
        StringBuilder sb = new StringBuilder("Network (counts + bytes only — never payload; ")
                .append("sampling 1:").append(ObservatoryConfig.NETWORK_SAMPLING_RATE.get())
                .append(", sampled-out ").append(mod.networkTracker().sampledOut()).append(")");
        sb.append("\n  total: ").append(s.totalPackets()).append(" packets, ")
                .append(s.totalBytes()).append(" bytes (login: ")
                .append(s.loginPackets()).append(" packets, ")
                .append(s.loginBytes()).append(" bytes)");
        for (dev.observatory.forge.PacketStats.ChannelStats c : s.snapshot()) {
            sb.append("\n  ").append(c.key().channel()).append("/").append(c.key().direction())
                    .append(" [").append(c.key().phase()).append("]")
                    .append(": ").append(c.count()).append(" pkts, ")
                    .append(c.bytesTotal()).append(" B, ")
                    .append(String.format("%.0f", s.packetsPerSecond(c.key()))).append(" pkts/s");
        }
        for (dev.observatory.forge.PacketStats.ChannelStats suspect : s.spamSuspects(100)) {
            sb.append("\n  spam suspect: ").append(suspect.key().channel())
                    .append("/").append(suspect.key().direction())
                    .append(" (").append(String.format("%.0f", s.packetsPerSecond(suspect.key())))
                    .append(" pkts/s)");
        }
        reply(ctx, sb.toString());
        return 1;
    }

    private int mixinsAll(CommandContext<CommandSourceStack> ctx) {
        return mixins(ctx, null);
    }

    private int mixinsTarget(CommandContext<CommandSourceStack> ctx) {
        return mixins(ctx, StringArgumentType.getString(ctx, "target"));
    }

    private int mixins(CommandContext<CommandSourceStack> ctx, String target) {
        dev.observatory.forge.MixinIndex idx = mod.mixinIndexCollector().index();
        StringBuilder sb = new StringBuilder("Mixin index (config-level only — injection detail unsupported; ")
                .append("overlaps are indicators, never confirmed conflicts)");
        sb.append("\n  configs: ").append(idx.configs().size())
                .append("  classes: ").append(idx.totalMixinClasses())
                .append("  overlaps: ").append(idx.overlaps().size());
        for (dev.observatory.forge.MixinIndex.Overlap o : idx.overlaps()) {
            if (target != null && !o.subject().contains(target)
                    && o.configs().stream().noneMatch(c -> c.contains(target))) {
                continue;
            }
            sb.append("\n  ").append(o.kind()).append(": ").append(o.subject())
                    .append(" in ").append(o.configs()).append(" — ").append(o.note());
        }
        if (target != null) {
            boolean any = false;
            for (dev.observatory.forge.MixinIndex.MixinConfig c : idx.configs()) {
                if (c.configFile().contains(target) || c.modId().equalsIgnoreCase(target)) {
                    any = true;
                    sb.append("\n  ").append(c.modId()).append(": ").append(c.configFile())
                            .append(" (").append(c.mixinClasses().size()).append(" classes, side ")
                            .append(c.side()).append(")");
                }
            }
            if (!any && idx.overlaps().isEmpty()) {
                sb.append("\n  no config or overlap matches \"").append(target).append("\"");
            }
        }
        for (String skipped : idx.skipped()) {
            sb.append("\n  skipped: ").append(skipped);
        }
        reply(ctx, sb.toString());
        return 1;
    }

    private int incidentsList(CommandContext<CommandSourceStack> ctx) {
        dev.observatory.forge.IncidentRing ring = mod.incidentRecorder().ring();
        StringBuilder sb = new StringBuilder("Incidents: ").append(ring.incidents().size())
                .append(" (ring samples now: ").append(ring.ringSize())
                .append("; freeze threshold ")
                .append(ObservatoryConfig.INCIDENT_FREEZE_THRESHOLD_MS.get()).append("ms)");
        for (dev.observatory.forge.IncidentRing.Incident in : ring.incidents()) {
            sb.append("\n  #").append(in.id()).append(" ").append(in.kind())
                    .append(" ").append(in.confidence()).append("/").append(in.severity())
                    .append(" — ").append(in.summary());
        }
        if (mod.incidentRecorder().lastDumpPath() != null) {
            sb.append("\n  last thread dump: ").append(mod.incidentRecorder().lastDumpPath());
        }
        reply(ctx, sb.toString());
        return 1;
    }

    private int incidentsShow(CommandContext<CommandSourceStack> ctx) {
        String idText = StringArgumentType.getString(ctx, "id");
        long id;
        try {
            id = Long.parseLong(idText);
        } catch (NumberFormatException e) {
            reply(ctx, "incidents show: expected a numeric id, got \"" + idText + "\"");
            return 0;
        }
        dev.observatory.forge.IncidentRing ring = mod.incidentRecorder().ring();
        dev.observatory.forge.IncidentRing.Incident in = ring.incidentById(id);
        if (in == null) {
            reply(ctx, "no incident #" + id + " — use /observatory incidents list");
            return 0;
        }
        StringBuilder sb = new StringBuilder("Incident #").append(in.id())
                .append(" ").append(in.kind())
                .append(" (").append(in.confidence()).append("/").append(in.severity()).append(")");
        sb.append("\n  summary: ").append(in.summary());
        sb.append("\n  evidence: ").append(in.evidence());
        sb.append("\n  T-minus: ").append(in.tMinus());
        reply(ctx, sb.toString());
        return 1;
    }

    private static String fmt(double v) {
        return Double.isNaN(v) || Double.isInfinite(v) ? "n/a" : String.format("%.1f", v);
    }

    /** M6 — one literal chat line (multi-line strings are one message with \n). */
    private static void reply(CommandContext<CommandSourceStack> ctx, String text) {
        ctx.getSource().sendSuccess(() -> Component.literal(text), false);
    }

    private static String fmtAlloc(double v) {
        return Double.isNaN(v) || Double.isInfinite(v) ? "n/a" : String.format("%.2f", v);
    }

    private int open(CommandContext<CommandSourceStack> ctx) {
        Path dir = mod.sessionDir();
        ctx.getSource().sendSuccess(() -> Component.literal(
                dir == null
                        ? "Observatory: no session yet. Use /observatory start first."
                        : "Observatory session folder: " + dir
                                + " — open it with the dashboard or CLI (no remote UI is bundled in the mod)."),
                false);
        return 1;
    }
}

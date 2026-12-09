package dev.observatory.forge.client;

import dev.observatory.forge.MemoryTracker;
import dev.observatory.forge.ObservatoryConfig;
import dev.observatory.forge.ObservatoryMod;
import dev.observatory.forge.EntityTracker;
import dev.observatory.forge.TickTracker;
import dev.observatory.forge.WorldgenStats;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraftforge.client.event.RenderGuiEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;

/**
 * Client-only in-game HUD (see §5.1 of the master prompt).
 *
 * <p>Rendered from {@code RenderGuiEvent.Post} with a {@code GuiGraphics}.
 * Data refreshes at the configured HUD rate (default 4 Hz, allowed 2–5 Hz
 * by design; the config clamps 1–10 Hz) — the HUD never rebuilds tables
 * every frame and never draws large lists. It shows: FPS, frametime
 * (p50/p95) and 1% low, MSPT/TPS, heap, post-GC live set, RSS, allocation
 * rate, GC count/overhead, GPU level-render time from timer queries (when
 * measured), GL ledger totals and the active renderer. VRAM is shown as
 * {@code n/a} — no per-process VRAM API is bundled, and ledger estimates
 * are never presented as VRAM.
 *
 * <p>A tiny frametime sparkline is drawn from the last 60 frame intervals
 * (pre-allocated array, no allocation in the render path beyond the
 * cached lines array rebuilt at the HUD refresh rate).
 */
public final class ObservatoryHud {
    private static final int MAX_LINES = 16;
    private static final int SPARKLINE_SAMPLES = 60;
    private static final int SPARKLINE_WIDTH = 120;
    private static final int SPARKLINE_HEIGHT = 18;

    private static volatile boolean visibleOverride = false;

    private final ObservatoryMod mod;
    private final FrameTracker frameTracker;

    private long lastUpdateNs = -1;
    private String[] lines = new String[0];
    private final double[] sparkline = new double[SPARKLINE_SAMPLES];
    private int sparkHead;

    public ObservatoryHud(ObservatoryMod mod, FrameTracker frameTracker) {
        this.mod = mod;
        this.frameTracker = frameTracker;
    }

    /** Toggles the HUD on/off (F9 by default). Persists only for the session. */
    public static boolean toggle() {
        visibleOverride = !visibleOverride;
        return visibleOverride;
    }

    @SubscribeEvent
    public void onRenderGui(RenderGuiEvent.Post event) {
        if (!visibleOverride || !ObservatoryConfig.clientOrDefault(ObservatoryConfig.HUD_ENABLED)
                || !ObservatoryConfig.isEnabled()) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null) {
            return; // Only draw in-world, not in menus.
        }
        long now = System.nanoTime();
        long intervalNs = 1_000_000_000L / Math.max(1, ObservatoryConfig.clientOrDefault(ObservatoryConfig.HUD_UPDATE_HZ));
        if (lastUpdateNs < 0 || now - lastUpdateNs >= intervalNs) {
            refreshLines();
            lastUpdateNs = now;
        }
        GuiGraphics gfx = event.getGuiGraphics();
        int x = 6;
        int y = 6;
        // Semi-transparent background panel.
        int height = 6 + lines.length * 10 + SPARKLINE_HEIGHT + 8;
        int width = 220;
        gfx.fill(x - 2, y - 2, x + width, y + height, 0xB0000000);
        for (int i = 0; i < lines.length; i++) {
            gfx.drawString(mc.font, lines[i], x + 2, y + 2 + i * 10, 0xFFFFFF);
        }
        drawSparkline(gfx, x + 2, y + 2 + lines.length * 10 + 2);
    }

    private void refreshLines() {
        FrameTracker.Snapshot frame = frameTracker.snapshot();
        TickTracker.Snapshot server = mod.tickTracker().serverSnapshot();
        MemoryTracker.Snapshot mem = mod.memoryTracker().snapshot();
        WorldgenStats.Snapshot wg = mod.worldgenTracker().snapshot();
        EntityTracker.Snapshot entities = mod.entityTracker().snapshot();
        String[] next = new String[MAX_LINES];
        next[0] = String.format("Observatory  %s  %s",
                mod.recorder().isRecording() ? "● REC " + shortId(mod.recorder().sessionId()) : "○ idle",
                ObservatoryConfig.commonOrDefault(ObservatoryConfig.MODE).name());
        next[1] = String.format("FPS %s  frame p50 %sms p95 %sms",
                fmt(frame.fps()), fmt(frame.frameP50Ms()), fmt(frame.frameP95Ms()));
        next[2] = String.format("1%% low %sms  max %sms  budget %dms",
                fmt(frame.frameOnePercentLowMs()), fmt(frame.frameMaxMs()),
                ObservatoryConfig.commonOrDefault(ObservatoryConfig.FRAME_BUDGET_MS));
        next[3] = String.format("level render p50 %sms  client tick p95 %sms",
                fmt(frame.levelRenderP50Ms()), fmt(frame.clientTickP95Ms()));
        next[4] = String.format("server MSPT %s (p95 %s)  TPS %s",
                fmt(server.msptMean()), fmt(server.msptP95()), fmt(server.tps()));
        next[5] = String.format("heap %.0f/%.0f MB  liveGC %s  RSS %s  alloc %s MB/s",
                mem.heapUsedMB(), mem.heapMaxMB(), fmt(mem.heapUsedAfterGcMB()),
                fmt(mem.rssMB()), fmtAlloc(mem.allocationRateMBps()));
        next[6] = String.format("GC %d collections, %d ms (overhead %s%%)  direct %s MB  mapped %s MB",
                mem.gcCollections(), mem.gcTimeMs(), fmt(mem.gcOverheadPct()),
                fmt(mem.directUsedMB()), fmt(mem.mappedUsedMB()));
        next[7] = String.format("GPU level %sms (p95 %s)  VRAM n/a  dropped=%d",
                fmt(gpuLastMs()), fmt(gpuP95Ms()), mod.recorder().droppedEvents());
        next[8] = String.format("worldgen %s chunks/s  loaded %d  dup %d  at FULL %d",
                fmt(wg.chunksPerSecond()), wg.loadedNow(), wg.duplicateLoads(), wg.chunksAtFull());
        next[9] = String.format("entities live %s  LOD backlog: %s",
                entities.topTypes().isEmpty() ? "n/a" : entities.topTypes().get(0).registryId()
                        + " x" + entities.topTypes().get(0).count(),
                lodBacklog());
        next[10] = "LOD: " + mod.lodAdapters().statusLine();
        next[11] = "F9 HUD  •  F8 mark  •  /observatory help";
        next[12] = "GL ledger: " + glLedgerLine();
        next[13] = "renderer: " + mod.renderAdapters().activeRenderer()
                + "  lifecycle suspects: " + mod.lifecycleWatcher().snapshot().suspects();
        next[14] = "startup: " + startupLine()
                + "  net: " + netLine() + "  io: " + ioLine();
        next[15] = "incidents: " + mod.incidentRecorder().ring().incidents().size()
                + "  mixins: " + mod.mixinIndexCollector().index().configs().size()
                + " configs/" + mod.mixinIndexCollector().index().overlaps().size()
                + " overlaps  eventbus: " + eventbusLine();
        lines = next;
        if (!Double.isNaN(frame.frameP50Ms())) {
            sparkline[sparkHead] = frame.frameP50Ms();
            sparkHead = (sparkHead + 1) % SPARKLINE_SAMPLES;
        }
    }

    private void drawSparkline(GuiGraphics gfx, int x, int y) {
        double budget = ObservatoryConfig.commonOrDefault(ObservatoryConfig.FRAME_BUDGET_MS);
        gfx.fill(x, y, x + SPARKLINE_WIDTH, y + SPARKLINE_HEIGHT, 0xFF202020);
        // Budget line (16.7 ms default) in amber.
        int budgetY = y + SPARKLINE_HEIGHT - (int) Math.min(SPARKLINE_HEIGHT, budget / 50.0 * SPARKLINE_HEIGHT) - 1;
        gfx.fill(x, budgetY, x + SPARKLINE_WIDTH, budgetY + 1, 0xFFFFAA00);
        for (int i = 0; i < SPARKLINE_SAMPLES; i++) {
            double v = sparkline[(sparkHead + i) % SPARKLINE_SAMPLES];
            if (v <= 0) {
                continue;
            }
            int h = (int) Math.min(SPARKLINE_HEIGHT, v / 50.0 * SPARKLINE_HEIGHT);
            int px = x + i * SPARKLINE_WIDTH / SPARKLINE_SAMPLES;
            int color = v > budget ? 0xFFFF5555 : 0xFF55FF55;
            gfx.fill(px, y + SPARKLINE_HEIGHT - h, px + 1, y + SPARKLINE_HEIGHT, color);
        }
    }

    private static String fmt(double v) {
        return Double.isNaN(v) || Double.isInfinite(v) ? "n/a" : String.format("%.1f", v);
    }

    /** LOD backlog across adapters, or "n/a (not measured)" when no adapter reports one. */
    private String lodBacklog() {
        Long backlog = mod.lodAdapters().totalBacklog();
        return backlog == null ? "n/a (not measured)" : backlog.toString();
    }

    /** Last GPU level-render time in ms, or NaN when timer queries have not produced a sample yet. */
    private double gpuLastMs() {
        GpuTimerQueries q = ObservatoryClient.gpuTimerQueries();
        if (q == null) {
            return Double.NaN;
        }
        return q.snapshot().lastGpuMs();
    }

    private double gpuP95Ms() {
        GpuTimerQueries q = ObservatoryClient.gpuTimerQueries();
        if (q == null) {
            return Double.NaN;
        }
        return q.snapshot().gpuP95Ms();
    }

    /** GL ledger one-liner: registered textures (if sampled), estimated bytes, orphan suspects. */
    private String glLedgerLine() {
        GlLedgerTracker ledger = ObservatoryClient.glLedger();
        if (ledger == null) {
            return "n/a (disabled)";
        }
        GlLedgerTracker.Snapshot s = ledger.snapshot();
        String textures = s.registeredTextureCount() == null ? "n/a" : s.registeredTextureCount().toString();
        return String.format("textures %s  est %.0f MB (peak %.0f)  orphans %d  epoch %d",
                textures, s.totalEstimatedBytes() / (1024.0 * 1024.0),
                s.peakEstimatedBytes() / (1024.0 * 1024.0), s.orphanCount(), s.epoch());
    }

    private static String fmtAlloc(double v) {
        return Double.isNaN(v) || Double.isInfinite(v) ? "n/a" : String.format("%.2f", v);
    }

    /** M6 — current/last startup phase, or "done" once load-complete ended. */
    private String startupLine() {
        dev.observatory.forge.StartupWaterfall w = mod.startupTracker().waterfall();
        for (dev.observatory.forge.StartupWaterfall.Phase p : w.phases()) {
            if (!p.unobserved() && p.endNs() == null) {
                return p.name() + "…";
            }
        }
        dev.observatory.forge.StartupWaterfall.Phase done = w.phase("load-complete");
        return done != null && done.endNs() != null ? "done" : "n/a";
    }

    /** M6 — packets/s + bytes/s over the 60 s window (channel attribution is not measured). */
    private String netLine() {
        dev.observatory.forge.PacketStats s = mod.networkTracker().stats();
        long total = s.totalPackets();
        if (total == 0) {
            return "n/a";
        }
        double pkts = 0;
        double bytes = 0;
        for (dev.observatory.forge.PacketStats.ChannelStats c : s.snapshot()) {
            pkts += s.packetsPerSecond(c.key());
            bytes += s.bytesPerSecond(c.key());
        }
        return String.format("%.0f pkts/s %.0f B/s", pkts, bytes);
    }

    /** M6 — chunk/level I/O ops in this session (disk latency/bytes not measured). */
    private String ioLine() {
        long ops = 0;
        for (dev.observatory.forge.IoStats.SubsystemStats s : mod.ioTracker().stats().snapshot()) {
            ops += s.ops();
        }
        return ops + " ops";
    }

    /** M6 — heaviest self-reported EventBus listener, or "n/a" when nothing was timed yet. */
    private String eventbusLine() {
        java.util.List<dev.observatory.forge.EventBusProfiler.ListenerStats> heavy =
                mod.eventBusProfiler().heaviest(1);
        if (heavy.isEmpty()) {
            return "n/a";
        }
        dev.observatory.forge.EventBusProfiler.ListenerStats h = heavy.get(0);
        return h.eventType() + " " + String.format("%.1f", h.totalMs()) + "ms";
    }

    private static String shortId(String id) {
        return id == null ? "" : id.substring(0, Math.min(8, id.length()));
    }
}

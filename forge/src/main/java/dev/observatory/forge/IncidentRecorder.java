package dev.observatory.forge;

import java.lang.management.ManagementFactory;
import java.lang.management.ThreadInfo;
import java.lang.management.ThreadMXBean;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicBoolean;

import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;

/**
 * In-game incident capture (M6, prompt §4.10). Event-based, zero mixins.
 *
 * <p>What it does:
 * <ul>
 *   <li>Installs a <i>chained</i> uncaught-exception handler: the previous
 *       handler (if any) is still called, so crash reporting is never
 *       suppressed. The handler only records (kind, thread, first line of
 *       the message, T-minus context) into the ring and emits an
 *       {@code incident.exception} event — {@code OutOfMemoryError}
 *       becomes {@code incident.oom}. No large allocations in the
 *       handler: no thread dump, no heap walk, no string building beyond
 *       a capped first line.</li>
 *   <li>Cross-thread heartbeat: server ticks update the server
 *       heartbeat, render ticks (client) update the render heartbeat.
 *       A daemon monitor thread (500 ms, started on recording start,
 *       stopped on recording stop) checks each heartbeat against the
 *       other side and against the freeze threshold. A stall while the
 *       expected state is menu/loading/paused/suspended is
 *       {@code EXPECTED} and is not an incident; the same stall while
 *       playing is {@code incident.freeze} (confidence
 *       {@code probable} — a stall alone is not proof of the cause).
 *       The monitor never joins a stuck thread, never kills or restarts
 *       the game.</li>
 *   <li>Deadlock check on a freeze trigger:
 *       {@code ThreadMXBean.findDeadlockedThreads()} — a found cycle is
 *       {@code incident.deadlock} with the thread names; no cycle means
 *       the freeze is reported without a deadlock claim. Idle workers
 *       are never reported as deadlocked.</li>
 *   <li>Thread dumps: manual (via command) or on a freeze trigger,
 *       rate-limited by {@link IncidentRing#allowThreadDump} (cooldown +
 *       per-hour cap), written as a bounded text file into the session
 *       directory, never into the event stream.</li>
 * </ul>
 *
 * <p>What it does NOT do: there is no verifiable Forge event for crash
 * report generation, so a native crash / hard kill is captured only by
 * the external watchdog (last durable window + manifest) — this class
 * records that gap as a capability, and the last part of a native crash
 * may be lost. It never restarts or kills the game.
 */
public final class IncidentRecorder {
    private final SessionRecorder recorder;
    private final IncidentRing ring;
    private final ThreadMXBean threadBean = ManagementFactory.getThreadMXBean();

    private volatile long serverHeartbeatNs = -1;
    private volatile long renderHeartbeatNs = -1;
    private volatile IncidentRing.ExpectedState expectedState = IncidentRing.ExpectedState.PLAYING;
    private volatile long freezeThresholdMs = 5_000;
    private volatile long dumpCooldownMs = 300_000;
    private volatile int dumpMaxPerHour = 6;
    private volatile Path lastDumpPath;
    private volatile boolean enabled = true;
    private volatile boolean handlerInstalled;
    private volatile Thread monitorThread;
    private final AtomicBoolean monitorRunning = new AtomicBoolean();

    public IncidentRecorder(SessionRecorder recorder, int ringCapacity) {
        this.recorder = recorder;
        this.ring = new IncidentRing(ringCapacity);
    }

    public IncidentRing ring() {
        return ring;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public void setFreezeThresholdMs(long ms) {
        this.freezeThresholdMs = Math.max(500, ms);
    }

    public void setDumpLimits(long cooldownMs, int maxPerHour) {
        this.dumpCooldownMs = Math.max(60_000, cooldownMs);
        this.dumpMaxPerHour = Math.max(1, maxPerHour);
    }

    /** Last thread-dump file written on a freeze trigger, or null. */
    public Path lastDumpPath() {
        return lastDumpPath;
    }

    public void setExpectedState(IncidentRing.ExpectedState state) {
        this.expectedState = state == null ? IncidentRing.ExpectedState.UNKNOWN : state;
    }

    /** Server heartbeat (called from the server tick). */
    public void noteServerTick(long nowNs, long tickDurationNs) {
        serverHeartbeatNs = nowNs;
        ring.recordTick(nowNs, tickDurationNs);
    }

    /** Render heartbeat (called from the client render tick). */
    public void noteRenderTick(long nowNs, long frameDurationNs) {
        renderHeartbeatNs = nowNs;
        ring.recordFrame(nowNs, frameDurationNs);
    }

    /** Installs the chained uncaught-exception handler (once). */
    public synchronized void installHandler() {
        if (handlerInstalled) {
            return;
        }
        handlerInstalled = true;
        Thread.UncaughtExceptionHandler previous = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((thread, error) -> {
            try {
                recordUncaught(thread, error);
            } catch (RuntimeException ignored) {
                // Never break the crash path.
            } finally {
                if (previous != null) {
                    try {
                        previous.uncaughtException(thread, error);
                    } catch (RuntimeException ignored) {
                        // Previous handler failure must not propagate.
                    }
                }
            }
        });
    }

    private void recordUncaught(Thread thread, Throwable error) {
        if (!enabled) {
            return;
        }
        String firstLine = firstLine(error == null ? "null" : String.valueOf(error.getMessage()));
        boolean oom = error instanceof OutOfMemoryError;
        IncidentRing.Kind kind = oom ? IncidentRing.Kind.OOM : IncidentRing.Kind.EXCEPTION;
        String type = error == null ? "null" : error.getClass().getName();
        IncidentRing.Incident in = ring.addIncident(kind, System.nanoTime(),
                oom ? "probable" : "suspected", oom ? "critical" : "attention",
                "uncaught " + type + " on thread " + (thread == null ? "?" : thread.getName()),
                "message_first_line=" + firstLine);
        emit(in);
    }

    /** Starts the daemon heartbeat monitor (called when a recording starts). */
    public synchronized void startMonitor() {
        if (monitorRunning.getAndSet(true)) {
            return;
        }
        Thread t = new Thread(this::monitorLoop, "observatory-incident-monitor");
        t.setDaemon(true);
        monitorThread = t;
        t.start();
    }

    /** Stops the daemon heartbeat monitor (called when a recording stops). */
    public synchronized void stopMonitor() {
        monitorRunning.set(false);
        Thread t = monitorThread;
        monitorThread = null;
        if (t != null) {
            t.interrupt();
        }
    }

    private void monitorLoop() {
        while (monitorRunning.get()) {
            try {
                Thread.sleep(500);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
            if (!enabled) {
                continue;
            }
            checkHeartbeat("server", serverHeartbeatNs);
            checkHeartbeat("render", renderHeartbeatNs);
        }
    }

    /** One heartbeat check: stall + deadlock probe. Called from the monitor thread only. */
    void checkHeartbeat(String side, long lastHeartbeatNs) {
        if (lastHeartbeatNs < 0 || !recorder.isRecording()) {
            return;
        }
        long gapMs = (System.nanoTime() - lastHeartbeatNs) / 1_000_000L;
        if (gapMs < freezeThresholdMs) {
            return;
        }
        String classification = IncidentRing.classifyStall(gapMs, expectedState);
        if ("EXPECTED".equals(classification)) {
            return;
        }
        long[] deadlocked = null;
        try {
            deadlocked = threadBean.findDeadlockedThreads();
        } catch (RuntimeException ignored) {
            // Deadlock detection unavailable — freeze is still reported.
        }
        if (deadlocked != null && deadlocked.length > 0) {
            StringBuilder names = new StringBuilder();
            for (long id : deadlocked) {
                ThreadInfo info = threadBean.getThreadInfo(id);
                if (info != null) {
                    if (names.length() > 0) {
                        names.append(" -> ");
                    }
                    names.append(info.getThreadName());
                }
            }
            IncidentRing.Incident in = ring.addIncident(IncidentRing.Kind.DEADLOCK,
                    System.nanoTime(), "probable", "critical",
                    "deadlock cycle on " + side + " heartbeat stall " + gapMs + "ms",
                    "cycle=" + names);
            emit(in);
            return;
        }
        IncidentRing.Incident in = ring.addIncident(IncidentRing.Kind.FREEZE,
                System.nanoTime(), "probable", "attention",
                side + " heartbeat stall " + gapMs + "ms (threshold " + freezeThresholdMs + "ms)",
                "expected_state=" + expectedState + " deadlock_check=none");
        emit(in);
        // Rate-limited thread dump on the freeze trigger (never automatic
        // on every stall — cooldown + per-hour cap in IncidentRing).
        Path dump = threadDump(dumpCooldownMs, dumpMaxPerHour);
        if (dump != null) {
            lastDumpPath = dump;
        }
    }

    /**
     * Writes a bounded thread dump into the session directory.
     * Rate-limited (cooldown + per-hour cap); returns the file or null
     * when refused / not recording.
     */
    public Path threadDump(long cooldownMs, int maxPerHour) {
        if (!enabled || !recorder.isRecording() || recorder.sessionId() == null) {
            return null;
        }
        long nowMs = System.currentTimeMillis();
        if (!ring.allowThreadDump(nowMs, cooldownMs, maxPerHour)) {
            return null;
        }
        try {
            ThreadInfo[] infos = threadBean.dumpAllThreads(false, false);
            StringBuilder sb = new StringBuilder(8192);
            sb.append("Observatory thread dump ").append(java.time.Instant.now()).append('\n');
            int count = 0;
            for (ThreadInfo info : infos) {
                if (count++ >= 256) {
                    sb.append("... truncated at 256 threads\n");
                    break;
                }
                sb.append('"').append(info.getThreadName()).append("\" state=")
                        .append(info.getThreadState()).append('\n');
                StackTraceElement[] stack = info.getStackTrace();
                int shown = 0;
                for (StackTraceElement e : stack) {
                    if (shown++ >= 12) {
                        sb.append("    ...\n");
                        break;
                    }
                    sb.append("    at ").append(e).append('\n');
                }
            }
            Path dir = recorder.sessionDir();
            if (dir == null) {
                return null;
            }
            Path file = dir.resolve("threaddump-" + nowMs + ".txt");
            Files.writeString(file, sb.toString());
            return file;
        } catch (Exception e) {
            return null;
        }
    }

    private static String firstLine(String s) {
        if (s == null) {
            return "";
        }
        int nl = s.indexOf('\n');
        String line = nl < 0 ? s : s.substring(0, nl);
        return line.length() > 200 ? line.substring(0, 200) : line;
    }

    private void emit(IncidentRing.Incident in) {
        if (!recorder.isRecording()) {
            return;
        }
        String type = switch (in.kind()) {
            case EXCEPTION -> "incident.exception";
            case FREEZE -> "incident.freeze";
            case OOM -> "incident.oom";
            case DEADLOCK -> "incident.deadlock";
            case CRASH -> "incident.crash";
            case SLOW_FRAME -> "incident.frame_spike";
            case SLOW_TICK -> "incident.slow_tick";
        };
        recorder.recordEvent(type, "incident", java.util.Map.of(
                "incident_id", in.id(),
                "kind", in.kind().name().toLowerCase(),
                "confidence", in.confidence(),
                "severity", in.severity(),
                "summary", in.summary(),
                "t_minus", in.tMinus(),
                "evidence", in.evidence()));
    }

    /** Capability summary for README/commands. */
    public static String capabilityGap() {
        return "no Forge event exists for crash-report generation — native crashes / hard kills "
                + "are captured only by the external watchdog (last durable window + manifest); "
                + "the final fragment of a native crash may be lost";
    }
}

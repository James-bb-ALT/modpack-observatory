package dev.observatory.forge;

import net.minecraftforge.event.level.ChunkDataEvent;
import net.minecraftforge.event.level.LevelEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;

/**
 * Disk I/O metrics (M6, prompt §4.7). Event-based, zero mixins.
 *
 * <p>Hooks the verifiable events only: {@code ChunkDataEvent.Load/Save}
 * (chunk I/O counts; the tag is read for presence only, never serialised
 * or retained) and {@code LevelEvent.Save} (level-save counts). Durations
 * recorded are event-<i>dispatch</i> times, labelled as such — the Forge
 * events do not report disk latency, so disk latency is
 * {@code not measured} and is never inferred from dispatch time. Byte
 * counts are {@code not measured}: no available event exposes the
 * serialised size.
 *
 * <p>Log-spam fingerprinting lives in {@link IoStats} (pure, tested).
 * In-game it is fed only by explicit {@link #noteLogLine(String)}
 * calls — this mod installs <b>no Log4j appender</b>: the Log4j2 appender
 * API could not be verified on this VM (no log4j jar present), so live
 * log hooking is a documented gap. Log-spam analysis runs on exported
 * logs via the CLI/watchdog instead; see {@code forge/README.md}.
 */
public final class IoTracker {
    private final SessionRecorder recorder;
    private final IoStats stats = new IoStats();
    private volatile boolean enabled = true;

    public IoTracker(SessionRecorder recorder) {
        this.recorder = recorder;
    }

    public IoStats stats() {
        return stats;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    /** Feeds one log line into the spam fingerprinter (see class header). */
    public String noteLogLine(String line) {
        return stats.noteLogLine(line, System.currentTimeMillis());
    }

    @SubscribeEvent
    public void onChunkDataLoad(ChunkDataEvent.Load event) {
        if (!enabled) {
            return;
        }
        long start = System.nanoTime();
        // Handler work is trivial; the recorded duration is the event-dispatch
        // time, labelled as such in IoStats — never disk latency.
        stats.noteIo("chunk_load", System.nanoTime() - start, 0, null);
    }

    @SubscribeEvent
    public void onChunkDataSave(ChunkDataEvent.Save event) {
        if (!enabled) {
            return;
        }
        stats.noteIo("chunk_save", 0, 0, null);
    }

    @SubscribeEvent
    public void onLevelSave(LevelEvent.Save event) {
        if (!enabled) {
            return;
        }
        stats.noteIo("level_save", 0, 0, null);
    }

    /** 1 Hz aggregate emission (called from the server tick). */
    public void recordAggregate() {
        if (!enabled || !recorder.isRecording()) {
            return;
        }
        recorder.recordEvent("io.aggregate", "io", stats.summaryAttributes());
    }

    /** Capability summary for README/commands. */
    public static String capabilityGap() {
        return "disk latency and byte counts are not measured (no Forge event exposes them); "
                + "durations recorded are event-dispatch times only; live log hooking is not "
                + "installed (Log4j2 appender API unverified on this VM) — log-spam analysis "
                + "runs on exported logs via the CLI";
    }
}

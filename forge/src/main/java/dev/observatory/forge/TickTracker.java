package dev.observatory.forge;

import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;

/**
 * Server-tick and client-tick timing (MSPT / TPS).
 *
 * <p>Server-safe: uses only {@code TickEvent.ServerTickEvent} and
 * {@code TickEvent.ClientTickEvent} (Forge 1.20.1, phases START/END).
 * Client tick and server tick are tracked independently — on an integrated
 * server both fire in the same process but on different logical sides, and
 * their durations must never be summed as one sequential cost.
 *
 * <p>TPS is computed per window as {@code 1000 / mean MSPT}, capped at 20.
 * A tick over 50 ms is a tick the server could not keep up with; the count
 * of such ticks is reported, not hidden inside the average.
 */
public final class TickTracker {
    private static final int RING_CAPACITY = 1200; // 60 s at 20 TPS

    private final Stats serverTickMs = new Stats(RING_CAPACITY);
    private final Stats clientTickMs = new Stats(RING_CAPACITY);

    private long serverTickStartNs = -1;
    private long clientTickStartNs = -1;

    private long serverTicksSeen;
    private long serverTicksOver50Ms;
    private long clientTicksSeen;
    private double lastServerTickMs = Double.NaN;
    private double lastClientTickMs = Double.NaN;

    @SubscribeEvent
    public void onServerTick(TickEvent.ServerTickEvent event) {
        if (event.phase == TickEvent.Phase.START) {
            serverTickStartNs = System.nanoTime();
        } else if (event.phase == TickEvent.Phase.END && serverTickStartNs > 0) {
            double ms = (System.nanoTime() - serverTickStartNs) / 1_000_000.0;
            lastServerTickMs = ms;
            serverTickMs.add(ms);
            serverTicksSeen++;
            if (ms > 50.0) {
                serverTicksOver50Ms++;
            }
            serverTickStartNs = -1;
        }
    }

    @SubscribeEvent
    public void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase == TickEvent.Phase.START) {
            clientTickStartNs = System.nanoTime();
        } else if (event.phase == TickEvent.Phase.END && clientTickStartNs > 0) {
            double ms = (System.nanoTime() - clientTickStartNs) / 1_000_000.0;
            lastClientTickMs = ms;
            clientTickMs.add(ms);
            clientTicksSeen++;
            clientTickStartNs = -1;
        }
    }

    public Snapshot serverSnapshot() {
        double mean = serverTickMs.mean();
        double tps = Double.isNaN(mean) || mean <= 0.0 ? Double.NaN : Math.min(20.0, 1000.0 / mean);
        return new Snapshot(
                tps,
                mean,
                serverTickMs.percentile(50),
                serverTickMs.percentile(95),
                serverTickMs.percentile(99),
                serverTickMs.max(),
                serverTicksSeen,
                serverTicksOver50Ms,
                serverTickMs.size());
    }

    public Snapshot clientSnapshot() {
        double mean = clientTickMs.mean();
        return new Snapshot(
                Double.NaN, // TPS is a server concept; client tick has no TPS
                mean,
                clientTickMs.percentile(50),
                clientTickMs.percentile(95),
                clientTickMs.percentile(99),
                clientTickMs.max(),
                clientTicksSeen,
                0L,
                clientTickMs.size());
    }

    /** Last server tick duration in ms, or NaN before the first tick (M6: incident heartbeat). */
    public double lastServerTickMs() {
        return lastServerTickMs;
    }

    /** Last client tick duration in ms, or NaN before the first tick (M6: incident heartbeat). */
    public double lastClientTickMs() {
        return lastClientTickMs;
    }

    /** Immutable view of one side's tick statistics over the ring window. */
    public record Snapshot(
            double tps,
            double msptMean,
            double msptP50,
            double msptP95,
            double msptP99,
            double msptMax,
            long ticksSeen,
            long ticksOver50Ms,
            int samplesInWindow) {
    }
}

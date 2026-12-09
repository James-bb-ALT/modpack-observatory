package dev.observatory.forge;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Incident ring / black-box (M6, prompt §4.10). Pure Java.
 *
 * <p>Bounded ring of recent frame/tick durations (T-minus context for an
 * incident), plus an incident list. Budgets are fixed: the ring holds at
 * most {@code capacity} samples and incidents at most 64 entries (oldest
 * dropped, counted). No large allocations happen on the record path —
 * samples are two longs in a preallocated deque, and an incident keeps
 * only counts/summaries, never a stack trace copy beyond a capped
 * first-line string.
 *
 * <p>Freeze classification needs the caller's expected state: a stall
 * while the game is in a menu, loading, paused or suspended is
 * {@code EXPECTED}; the same stall while playing is a {@code STALL}.
 * Deadlock detection itself lives in {@link IncidentRecorder} (it needs
 * {@code ThreadMXBean}); this class only stores the reported cycle.
 */
public final class IncidentRing {
    public enum Kind {
        EXCEPTION, FREEZE, OOM, DEADLOCK, CRASH, SLOW_FRAME, SLOW_TICK
    }

    public enum ExpectedState {
        PLAYING, MENU, LOADING, PAUSED, SUSPENDED, UNKNOWN
    }

    public record Sample(long tsNs, long durationNs, boolean frame) {
    }

    public record Incident(long id, Kind kind, long tsNs, String confidence,
                           String severity, String summary, String tMinus,
                           String evidence) {
    }

    private static final int MAX_INCIDENTS = 64;

    private final ArrayDeque<Sample> ring;
    private final int capacity;
    private final List<Incident> incidents = new ArrayList<>();
    private final AtomicLong nextId = new AtomicLong(1);
    private long droppedIncidents;
    private long lastDumpMs = -1;
    private int dumpsThisHour;
    private long dumpHourStartMs = -1;

    public IncidentRing(int capacity) {
        this.capacity = Math.max(16, capacity);
        this.ring = new ArrayDeque<>(this.capacity);
    }

    public synchronized void recordFrame(long tsNs, long durationNs) {
        add(new Sample(tsNs, durationNs, true));
    }

    public synchronized void recordTick(long tsNs, long durationNs) {
        add(new Sample(tsNs, durationNs, false));
    }

    private void add(Sample s) {
        if (ring.size() >= capacity) {
            ring.pollFirst();
        }
        ring.addLast(s);
    }

    public synchronized int ringSize() {
        return ring.size();
    }

    /** T-minus context for an incident at {@code tsNs}: counts + worst frame/tick in the last 10 s. */
    public synchronized String tMinusContext(long tsNs) {
        long windowStart = tsNs - 10_000_000_000L;
        int frames = 0;
        int ticks = 0;
        long worstFrame = 0;
        long worstTick = 0;
        for (Sample s : ring) {
            if (s.tsNs() < windowStart || s.tsNs() > tsNs) {
                continue;
            }
            if (s.frame()) {
                frames++;
                worstFrame = Math.max(worstFrame, s.durationNs());
            } else {
                ticks++;
                worstTick = Math.max(worstTick, s.durationNs());
            }
        }
        return String.format("last10s: frames=%d worst_frame_ms=%.1f ticks=%d worst_tick_ms=%.1f",
                frames, worstFrame / 1_000_000.0, ticks, worstTick / 1_000_000.0);
    }

    public synchronized Incident addIncident(Kind kind, long tsNs, String confidence,
            String severity, String summary, String evidence) {
        Incident in = new Incident(nextId.getAndIncrement(), kind, tsNs, confidence,
                severity, summary, tMinusContext(tsNs), evidence);
        incidents.add(in);
        if (incidents.size() > MAX_INCIDENTS) {
            incidents.remove(0);
            droppedIncidents++;
        }
        return in;
    }

    public synchronized List<Incident> incidents() {
        return List.copyOf(incidents);
    }

    public synchronized Incident incidentById(long id) {
        for (Incident in : incidents) {
            if (in.id() == id) {
                return in;
            }
        }
        return null;
    }

    public synchronized long droppedIncidents() {
        return droppedIncidents;
    }

    /** Freeze classification from the caller's expected state. Never guesses. */
    public static String classifyStall(long gapMs, ExpectedState state) {
        return switch (state) {
            case MENU, LOADING, PAUSED, SUSPENDED -> "EXPECTED";
            default -> "STALL";
        };
    }

    /**
     * Thread-dump rate limit: at most one dump per {@code cooldownMs} and
     * {@code maxPerHour} per rolling hour. Returns true when a dump is
     * allowed (and consumes the allowance).
     */
    public synchronized boolean allowThreadDump(long nowMs, long cooldownMs, int maxPerHour) {
        if (lastDumpMs >= 0 && nowMs - lastDumpMs < cooldownMs) {
            return false;
        }
        if (dumpHourStartMs < 0 || nowMs - dumpHourStartMs >= 3_600_000L) {
            dumpHourStartMs = nowMs;
            dumpsThisHour = 0;
        }
        if (dumpsThisHour >= maxPerHour) {
            return false;
        }
        lastDumpMs = nowMs;
        dumpsThisHour++;
        return true;
    }

    public synchronized Map<String, Object> summaryAttributes() {
        Map<String, Object> a = new LinkedHashMap<>();
        a.put("incident.count", incidents.size());
        a.put("incident.dropped", droppedIncidents);
        a.put("incident.ring_samples", ring.size());
        a.put("incident.ring_capacity", capacity);
        return a;
    }
}

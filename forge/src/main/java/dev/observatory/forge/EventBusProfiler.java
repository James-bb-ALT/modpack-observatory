package dev.observatory.forge;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Forge EventBus listener profiling (M6, prompt §4.9). Self-maintained
 * registry + a fail-soft reflective probe — <b>not</b> a wrapper around
 * the real EventBus dispatch.
 *
 * <p>Why: the EventBus API jar ({@code net.minecraftforge:eventbus})
 * is not present on this VM, so no listener-enumeration method could be
 * verified with {@code javap}. This class therefore does two honest
 * things:
 * <ol>
 *   <li>A registry this mod's own trackers report into:
 *       {@link #record(String, String, long, boolean)} is called by
 *       Observatory's handlers (currently the server-tick handler) with
 *       owner, event type, duration and whether it threw. Heavy-listener
 *       ranking is computed from these self-reported numbers only.</li>
 *   <li>A reflective probe of {@code MinecraftForge.EVENT_BUS}: at
 *       setup it looks for a listener-enumeration method by name
 *       ({@code getListeners}) and, if present, counts listeners per
 *       event type. If the method is absent the probe reports
 *       {@code unsupported} — it never invents an EventBus method and
 *       never fails the game.</li>
 * </ol>
 * This profiler never alters dispatch order, cancellation, return
 * values, thread or lifecycle semantics: it only observes, from the
 * outside, calls that already happened.
 */
public final class EventBusProfiler {
    public record ListenerStats(String owner, String eventType, long calls,
                                long totalNs, long maxNs, long exceptions) {
        public double meanMs() {
            return calls == 0 ? Double.NaN : totalNs / 1_000_000.0 / calls;
        }

        public double totalMs() {
            return totalNs / 1_000_000.0;
        }
    }

    private static final class Mutable {
        final String owner;
        final String eventType;
        long calls;
        long totalNs;
        long maxNs;
        long exceptions;

        Mutable(String owner, String eventType) {
            this.owner = owner;
            this.eventType = eventType;
        }
    }

    private final Map<String, Mutable> stats = new ConcurrentHashMap<>();
    private volatile String probeStatus = "not probed";
    private volatile String probeDetail = "";
    /** Profiling is active from construction (unlimited window) until stopWindow() or a bounded startWindow() expires. */
    private volatile long windowStartNs = System.nanoTime();
    private volatile long windowMaxSeconds;

    /** Starts a profiling window (called on recording start). maxSeconds <= 0 = unlimited for the session. */
    public void startWindow(long maxSeconds) {
        windowMaxSeconds = Math.max(0, maxSeconds);
        windowStartNs = System.nanoTime();
    }

    /** Stops the profiling window (called on recording stop). */
    public void stopWindow() {
        windowStartNs = -1;
    }

    public boolean windowActive() {
        if (windowStartNs < 0) {
            return false;
        }
        return windowMaxSeconds <= 0
                || (System.nanoTime() - windowStartNs) / 1_000_000_000L < windowMaxSeconds;
    }

    /** Records one self-reported listener invocation. Never throws. */
    public void record(String owner, String eventType, long durationNs, boolean threw) {
        if (!windowActive()) {
            return;
        }
        try {
            String key = (owner == null ? "unknown" : owner) + "\0" + (eventType == null ? "unknown" : eventType);
            Mutable m = stats.computeIfAbsent(key, k -> new Mutable(owner, eventType));
            synchronized (m) {
                m.calls++;
                m.totalNs += Math.max(0, durationNs);
                m.maxNs = Math.max(m.maxNs, durationNs);
                if (threw) {
                    m.exceptions++;
                }
            }
        } catch (RuntimeException ignored) {
            // Profiling must never break the game.
        }
    }

    /** Times a runnable as a listener invocation of the given owner/event. */
    public void time(String owner, String eventType, Runnable r) {
        long start = System.nanoTime();
        boolean threw = false;
        try {
            r.run();
        } catch (RuntimeException e) {
            threw = true;
            throw e;
        } finally {
            record(owner, eventType, System.nanoTime() - start, threw);
        }
    }

    /**
     * Reflective probe of the Forge event bus for listener enumeration.
     * Looks for a {@code getListeners} method by name only; calls it with
     * no arguments only if found and if it returns a {@code Collection} or
     * {@code Map}. Any failure → {@code unsupported}. Never throws.
     */
    public void probe(Object eventBus) {
        if (eventBus == null) {
            probeStatus = "unsupported";
            probeDetail = "event bus is null";
            return;
        }
        try {
            java.lang.reflect.Method m = null;
            for (java.lang.reflect.Method cand : eventBus.getClass().getMethods()) {
                if (cand.getName().equals("getListeners") && cand.getParameterCount() == 0) {
                    m = cand;
                    break;
                }
            }
            if (m == null) {
                probeStatus = "unsupported";
                probeDetail = "no getListeners() method on " + eventBus.getClass().getName();
                return;
            }
            Object result = m.invoke(eventBus);
            int size = -1;
            if (result instanceof java.util.Collection<?> c) {
                size = c.size();
            } else if (result instanceof java.util.Map<?, ?> map) {
                size = map.size();
            }
            probeStatus = "available";
            probeDetail = "getListeners() present, entries=" + size;
        } catch (Exception e) {
            probeStatus = "unsupported";
            probeDetail = "probe failed: " + e.getClass().getSimpleName();
        }
    }

    public String probeStatus() {
        return probeStatus;
    }

    public String probeDetail() {
        return probeDetail;
    }

    /** Heavy listeners by total time (self-reported only). */
    public List<ListenerStats> heaviest(int limit) {
        List<ListenerStats> out = new ArrayList<>();
        for (Mutable m : stats.values()) {
            synchronized (m) {
                out.add(new ListenerStats(m.owner, m.eventType, m.calls, m.totalNs, m.maxNs, m.exceptions));
            }
        }
        out.sort((a, b) -> Long.compare(b.totalNs(), a.totalNs()));
        return out.subList(0, Math.min(limit, out.size()));
    }

    public List<ListenerStats> snapshot() {
        return heaviest(Integer.MAX_VALUE);
    }

    public Map<String, Object> summaryAttributes() {
        Map<String, Object> a = new LinkedHashMap<>();
        a.put("eventbus.listeners_tracked", stats.size());
        a.put("eventbus.probe", probeStatus);
        a.put("eventbus.probe_detail", probeDetail);
        a.put("eventbus.coverage", "self-reported only: only Observatory's own handlers are timed; "
                + "other mods' listeners are not enumerated (EventBus API unverified on this VM)");
        return a;
    }

    /** Capability summary for README/commands. */
    public static String capabilityGap() {
        return "only Observatory's own handlers are timed (self-reported); other mods' listeners "
                + "are not enumerated — the EventBus API jar is not present on this VM, so no "
                + "listener-enumeration method could be verified; a reflective probe runs at "
                + "setup and reports available/unsupported";
    }
}

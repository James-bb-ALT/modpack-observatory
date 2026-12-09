package dev.observatory.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Forge EventBus listener profile (prompt §4.9). Data model only: it
 * records what listeners exist and what they cost. It never alters
 * dispatch — no change to cancellation, order, return value, thread or
 * lifecycle semantics. Listener identities are stored as strings
 * (owner mod, event type, listener id); no strong reference to a
 * listener object is ever held, so a removed listener cannot be kept
 * alive by this profile.
 *
 * Registration-leak suspicion: a listener whose owner mod unloaded but
 * which is still being called after a grace period. Long-lived
 * listeners whose owner is still loaded are the negative control.
 */
public final class EventBusProfile {
    /** Stateful profile: one instance per session/process. */
    public EventBusProfile() {}

    public enum Side { CLIENT, SERVER, BOTH }

    /** Listener identity. listenerId is an opaque stable id (class + method), never the object. */
    public record ListenerKey(String ownerMod, String eventType, Side side, int priority, String listenerId) {
        public ListenerKey {
            if (ownerMod == null || ownerMod.isBlank()) throw new IllegalArgumentException("ownerMod required");
            if (eventType == null || eventType.isBlank()) throw new IllegalArgumentException("eventType required");
            if (side == null) throw new IllegalArgumentException("side required");
            if (listenerId == null || listenerId.isBlank()) throw new IllegalArgumentException("listenerId required");
        }
    }

    public static final class ListenerStats {
        private final ListenerKey key;
        private long calls;
        private long totalNs;
        private long selfNs;
        private long exceptions;
        private String stackHash; // bounded: hash of the last exception stack, never the full stack
        private boolean unregistered;
        private long ownerUnloadedAtNs = -1; // -1 = owner still loaded
        private long callsAfterUnload;

        ListenerStats(ListenerKey key) { this.key = key; }

        public ListenerKey key() { return key; }
        public long calls() { return calls; }
        public double totalMs() { return totalNs / 1_000_000.0; }
        public double selfMs() { return selfNs / 1_000_000.0; }
        public double meanMs() { return calls == 0 ? -1 : totalMs() / calls; }
        public long exceptions() { return exceptions; }
        public long callsAfterUnload() { return callsAfterUnload; }
        public String stackHash() { return stackHash; }
        public boolean unregistered() { return unregistered; }
        public long ownerUnloadedAtNs() { return ownerUnloadedAtNs; }
    }

    private final Map<String, ListenerStats> byId = new LinkedHashMap<>();

    public void register(ListenerKey key) {
        byId.computeIfAbsent(key.listenerId(), id -> new ListenerStats(key));
    }

    public void unregister(String listenerId) {
        ListenerStats s = byId.get(listenerId);
        if (s != null) s.unregistered = true;
    }

    /** Record one dispatch of a listener. stackHash is a hash, never a full stack trace. */
    public void recordCall(String listenerId, long durationNs, long selfNs, boolean exception, String stackHash) {
        ListenerStats s = byId.get(listenerId);
        if (s == null) throw new IllegalArgumentException("unknown listenerId '" + listenerId + "' — register first");
        if (durationNs < 0 || selfNs < 0 || selfNs > durationNs) {
            throw new IllegalArgumentException("0 <= selfNs <= durationNs required");
        }
        s.calls++;
        if (s.ownerUnloadedAtNs() >= 0) s.callsAfterUnload++;
        s.totalNs += durationNs;
        s.selfNs += selfNs;
        if (exception) {
            s.exceptions++;
            if (stackHash != null) s.stackHash = stackHash;
        }
    }

    /** Mark an owner mod as unloaded at the given monotonic time. */
    public void markOwnerUnloaded(String ownerMod, long atNs) {
        for (ListenerStats s : byId.values()) {
            if (s.key().ownerMod().equals(ownerMod) && s.ownerUnloadedAtNs() < 0) {
                s.ownerUnloadedAtNs = atNs;
            }
        }
    }

    public Map<String, ListenerStats> listeners() { return Collections.unmodifiableMap(byId); }

    /** Heaviest listeners by total time, descending. */
    public List<ListenerStats> topByTotal(int n) {
        List<ListenerStats> all = new ArrayList<>(byId.values());
        all.sort((a, b) -> Double.compare(b.totalMs(), a.totalMs()));
        return all.subList(0, Math.min(n, all.size()));
    }

    /** Heaviest listeners by self time, descending. */
    public List<ListenerStats> topBySelf(int n) {
        List<ListenerStats> all = new ArrayList<>(byId.values());
        all.sort((a, b) -> Double.compare(b.selfMs(), a.selfMs()));
        return all.subList(0, Math.min(n, all.size()));
    }

    /**
     * Registration-leak suspects at {@code nowNs}: listeners whose owner
     * unloaded more than {@code gracePeriodNs} ago and which were still
     * called after the unload. A listener never called after unload, or
     * whose owner is still loaded, is never a suspect.
     */
    public List<ListenerStats> leakSuspects(long nowNs, long gracePeriodNs) {
        List<ListenerStats> out = new ArrayList<>();
        for (ListenerStats s : byId.values()) {
            if (s.ownerUnloadedAtNs() < 0) continue;
            if (nowNs - s.ownerUnloadedAtNs() < gracePeriodNs) continue;
            if (s.callsAfterUnload() == 0) continue;
            out.add(s);
        }
        return out;
    }

    /** Total dispatch cost per event type (ms), for heavy-event ranking. */
    public Map<String, Double> costByEventType() {
        Map<String, Double> out = new LinkedHashMap<>();
        for (ListenerStats s : byId.values()) {
            out.merge(s.key().eventType(), s.totalMs(), Double::sum);
        }
        return out;
    }
}

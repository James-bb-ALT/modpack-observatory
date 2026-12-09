package dev.observatory.forge;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Chunk-ticket retention model (M4, prompt §4.6).
 *
 * <p>Pure Java — no Minecraft/Forge dependency, unit-tested. It tracks
 * which chunks are loaded and for how long, and reports chunks retained
 * past a grace period as <b>suspects</b>, never as confirmed leaks.
 *
 * <p>Capability gap, stated plainly: <b>ticket enumeration is not
 * measured</b>. No Forge 1.20.1 event reports ticket creation, refresh,
 * expiry or release, and reaching {@code DistanceManager#getTickets}
 * from a {@code ServerLevel} requires reflection into private fields
 * (or a mixin / access transformer), which this module does not do.
 * Until that hook exists, the owner/type/level of a retained chunk is
 * {@code unknown}, and intentional retention (spawn {@code START},
 * forceload {@code FORCED}, player {@code PLAYER} tickets) cannot be
 * distinguished from a leak by this tracker alone. The known vanilla
 * ticket types (verified against mojmap 1.20.1, {@code TicketType}:
 * {@code START, DRAGON, PLAYER, FORCED, LIGHT, PORTAL, POST_TELEPORT,
 * UNKNOWN}) are listed in {@link #KNOWN_TICKET_TYPES} so a human can
 * triage a suspect with the real ticket list from a debugger or a
 * future hook.
 */
public final class TicketTracker {
    /** Vanilla ticket types, verified against mojmap 1.20.1 (TicketType). */
    public static final List<String> KNOWN_TICKET_TYPES = List.of(
            "START", "DRAGON", "PLAYER", "FORCED", "LIGHT", "PORTAL", "POST_TELEPORT", "UNKNOWN");

    public static final String CAPABILITY_GAP =
            "ticket enumeration not measured: no Forge 1.20.1 event reports "
                    + "ticket add/remove; DistanceManager.getTickets(long) exists but is "
                    + "only reachable via private-field reflection or a mixin/access "
                    + "transformer, none of which this module ships; retained-chunk "
                    + "owner/type/level is therefore 'unknown' until that hook exists";

    /** Hard cap on tracked loaded chunks; beyond it the oldest entries are evicted and counted. */
    public static final int MAX_TRACKED = 8192;

    private final Map<String, Long> loadedAtMs = new LinkedHashMap<>();
    private long evicted;
    private long totalLoaded;
    private long totalUnloaded;

    public synchronized void noteLoaded(String dimension, int chunkX, int chunkZ, long nowMs) {
        totalLoaded++;
        String key = dimension + "|" + chunkX + "," + chunkZ;
        if (!loadedAtMs.containsKey(key) && loadedAtMs.size() >= MAX_TRACKED) {
            String oldest = loadedAtMs.keySet().iterator().next();
            loadedAtMs.remove(oldest);
            evicted++;
        }
        loadedAtMs.put(key, nowMs);
    }

    public synchronized void noteUnloaded(String dimension, int chunkX, int chunkZ) {
        totalUnloaded++;
        loadedAtMs.remove(dimension + "|" + chunkX + "," + chunkZ);
    }

    /**
     * Chunks loaded longer than {@code gracePeriodMs}. Each entry carries
     * owner {@code "unknown"} — see the class javadoc. Spawn/forceload
     * retention is intentional by design and must not be read as a leak
     * from this list alone.
     */
    public synchronized Snapshot snapshot(long gracePeriodMs, long nowMs) {
        List<RetainedChunk> retained = new ArrayList<>();
        Map<String, Long> retainedByDimension = new LinkedHashMap<>();
        long oldestAgeMs = 0;
        for (Map.Entry<String, Long> e : loadedAtMs.entrySet()) {
            long ageMs = nowMs - e.getValue();
            if (ageMs < gracePeriodMs) {
                continue;
            }
            oldestAgeMs = Math.max(oldestAgeMs, ageMs);
            String key = e.getKey();
            int sep = key.indexOf('|');
            String dimension = key.substring(0, sep);
            String[] xz = key.substring(sep + 1).split(",");
            retained.add(new RetainedChunk(dimension,
                    Integer.parseInt(xz[0]), Integer.parseInt(xz[1]), ageMs, "unknown"));
            retainedByDimension.merge(dimension, 1L, Long::sum);
        }
        retained.sort((a, b) -> Long.compare(b.ageMs(), a.ageMs()));
        if (retained.size() > 20) {
            retained = retained.subList(0, 20);
        }
        return new Snapshot(
                loadedAtMs.size(),
                retained.size(),
                oldestAgeMs,
                List.copyOf(retained),
                Map.copyOf(retainedByDimension),
                totalLoaded,
                totalUnloaded,
                evicted);
    }

    public static String capabilityGap() {
        return CAPABILITY_GAP;
    }

    /**
     * A chunk retained past the grace period. {@code owner} is always
     * {@code "unknown"} in this slice (see class javadoc) — a suspect,
     * not a confirmed ticket leak.
     */
    public record RetainedChunk(String dimension, int chunkX, int chunkZ, long ageMs, String owner) {
    }

    public record Snapshot(
            int loadedChunks,
            int retainedCount,
            long oldestRetainedAgeMs,
            List<RetainedChunk> oldestRetained,
            Map<String, Long> retainedByDimension,
            long totalLoaded,
            long totalUnloaded,
            long evicted) {
    }
}

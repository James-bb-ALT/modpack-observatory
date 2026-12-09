package dev.observatory.core;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Chunk ticket tracking (prompt §4.6, Why Loaded-style reasons).
 *
 * A ticket is only a leak *suspicion* after a configurable grace period
 * AND only when the ticket's expected policy says it should have expired.
 * Intentional retention is never a leak: spawn tickets, player forceload
 * and explicit modded forceload are legitimate by policy. A suspicion is
 * not a confirmation — it needs the unload/reload control test.
 */
public final class TicketTracker {
    public enum TicketType { PLAYER, SPAWN, FORCELoad, MODDED, UNKNOWN }
    public enum Policy { SHOULD_EXPIRE, INTENTIONAL, UNKNOWN_POLICY }

    public record Ticket(String id, TicketType type, String owner, String ownerModId,
                         int level, Worldgen.ChunkId chunk, long createdNs, Long releasedNs,
                         String reason) {
        public Ticket {
            if (id == null || id.isBlank()) throw new IllegalArgumentException("ticket id is required");
            Objects.requireNonNull(type, "type is required");
            Objects.requireNonNull(chunk, "chunk is required");
            if (releasedNs != null && releasedNs < createdNs) throw new IllegalArgumentException("releasedNs < createdNs");
            if (reason == null || reason.isBlank()) throw new IllegalArgumentException("reason is required");
        }
        public boolean isActive(long nowNs) { return releasedNs == null || releasedNs > nowNs; }
        public long ageNs(long nowNs) { return nowNs - createdNs; }
    }

    /** Why a chunk is still loaded, in Why-Loaded style. */
    public record LoadedReason(Worldgen.ChunkId chunk, List<String> ticketReasons, String summary) {}

    private final Map<String, Ticket> tickets = new LinkedHashMap<>();
    /** Grace period (ns) after which an unexpired SHOULD_EXPIRE ticket becomes suspicious. Default 5 min. */
    private final long gracePeriodNs;

    public TicketTracker(long gracePeriodNs) {
        if (gracePeriodNs < 0) throw new IllegalArgumentException("gracePeriodNs must be >= 0");
        this.gracePeriodNs = gracePeriodNs;
    }
    public TicketTracker() { this(5L * 60 * 1_000_000_000L); }

    public long gracePeriodNs() { return gracePeriodNs; }

    public synchronized void add(Ticket t) { tickets.put(t.id(), t); }

    public synchronized void release(String id, long releasedNs) {
        Ticket t = tickets.get(id);
        if (t == null) throw new IllegalArgumentException("unknown ticket: " + id);
        tickets.put(id, new Ticket(t.id(), t.type(), t.owner(), t.ownerModId(), t.level(),
                t.chunk(), t.createdNs(), releasedNs, t.reason()));
    }

    public static Policy policyFor(TicketType type) {
        return switch (type) {
            case PLAYER, MODDED -> Policy.SHOULD_EXPIRE; // player/modded tickets should release when the player/mod unloads
            case SPAWN, FORCELoad -> Policy.INTENTIONAL;
            case UNKNOWN -> Policy.UNKNOWN_POLICY;
        };
    }

    /** Tickets that are suspiciously retained at {@code nowNs}: active, SHOULD_EXPIRE policy, older than the grace period. */
    public synchronized List<Ticket> leakSuspects(long nowNs) {
        List<Ticket> out = new ArrayList<>();
        for (Ticket t : tickets.values()) {
            if (t.isActive(nowNs) && policyFor(t.type()) == Policy.SHOULD_EXPIRE && t.ageNs(nowNs) > gracePeriodNs) {
                out.add(t);
            }
        }
        return out;
    }

    /** Active tickets holding a chunk, with human-readable reasons. */
    public synchronized LoadedReason reasonLoaded(Worldgen.ChunkId chunk, long nowNs) {
        List<String> reasons = new ArrayList<>();
        for (Ticket t : tickets.values()) {
            if (t.isActive(nowNs) && t.chunk().x() == chunk.x() && t.chunk().z() == chunk.z()
                    && t.chunk().dimension().equals(chunk.dimension())) {
                reasons.add(t.type().name().toLowerCase() + " ticket '" + t.id() + "' by "
                        + (t.ownerModId() != null ? t.ownerModId() : t.owner()) + " (level " + t.level() + "): " + t.reason());
            }
        }
        String summary = reasons.isEmpty()
                ? "no active ticket: chunk should unload (or is held by an untracked mechanism)"
                : reasons.size() + " active ticket(s) hold this chunk";
        return new LoadedReason(chunk, List.copyOf(reasons), summary);
    }

    public synchronized int activeCount(long nowNs) {
        return (int) tickets.values().stream().filter(t -> t.isActive(nowNs)).count();
    }
}

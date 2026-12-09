package dev.observatory.forge.adapters;

/**
 * One LOD / custom-generator pipeline adapter (M4, prompt §4.6).
 *
 * <p>Rules every adapter must follow (see {@code forge/README.md} "M4 —
 * LOD adapters"):
 * <ul>
 *   <li>Never import the host mod's classes. Detection is by mod id
 *       via {@code ModList} / the observatory mod index, and any deeper
 *       probe is reflection-only ({@code Class.forName}), wrapped so a
 *       missing class disables the adapter instead of crashing the game.</li>
 *   <li>Never call a host API that has not been verified against a real
 *       jar of the installed build of that mod. An adapter whose API
 *       surface is unverified reports {@code PARTIAL} or
 *       {@code UNTESTED} and records nothing — a stub is acceptable, an
 *       invented API call is not.</li>
 *   <li>Every metric in {@link LodSnapshot} is nullable: absence of data
 *       is {@code not measured}, never zero.</li>
 * </ul>
 */
public interface LodAdapter {
    /** Mod id as known to Forge, or null when no mod id has been verified for this pipeline. */
    String modId();

    String displayName();

    /** Probes the installed mod list. Never throws. */
    AdapterStatus probe(dev.observatory.forge.ModAttribution modIndex);

    /**
     * One poll of the pipeline's generic flow counters. All metrics are
     * nullable; an adapter that cannot read a metric returns null for it.
     * Never throws.
     */
    LodSnapshot poll();

    enum Support {
        /** Metrics are read from a verified API. */
        SUPPORTED,
        /** Mod detected, but metrics are not read (API unverified or absent). */
        PARTIAL,
        /** Mod not installed. */
        UNSUPPORTED,
        /** Cannot be assessed here (no verified mod id / jar / API). */
        UNTESTED
    }

    record AdapterStatus(Support support, String reason) {
    }

    /**
     * Generic LOD flow: request → queue → generation → LOD data → DB →
     * mesh → upload → render. Every field is a best-effort counter and
     * may be null (not measured).
     */
    record LodSnapshot(
            String pipeline,
            Long queued,
            Long generating,
            Long lodDataPending,
            Long dbReads,
            Long dbWrites,
            Long meshesBuilt,
            Long uploads,
            Long backlog,
            String note) {
        static LodSnapshot empty(String pipeline, String note) {
            return new LodSnapshot(pipeline, null, null, null, null, null, null, null, null, note);
        }
    }
}

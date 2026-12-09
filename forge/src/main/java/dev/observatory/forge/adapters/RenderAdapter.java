package dev.observatory.forge.adapters;

/**
 * One render-pipeline adapter (M5, prompt §4.2).
 *
 * <p>Same rules as the M4 LOD adapters: never import the host mod's
 * classes; detection is by mod id via the observatory mod index; any
 * deeper probe is reflection-only and fail-soft. An adapter whose API
 * surface is unverified reports {@code PARTIAL} or {@code UNTESTED} and
 * records nothing — a stub is acceptable, an invented API call is not.
 * Every metric in {@link RenderSnapshot} is nullable: absence of data is
 * {@code not measured}, never zero.
 */
public interface RenderAdapter {
    /** Mod id as known to Forge, or null when no mod id has been verified for this renderer. */
    String modId();

    String displayName();

    /** Probes the installed mod list. Never throws. */
    LodAdapter.AdapterStatus probe(dev.observatory.forge.ModAttribution modIndex);

    /** One poll of the renderer's observable state. All metrics nullable. Never throws. */
    RenderSnapshot poll();

    /** What this adapter reports: renderer identity + whatever it can observe. */
    record RenderSnapshot(
            String renderer,
            String shaderPack,
            Long chunkRebuilds,
            Long drawCalls,
            String note) {
    }
}

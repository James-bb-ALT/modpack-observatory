package dev.observatory.forge.adapters;

import dev.observatory.forge.ModAttribution;

/**
 * Embeddium (Sodium port) render adapter (M5, prompt §4.2).
 *
 * <p>Detection only: Embeddium replaces the vanilla chunk renderer, so
 * when it is installed the vanilla {@code LevelRenderer} phase breakdown
 * does not apply and the mod records that explicitly instead of
 * mis-attributing Embeddium's chunk rebuilds to vanilla phases. No
 * Embeddium class is imported and no Embeddium API is called — its
 * internal rebuild counters are not exposed through any API this agent
 * could verify against a real Embeddium jar (none is installed on this
 * VM), so chunk rebuilds / draw calls stay {@code not measured} and the
 * adapter reports {@code PARTIAL} when Embeddium is present. Verification
 * step for a real machine: install Embeddium, open
 * {@code /observatory gpu status}, confirm
 * {@code renderer=embeddium, support=partial}; any deeper metric needs
 * its API audited against the installed jar first.
 */
public final class EmbeddiumAdapter implements RenderAdapter {
    @Override
    public String modId() {
        return "embeddium";
    }

    @Override
    public String displayName() {
        return "Embeddium";
    }

    @Override
    public LodAdapter.AdapterStatus probe(ModAttribution modIndex) {
        if (modIndex.isPresent("embeddium")) {
            return new LodAdapter.AdapterStatus(LodAdapter.Support.PARTIAL,
                    "Embeddium detected: vanilla LevelRenderer phase breakdown does not apply; "
                            + "rebuild/draw-call counters not read (no verified Embeddium API on this VM)");
        }
        return new LodAdapter.AdapterStatus(LodAdapter.Support.UNSUPPORTED, "embeddium not installed");
    }

    @Override
    public RenderSnapshot poll() {
        return new RenderSnapshot("embeddium", null, null, null,
                "renderer active; rebuild/draw-call counters not measured (no verified API)");
    }
}

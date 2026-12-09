package dev.observatory.forge.adapters;

import dev.observatory.forge.ModAttribution;

/**
 * Branched adapter — explicit stub (M4, prompt §4.6).
 *
 * <p>"Branched" is a candidate name from prompt §2 with <b>no verified
 * mod id, repository, or jar on this VM</b>. No mod id is guessed here:
 * {@link #modId()} returns null and the probe always reports
 * {@code UNTESTED}. To activate this adapter, the real modpack
 * inventory must first supply the mod id and the jar to verify the API
 * against — see {@code forge/README.md} "M4 — LOD adapters".
 */
public final class BranchedAdapter implements LodAdapter {
    @Override
    public String modId() {
        return null;
    }

    @Override
    public String displayName() {
        return "Branched";
    }

    @Override
    public AdapterStatus probe(ModAttribution modIndex) {
        return new AdapterStatus(Support.UNTESTED,
                "no verified mod id or jar: 'Branched' is a candidate name from the "
                        + "prompt, not a confirmed mod id; inventory the real modpack first");
    }

    @Override
    public LodSnapshot poll() {
        return LodSnapshot.empty("branched", "not measured: no verified mod id");
    }
}

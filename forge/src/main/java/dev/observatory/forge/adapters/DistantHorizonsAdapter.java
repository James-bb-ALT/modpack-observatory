package dev.observatory.forge.adapters;

import dev.observatory.forge.ModAttribution;

/**
 * Distant Horizons adapter (M4, prompt §4.6).
 *
 * <p>Mod id {@code distanthorizons} (already used for capability
 * detection in {@code ObservatoryMod}). Detection is reflection-only:
 * the probe checks whether the DH API class
 * {@code com.seibel.distanthorizons.api.DhApi} is loadable. That class
 * name is the one the SuperChunk port's DH API stubs reference
 * ({@code superchunk-forge/dhStubs/java/com/seibel/distanthorizons/api/
 * DhApi.java}) — a stub in another project, <b>not</b> the real DH jar.
 *
 * <p>Status is therefore {@code PARTIAL} at best in this slice: the mod
 * is detected, but <b>no DH API method is ever called</b> and no DH
 * metric (queue, LOD data, DB, mesh, upload) is read. Verification step
 * for the Windows machine: run {@code javap} against the installed DH
 * jar (version from the real modpack), confirm which {@code DhApi}
 * methods exist in that exact build, and only then wire a poll that
 * calls them — see {@code forge/README.md} "M4 — LOD adapters".
 */
public final class DistantHorizonsAdapter implements LodAdapter {
    public static final String MOD_ID = "distanthorizons";
    private static final String API_CLASS = "com.seibel.distanthorizons.api.DhApi";

    @Override
    public String modId() {
        return MOD_ID;
    }

    @Override
    public String displayName() {
        return "Distant Horizons";
    }

    @Override
    public AdapterStatus probe(ModAttribution modIndex) {
        if (modIndex == null || !modIndex.isPresent(MOD_ID)) {
            return new AdapterStatus(Support.UNSUPPORTED, "mod not installed");
        }
        try {
            Class.forName(API_CLASS);
            return new AdapterStatus(Support.PARTIAL,
                    "mod present, DhApi class loadable, but no DhApi method is called: "
                            + "API surface unverified against the installed DH jar; "
                            + "metrics not measured");
        } catch (ClassNotFoundException | LinkageError e) {
            return new AdapterStatus(Support.PARTIAL,
                    "mod present, but expected API class " + API_CLASS + " is absent in "
                            + "the installed build; metrics not measured");
        }
    }

    @Override
    public LodSnapshot poll() {
        return LodSnapshot.empty("distanthorizons",
                "not measured: DH API surface unverified against the installed jar");
    }
}

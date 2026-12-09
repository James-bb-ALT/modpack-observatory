package dev.observatory.forge.adapters;

import dev.observatory.forge.ModAttribution;

/**
 * SuperChunk adapter (M4, prompt §4.6).
 *
 * <p>Mod id {@code superchunk} — verified against the local source copy
 * ({@code superchunk-forge/src/main/java/dev/superchunk/SuperChunk.java},
 * {@code MOD_ID = "superchunk"}; read-only, LGPL-3.0, nothing copied).
 * The main class name {@code dev.superchunk.SuperChunk} is likewise
 * verified from that source tree. Detection is reflection-only.
 *
 * <p>Status is {@code PARTIAL} at best in this slice: the mod is
 * detected, but <b>no SuperChunk API is called</b> and no queue/mesh/
 * generation metric is read, because no public metrics API has been
 * verified against a real SuperChunk jar. Verification step for the
 * Windows machine: run {@code javap} against the installed SuperChunk
 * jar, find the public entry point that exposes worldgen queue/mesh
 * statistics (if any), and only then wire a poll that calls it — see
 * {@code forge/README.md} "M4 — LOD adapters".
 */
public final class SuperChunkAdapter implements LodAdapter {
    public static final String MOD_ID = "superchunk";
    private static final String MAIN_CLASS = "dev.superchunk.SuperChunk";

    @Override
    public String modId() {
        return MOD_ID;
    }

    @Override
    public String displayName() {
        return "SuperChunk";
    }

    @Override
    public AdapterStatus probe(ModAttribution modIndex) {
        if (modIndex == null || !modIndex.isPresent(MOD_ID)) {
            return new AdapterStatus(Support.UNSUPPORTED, "mod not installed");
        }
        try {
            Class.forName(MAIN_CLASS);
            return new AdapterStatus(Support.PARTIAL,
                    "mod present, main class loadable, but no SuperChunk API is called: "
                            + "no public metrics/queue API verified against the installed jar; "
                            + "metrics not measured");
        } catch (ClassNotFoundException | LinkageError e) {
            return new AdapterStatus(Support.PARTIAL,
                    "mod present, but expected main class " + MAIN_CLASS + " is absent in "
                            + "the installed build; metrics not measured");
        }
    }

    @Override
    public LodSnapshot poll() {
        return LodSnapshot.empty("superchunk",
                "not measured: no public metrics API verified against the installed jar");
    }
}

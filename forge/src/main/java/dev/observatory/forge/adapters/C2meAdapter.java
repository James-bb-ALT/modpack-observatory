package dev.observatory.forge.adapters;

import dev.observatory.forge.ModAttribution;

/**
 * C2ME adapter (M4, prompt §4.6).
 *
 * <p>Mod id {@code c2me} — verified against the C2ME constants class in
 * the local SuperChunk port source tree
 * ({@code superchunk-forge/.../com/ishland/c2me/base/common/
 * C2MEConstants.java}, {@code MODID = "c2me"}; read-only, nothing
 * copied). The constants class name
 * {@code com.ishland.c2me.base.common.C2MEConstants} is likewise
 * verified from that source tree. Detection is reflection-only.
 *
 * <p>Status is {@code PARTIAL} at best in this slice: the mod is
 * detected, but <b>no C2ME API is called</b> and no concurrency/queue
 * metric is read, because no public metrics API has been verified
 * against a real C2ME jar — and the prompt's appendix itself records
 * two distinct C2ME-Forge ports, so the installed build must be
 * identified first. Verification step for the Windows machine: identify
 * the installed C2ME port (mod id, version, jar SHA-256), run
 * {@code javap} against it, and only then wire a poll — see
 * {@code forge/README.md} "M4 — LOD adapters".
 */
public final class C2meAdapter implements LodAdapter {
    public static final String MOD_ID = "c2me";
    private static final String CONSTANTS_CLASS = "com.ishland.c2me.base.common.C2MEConstants";

    @Override
    public String modId() {
        return MOD_ID;
    }

    @Override
    public String displayName() {
        return "C2ME";
    }

    @Override
    public AdapterStatus probe(ModAttribution modIndex) {
        if (modIndex == null || !modIndex.isPresent(MOD_ID)) {
            return new AdapterStatus(Support.UNSUPPORTED, "mod not installed");
        }
        try {
            Class.forName(CONSTANTS_CLASS);
            return new AdapterStatus(Support.PARTIAL,
                    "mod present, constants class loadable, but no C2ME API is called: "
                            + "no public metrics/queue API verified against the installed jar "
                            + "(and two distinct C2ME-Forge ports exist — identify the "
                            + "installed one first); metrics not measured");
        } catch (ClassNotFoundException | LinkageError e) {
            return new AdapterStatus(Support.PARTIAL,
                    "mod present, but expected class " + CONSTANTS_CLASS + " is absent in "
                            + "the installed build (possibly the other C2ME-Forge port); "
                            + "metrics not measured");
        }
    }

    @Override
    public LodSnapshot poll() {
        return LodSnapshot.empty("c2me",
                "not measured: no public metrics API verified against the installed jar");
    }
}

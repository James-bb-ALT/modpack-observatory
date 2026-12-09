package dev.observatory.forge.adapters;

import dev.observatory.forge.ModAttribution;

/**
 * Oculus (Iris shader port for Forge) render adapter (M5, prompt §4.2).
 *
 * <p>Detection only: when Oculus is installed a shader pack may be
 * active, which changes the render pipeline (shadow passes, deferred
 * passes, PBR) and invalidates a vanilla phase breakdown. No Oculus
 * class is imported and no Oculus/Iris API is called — the active shader
 * pack name and per-pass costs are not exposed through any API this agent
 * could verify against a real Oculus jar (none is installed on this VM),
 * so they stay {@code not measured} and the adapter reports
 * {@code PARTIAL} when Oculus is present. The GPU timer queries
 * ({@code GpuTimerQueries}) still measure total level-render GPU time
 * with shaders on or off — that is the comparison the prompt asks for
 * (B09), and it needs no Oculus API. Verification step for a real
 * machine: install Oculus with a shader pack, open
 * {@code /observatory gpu status}, confirm
 * {@code renderer=oculus, support=partial}; any deeper metric needs its
 * API audited against the installed jar first.
 */
public final class OculusAdapter implements RenderAdapter {
    @Override
    public String modId() {
        return "oculus";
    }

    @Override
    public String displayName() {
        return "Oculus";
    }

    @Override
    public LodAdapter.AdapterStatus probe(ModAttribution modIndex) {
        if (modIndex.isPresent("oculus")) {
            return new LodAdapter.AdapterStatus(LodAdapter.Support.PARTIAL,
                    "Oculus detected: a shader pack may be active (shadow/deferred passes); "
                            + "shader-pack name and per-pass costs not read (no verified Oculus API on this VM)");
        }
        return new LodAdapter.AdapterStatus(LodAdapter.Support.UNSUPPORTED, "oculus not installed");
    }

    @Override
    public RenderSnapshot poll() {
        return new RenderSnapshot("oculus", null, null, null,
                "renderer active; shader-pack name and per-pass costs not measured (no verified API); "
                        + "total level-render GPU time is still measured by timer queries");
    }
}

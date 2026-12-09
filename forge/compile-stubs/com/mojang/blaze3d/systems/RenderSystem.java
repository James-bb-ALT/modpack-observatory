// TEST-ONLY stub for offline compile-checks. This is NOT Minecraft.
// UNVERIFIED: no Minecraft jar on this VM (see Minecraft.java).
// VERIFIED (forge/README.md, M5, against mojmap): RenderSystem has
// isOnRenderThread() / recordRenderCall(Runnable). Only isOnRenderThread
// is called by the mod.
package com.mojang.blaze3d.systems;

public class RenderSystem {
    public static boolean isOnRenderThread() {
        return true;
    }

    public static void recordRenderCall(Runnable runnable) {
    }
}

// TEST-ONLY stub for offline compile-checks. This is NOT Minecraft.
// UNVERIFIED: no Minecraft jar on this VM (see Minecraft.java).
// GlStateManager._genTextures/_deleteTexture/_bindTexture/_texImage2D
// were verified present (forge/README.md, M5) but are NOT called by the
// mod — they are stubbed only so the class exists.
package com.mojang.blaze3d.platform;

public class GlStateManager {
    public static int _genTextures() {
        return 0;
    }

    public static void _deleteTexture(int id) {
    }

    public static void _bindTexture(int id) {
    }

    public static void _texImage2D(int target, int level, int internalFormat, int width, int height,
            int border, int format, int type, java.nio.IntBuffer pixels) {
    }
}

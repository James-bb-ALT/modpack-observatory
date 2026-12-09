// TEST-ONLY stub for offline compile-checks. This is NOT Minecraft.
// UNVERIFIED: no Minecraft jar on this VM (see Minecraft.java).
// InputConstants.KEY_F8 / KEY_F9 and Type.KEYSYM are the only members
// the mod uses.
package com.mojang.blaze3d.platform;

public class InputConstants {
    public static final int KEY_F8 = 297;
    public static final int KEY_F9 = 298;

    public enum Type {
        KEYSYM, SCANCODE, MOUSE
    }
}

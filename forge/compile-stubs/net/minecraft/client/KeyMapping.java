// TEST-ONLY stub for offline compile-checks. This is NOT Minecraft.
// UNVERIFIED: no Minecraft jar on this VM (see Minecraft.java).
// KeyMapping is constructed as (String, KeyConflictContext,
// InputConstants.Type, int, String) and consumeClick() is polled.
package net.minecraft.client;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraftforge.client.settings.KeyConflictContext;

public class KeyMapping {
    public KeyMapping(String description, KeyConflictContext context, InputConstants.Type type, int keyCode, String category) {
    }

    public KeyMapping(String description, int keyCode, String category) {
    }

    public boolean consumeClick() {
        return false;
    }

    public boolean isDown() {
        return false;
    }
}

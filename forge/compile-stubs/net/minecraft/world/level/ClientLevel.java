// TEST-ONLY stub for offline compile-checks. This is NOT Minecraft.
// UNVERIFIED: no Minecraft jar on this VM (see Minecraft.java).
package net.minecraft.world.level;

import net.minecraft.resources.ResourceKey;

public class ClientLevel extends Level {
    @Override
    public ResourceKey<Level> dimension() {
        return null;
    }
}

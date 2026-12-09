// TEST-ONLY stub for offline compile-checks. This is NOT Minecraft.
// UNVERIFIED: no Minecraft jar on this VM (see Minecraft.java).
// dimension() -> ResourceKey<Level> is the only member the mod uses.
package net.minecraft.world.level;

import net.minecraft.resources.ResourceKey;

public class Level implements LevelAccessor {
    public ResourceKey<Level> dimension() {
        return null;
    }
}

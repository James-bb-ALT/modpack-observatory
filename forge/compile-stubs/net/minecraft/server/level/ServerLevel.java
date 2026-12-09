// TEST-ONLY stub for offline compile-checks. This is NOT Minecraft.
// UNVERIFIED: no Minecraft jar on this VM (see Minecraft.java).
// getChunkSource() is the only member the mod uses (forge/README.md, M4).
package net.minecraft.server.level;

import net.minecraft.world.level.Level;

public class ServerLevel extends Level {
    public Object getChunkSource() {
        return null;
    }
}

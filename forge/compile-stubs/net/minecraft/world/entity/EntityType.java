// TEST-ONLY stub for offline compile-checks. This is NOT Minecraft.
// UNVERIFIED: no Minecraft jar on this VM (see Minecraft.java).
// getDescriptionId() is the only member the mod uses.
package net.minecraft.world.entity;

public class EntityType<T extends Entity> {
    public String getDescriptionId() {
        return "";
    }
}

// TEST-ONLY stub for offline compile-checks. This is NOT Minecraft.
// UNVERIFIED: no Minecraft jar on this VM (see Minecraft.java).
package net.minecraft.world.entity;

import java.util.UUID;
import net.minecraft.core.BlockPos;

public class Entity {
    public EntityType<?> getType() {
        return null;
    }

    public UUID getUUID() {
        return UUID.randomUUID();
    }

    public BlockPos blockPosition() {
        return new BlockPos(0, 0, 0);
    }

    public boolean isRemoved() {
        return false;
    }
}

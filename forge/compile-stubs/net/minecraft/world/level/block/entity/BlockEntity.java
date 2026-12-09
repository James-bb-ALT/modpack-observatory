// TEST-ONLY stub for offline compile-checks. This is NOT Minecraft.
// UNVERIFIED: no Minecraft jar on this VM (see Minecraft.java).
package net.minecraft.world.level.block.entity;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.entity.BlockEntityType;

public class BlockEntity {
    public BlockEntityType<?> getType() {
        return null;
    }

    public BlockPos getBlockPos() {
        return new BlockPos(0, 0, 0);
    }

    public boolean isRemoved() {
        return false;
    }
}

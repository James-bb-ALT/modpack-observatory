// TEST-ONLY stub for offline compile-checks. This is NOT Minecraft.
// UNVERIFIED: no Minecraft jar on this VM (see Minecraft.java).
// Members match what the mod uses (forge/README.md, M4): getStatus(),
// getPos(), getBlockEntitiesPos(), isUnsaved(), getInhabitedTime().
package net.minecraft.world.level.chunk;

import java.util.Collections;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ChunkPos;

public class ChunkAccess {
    public ChunkStatus getStatus() {
        return ChunkStatus.EMPTY;
    }

    public ChunkPos getPos() {
        return new ChunkPos(0, 0);
    }

    public Set<BlockPos> getBlockEntitiesPos() {
        return Collections.emptySet();
    }

    public boolean isUnsaved() {
        return false;
    }

    public long getInhabitedTime() {
        return 0L;
    }
}

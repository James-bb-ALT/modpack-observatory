// TEST-ONLY stub for offline compile-checks. This is NOT Forge.
// VERIFIED via javap against forge-47.2.0-universal.jar:
//   ChunkDataEvent(ChunkAccess, CompoundTag) / (ChunkAccess, LevelAccessor,
//   CompoundTag), getData() -> CompoundTag;
//   Load(ChunkAccess, CompoundTag, ChunkStatus.ChunkType) with
//   getStatus() -> ChunkStatus.ChunkType; Save(ChunkAccess, LevelAccessor,
//   CompoundTag). The real gate is ./gradlew :forge:build on Windows.
package net.minecraftforge.event.level;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ChunkStatus;

public class ChunkDataEvent extends ChunkEvent {
    private final CompoundTag data;

    public ChunkDataEvent(ChunkAccess chunk, CompoundTag data) {
        super(chunk);
        this.data = data;
    }

    public ChunkDataEvent(ChunkAccess chunk, LevelAccessor level, CompoundTag data) {
        super(chunk, level);
        this.data = data;
    }

    public CompoundTag getData() {
        return data;
    }

    public static class Load extends ChunkDataEvent {
        private final ChunkStatus.ChunkType status;

        public Load(ChunkAccess chunk, CompoundTag data, ChunkStatus.ChunkType status) {
            super(chunk, data);
            this.status = status;
        }

        public ChunkStatus.ChunkType getStatus() {
            return status;
        }
    }

    public static class Save extends ChunkDataEvent {
        public Save(ChunkAccess chunk, LevelAccessor level, CompoundTag data) {
            super(chunk, level, data);
        }
    }
}

// TEST-ONLY stub for offline compile-checks. This is NOT Forge.
// VERIFIED via javap against forge-47.2.0-universal.jar:
//   ChunkEvent(ChunkAccess[, LevelAccessor]), getChunk();
//   Load(ChunkAccess, boolean) with isNewChunk(); Unload(ChunkAccess).
// The real gate is ./gradlew :forge:build on Windows.
package net.minecraftforge.event.level;

import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.chunk.ChunkAccess;

public class ChunkEvent extends LevelEvent {
    private final ChunkAccess chunk;

    public ChunkEvent(ChunkAccess chunk) {
        super(null);
        this.chunk = chunk;
    }

    public ChunkEvent(ChunkAccess chunk, LevelAccessor level) {
        super(level);
        this.chunk = chunk;
    }

    public ChunkAccess getChunk() {
        return chunk;
    }

    public static class Load extends ChunkEvent {
        private final boolean newChunk;

        public Load(ChunkAccess chunk, boolean newChunk) {
            super(chunk);
            this.newChunk = newChunk;
        }

        public boolean isNewChunk() {
            return newChunk;
        }
    }

    public static class Unload extends ChunkEvent {
        public Unload(ChunkAccess chunk) {
            super(chunk);
        }
    }
}

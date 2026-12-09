// TEST-ONLY stub for offline compile-checks. This is NOT Forge.
// VERIFIED via javap against forge-47.2.0-universal.jar:
//   ChunkWatchEvent(ServerPlayer, ChunkPos, ServerLevel),
//   getPlayer() / getPos() / getLevel();
//   Watch(ServerPlayer, LevelChunk, ServerLevel) with getChunk();
//   UnWatch(ServerPlayer, ChunkPos, ServerLevel).
// The real gate is ./gradlew :forge:build on Windows.
package net.minecraftforge.event.level;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraftforge.eventbus.api.Event;

public class ChunkWatchEvent extends Event {
    private final ServerPlayer player;
    private final ChunkPos pos;
    private final ServerLevel level;

    public ChunkWatchEvent(ServerPlayer player, ChunkPos pos, ServerLevel level) {
        this.player = player;
        this.pos = pos;
        this.level = level;
    }

    public ServerPlayer getPlayer() {
        return player;
    }

    public ChunkPos getPos() {
        return pos;
    }

    public ServerLevel getLevel() {
        return level;
    }

    public static class Watch extends ChunkWatchEvent {
        private final LevelChunk chunk;

        public Watch(ServerPlayer player, LevelChunk chunk, ServerLevel level) {
            super(player, chunk.getPos(), level);
            this.chunk = chunk;
        }

        public LevelChunk getChunk() {
            return chunk;
        }
    }

    public static class UnWatch extends ChunkWatchEvent {
        public UnWatch(ServerPlayer player, ChunkPos pos, ServerLevel level) {
            super(player, pos, level);
        }
    }
}

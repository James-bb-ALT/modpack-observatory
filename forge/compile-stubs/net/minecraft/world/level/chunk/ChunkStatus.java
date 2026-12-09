// TEST-ONLY stub for offline compile-checks. This is NOT Minecraft.
// UNVERIFIED: no Minecraft jar on this VM (see Minecraft.java).
// VERIFIED (forge/README.md, M4, against mojmap): ChunkStatus is NOT an
// enum in 1.20.1 and has no name() method; the 12 static instances in
// registration order are EMPTY ... FULL, with getIndex(); ChunkType has
// PROTOCHUNK / LEVELCHUNK. The mod resolves status names from getIndex().
package net.minecraft.world.level.chunk;

public class ChunkStatus {
    public static final ChunkStatus EMPTY = new ChunkStatus(0);
    public static final ChunkStatus STRUCTURE_STARTS = new ChunkStatus(1);
    public static final ChunkStatus STRUCTURE_REFERENCES = new ChunkStatus(2);
    public static final ChunkStatus BIOMES = new ChunkStatus(3);
    public static final ChunkStatus NOISE = new ChunkStatus(4);
    public static final ChunkStatus SURFACE = new ChunkStatus(5);
    public static final ChunkStatus CARVERS = new ChunkStatus(6);
    public static final ChunkStatus FEATURES = new ChunkStatus(7);
    public static final ChunkStatus INITIALIZE_LIGHT = new ChunkStatus(8);
    public static final ChunkStatus LIGHT = new ChunkStatus(9);
    public static final ChunkStatus SPAWN = new ChunkStatus(10);
    public static final ChunkStatus FULL = new ChunkStatus(11);

    private final int index;

    private ChunkStatus(int index) {
        this.index = index;
    }

    public int getIndex() {
        return index;
    }

    @Override
    public String toString() {
        return "ChunkStatus[" + index + "]";
    }

    public enum ChunkType {
        PROTOCHUNK, LEVELCHUNK
    }
}

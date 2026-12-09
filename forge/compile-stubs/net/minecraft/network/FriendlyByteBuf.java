// TEST-ONLY stub for offline compile-checks. This is NOT Minecraft.
// UNVERIFIED: no Minecraft jar on this VM (see Minecraft.java).
// FriendlyByteBuf.readableBytes() is inherited Netty ByteBuf API and
// was NOT javap-verified here (no Netty jar on this VM); re-verify on
// Windows before trusting it (forge/README.md, M6).
package net.minecraft.network;

public class FriendlyByteBuf {
    public int readableBytes() {
        return 0;
    }
}

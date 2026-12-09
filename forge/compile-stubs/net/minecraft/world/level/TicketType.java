// TEST-ONLY stub for offline compile-checks. This is NOT Minecraft.
// UNVERIFIED: no Minecraft jar on this VM (see Minecraft.java).
// VERIFIED (forge/README.md, M4, against mojmap): TicketType values
// START, DRAGON, PLAYER, FORCED, LIGHT, PORTAL, POST_TELEPORT, UNKNOWN
// (+ timeout()).
package net.minecraft.world.level;

public enum TicketType {
    START, DRAGON, PLAYER, FORCED, LIGHT, PORTAL, POST_TELEPORT, UNKNOWN;

    public long timeout() {
        return 0L;
    }
}

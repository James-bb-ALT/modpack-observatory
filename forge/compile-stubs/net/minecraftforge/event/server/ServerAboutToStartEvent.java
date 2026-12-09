// TEST-ONLY stub for offline compile-checks. This is NOT Forge.
// VERIFIED via javap against forge-47.2.0-universal.jar (see
// ServerLifecycleEvent.java). The real gate is
// ./gradlew :forge:build on Windows.
package net.minecraftforge.event.server;

import net.minecraft.server.MinecraftServer;

public class ServerAboutToStartEvent extends ServerLifecycleEvent {
    public ServerAboutToStartEvent(MinecraftServer server) {
        super(server);
    }
}

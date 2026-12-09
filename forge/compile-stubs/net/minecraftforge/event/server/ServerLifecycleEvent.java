// TEST-ONLY stub for offline compile-checks. This is NOT Forge.
// VERIFIED via javap against forge-47.2.0-universal.jar:
//   ServerLifecycleEvent(MinecraftServer), getServer();
//   ServerAboutToStartEvent / ServerStartingEvent / ServerStartedEvent /
//   ServerStoppingEvent / ServerStoppedEvent each extend it with
//   ctor(MinecraftServer). The real gate is ./gradlew :forge:build on Windows.
package net.minecraftforge.event.server;

import net.minecraft.server.MinecraftServer;
import net.minecraftforge.eventbus.api.Event;

public class ServerLifecycleEvent extends Event {
    protected final MinecraftServer server;

    public ServerLifecycleEvent(MinecraftServer server) {
        this.server = server;
    }

    public MinecraftServer getServer() {
        return server;
    }
}

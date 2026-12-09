// TEST-ONLY stub for offline compile-checks. This is NOT Forge.
// VERIFIED via javap against forge-47.2.0-universal.jar:
//   GameShuttingDownEvent() with no members.
// The real gate is ./gradlew :forge:build on Windows.
package net.minecraftforge.event;

import net.minecraftforge.eventbus.api.Event;

public class GameShuttingDownEvent extends Event {
    public GameShuttingDownEvent() {
    }
}

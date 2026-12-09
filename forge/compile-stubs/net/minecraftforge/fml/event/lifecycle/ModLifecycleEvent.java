// TEST-ONLY stub for offline compile-checks. This is NOT Forge.
// VERIFIED via javap against fmlcore-47.2.0.jar:
//   ModLifecycleEvent extends Event implements IModBusEvent,
//   ctor(ModContainer), description().
// The real gate is ./gradlew :forge:build on Windows.
package net.minecraftforge.fml.event.lifecycle;

import net.minecraftforge.eventbus.api.Event;
import net.minecraftforge.fml.ModContainer;
import net.minecraftforge.fml.event.IModBusEvent;

public class ModLifecycleEvent extends Event implements IModBusEvent {
    public ModLifecycleEvent(ModContainer container) {
    }

    public final String description() {
        return "";
    }
}

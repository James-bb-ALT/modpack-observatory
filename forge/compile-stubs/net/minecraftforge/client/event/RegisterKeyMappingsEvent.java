// TEST-ONLY stub for offline compile-checks. This is NOT Forge.
// The genuine Forge source for this class pulls in
// org.apache.commons.lang3 (ArrayUtils) and org.jetbrains.annotations
// (ApiStatus), neither of which is on this VM, so this minimal stub
// keeps only the API the mod uses.
// VERIFIED via javap against forge-47.2.0-universal.jar:
//   RegisterKeyMappingsEvent extends Event implements IModBusEvent,
//   ctor(Options), register(KeyMapping).
// The real gate is ./gradlew :forge:build on Windows.
package net.minecraftforge.client.event;

import net.minecraft.client.KeyMapping;
import net.minecraft.client.Options;
import net.minecraftforge.eventbus.api.Event;
import net.minecraftforge.fml.event.IModBusEvent;

public class RegisterKeyMappingsEvent extends Event implements IModBusEvent {
    public RegisterKeyMappingsEvent(Options options) {
    }

    public void register(KeyMapping key) {
    }
}

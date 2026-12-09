// TEST-ONLY stub for offline compile-checks. This is NOT Forge.
// VERIFIED via javap against forge-47.2.0-universal.jar:
//   RegisterEvent extends Event implements IModBusEvent;
//   getRegistryKey() -> ResourceKey<? extends Registry<?>>,
//   getForgeRegistry() -> IForgeRegistry<T>.
// The real gate is ./gradlew :forge:build on Windows.
package net.minecraftforge.registries;

import net.minecraft.core.Registry;
import net.minecraft.resources.ResourceKey;
import net.minecraftforge.eventbus.api.Event;
import net.minecraftforge.fml.event.IModBusEvent;

public class RegisterEvent extends Event implements IModBusEvent {
    public <T> void register(ResourceKey<? extends Registry<T>> registry, net.minecraft.resources.ResourceLocation name, java.util.function.Supplier<T> supplier) {
    }

    public ResourceKey<? extends Registry<?>> getRegistryKey() {
        return null;
    }

    public <T> IForgeRegistry<T> getForgeRegistry() {
        return null;
    }
}

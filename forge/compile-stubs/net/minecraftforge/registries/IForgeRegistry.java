// TEST-ONLY stub for offline compile-checks. This is NOT Forge.
// VERIFIED via javap against forge-47.2.0-universal.jar: IForgeRegistry<V>
// has getKey(V) -> ResourceLocation (plus the other methods, omitted).
// The real gate is ./gradlew :forge:build on Windows.
package net.minecraftforge.registries;

import net.minecraft.resources.ResourceLocation;

public interface IForgeRegistry<V> extends Iterable<V> {
    ResourceLocation getKey(V value);
}

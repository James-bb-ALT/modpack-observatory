// TEST-ONLY stub for offline compile-checks. This is NOT Forge.
// VERIFIED via javap against forge-47.2.0-universal.jar: ForgeRegistries
// has public static final IForgeRegistry<EntityType<?>> ENTITY_TYPES
// (plus BLOCKS/ITEMS/etc., omitted — unused by the mod).
// The real gate is ./gradlew :forge:build on Windows.
package net.minecraftforge.registries;

import net.minecraft.world.entity.EntityType;

public class ForgeRegistries {
    public static final IForgeRegistry<EntityType<?>> ENTITY_TYPES = null;
}

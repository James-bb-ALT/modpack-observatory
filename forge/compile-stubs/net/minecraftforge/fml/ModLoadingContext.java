// TEST-ONLY stub for offline compile-checks. This is NOT Forge.
// VERIFIED via javap against fmlcore-47.2.0.jar: ModLoadingContext has
// get() and registerConfig(ModConfig.Type, IConfigSpec<?>[, String]).
// The real gate is ./gradlew :forge:build on Windows.
package net.minecraftforge.fml;

import net.minecraftforge.common.ForgeConfigSpec;
import net.minecraftforge.fml.config.IConfigSpec;
import net.minecraftforge.fml.config.ModConfig;

public class ModLoadingContext {
    private static final ModLoadingContext INSTANCE = new ModLoadingContext();

    public static ModLoadingContext get() {
        return INSTANCE;
    }

    public void registerConfig(ModConfig.Type type, IConfigSpec<?> spec) {
    }

    public void registerConfig(ModConfig.Type type, IConfigSpec<?> spec, String fileName) {
    }

    // ForgeConfigSpec implements IConfigSpec<ForgeConfigSpec>; the mod
    // passes it directly, so this overload documents that call site.
    public void registerConfig(ModConfig.Type type, ForgeConfigSpec spec) {
    }
}

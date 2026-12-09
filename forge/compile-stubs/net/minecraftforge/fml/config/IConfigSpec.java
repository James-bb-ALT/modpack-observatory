// TEST-ONLY stub for offline compile-checks. This is NOT Forge.
// UNVERIFIED: IConfigSpec's exact generic shape was not javap-checked
// here (ForgeConfigSpec implements IConfigSpec<ForgeConfigSpec> per the
// javap output for ForgeConfigSpec). The real gate is
// ./gradlew :forge:build on Windows.
package net.minecraftforge.fml.config;

public interface IConfigSpec<T extends IConfigSpec<T>> {
    boolean isCorrecting();

    boolean isLoaded();
}

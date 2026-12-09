// TEST-ONLY stub for offline compile-checks. This is NOT Forge.
// VERIFIED via javap against fmlloader-47.2.0.jar: FMLEnvironment has
// public static final Dist dist (plus naming/production fields).
// The real gate is ./gradlew :forge:build on Windows.
package net.minecraftforge.fml.loading;

import net.minecraftforge.api.distmarker.Dist;

public class FMLEnvironment {
    public static final Dist dist = Dist.CLIENT;
    public static final String naming = "mojmap";
    public static final boolean production = false;
    public static final boolean secureJarsEnabled = false;
}

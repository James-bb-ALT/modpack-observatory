// TEST-ONLY stub for offline compile-checks. This is NOT Forge.
// VERIFIED via javap against fmlcore-47.2.0.jar:
//   ModConfig.Type is an enum with COMMON, CLIENT, SERVER and extension().
// The real gate is ./gradlew :forge:build on Windows.
package net.minecraftforge.fml.config;

public class ModConfig {
    public enum Type {
        COMMON, CLIENT, SERVER;

        public String extension() {
            return name().toLowerCase();
        }
    }
}

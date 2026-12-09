// TEST-ONLY stub for offline compile-checks. This is NOT Forge.
// VERIFIED via javap against forgespi-7.0.1.jar: getModId(),
// getDisplayName(), getVersion() (returns ArtifactVersion; stubbed as
// Object here because the maven-artifact jar is not on this VM — the
// mod only calls toString() on it). The real gate is
// ./gradlew :forge:build on Windows.
package net.minecraftforge.forgespi.language;

public interface IModInfo {
    String getModId();

    String getDisplayName();

    Object getVersion();

    IModFileInfo getOwningFile();
}

// TEST-ONLY stub for offline compile-checks. This is NOT Forge.
// VERIFIED via javap against forgespi-7.0.1.jar: getFilePath() returns
// Path. The real gate is ./gradlew :forge:build on Windows.
package net.minecraftforge.forgespi.locating;

import java.nio.file.Path;

public interface IModFile {
    Path getFilePath();

    String getFileName();
}

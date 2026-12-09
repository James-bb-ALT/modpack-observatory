// TEST-ONLY stub for offline compile-checks. This is NOT Forge.
// VERIFIED via javap against forgespi-7.0.1.jar: getMods(),
// getFile(), getConfig() (plus the other methods listed in the real
// interface, omitted here — only what the mod uses is stubbed).
// The real gate is ./gradlew :forge:build on Windows.
package net.minecraftforge.forgespi.language;

import java.util.List;
import net.minecraftforge.forgespi.locating.IModFile;

public interface IModFileInfo {
    List<IModInfo> getMods();

    IModFile getFile();

    IConfigurable getConfig();
}

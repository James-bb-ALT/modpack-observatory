// TEST-ONLY stub for offline compile-checks. This is NOT Forge.
// VERIFIED via javap against fmlcore-47.2.0.jar: ModList.get(),
// getModFiles(), getModFileById(String), getMods(), isLoaded(String),
// size(). The real gate is ./gradlew :forge:build on Windows.
package net.minecraftforge.fml;

import java.util.Collections;
import java.util.List;
import net.minecraftforge.forgespi.language.IModFileInfo;
import net.minecraftforge.forgespi.language.IModInfo;

public class ModList {
    private static final ModList INSTANCE = new ModList();

    public static ModList get() {
        return INSTANCE;
    }

    public List<IModFileInfo> getModFiles() {
        return Collections.emptyList();
    }

    public IModFileInfo getModFileById(String modId) {
        return null;
    }

    public List<IModInfo> getMods() {
        return Collections.emptyList();
    }

    public boolean isLoaded(String modId) {
        return false;
    }

    public int size() {
        return 0;
    }
}

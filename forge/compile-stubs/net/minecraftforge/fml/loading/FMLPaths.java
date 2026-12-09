// TEST-ONLY stub for offline compile-checks. This is NOT Forge.
// VERIFIED via javap against fmlloader-47.2.0.jar: FMLPaths is an enum
// with GAMEDIR/MODSDIR/CONFIGDIR/FMLCONFIG and get() returning Path.
// The real gate is ./gradlew :forge:build on Windows.
package net.minecraftforge.fml.loading;

import java.nio.file.Path;

public enum FMLPaths {
    GAMEDIR, MODSDIR, CONFIGDIR, FMLCONFIG;

    public Path relative() {
        return Path.of(".");
    }

    public Path get() {
        return Path.of(".");
    }
}

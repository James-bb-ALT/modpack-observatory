// TEST-ONLY stub for offline compile-checks. This is NOT Forge.
// VERIFIED via javap against fmlcore-47.2.0.jar: ModContainer is abstract
// with getModId() / getNamespace() (final). The real gate is
// ./gradlew :forge:build on Windows.
package net.minecraftforge.fml;

import net.minecraftforge.forgespi.language.IModInfo;

public abstract class ModContainer {
    protected final String modId;
    protected final String namespace;
    protected final IModInfo modInfo;

    public ModContainer(IModInfo modInfo) {
        this.modInfo = modInfo;
        this.modId = modInfo == null ? "" : modInfo.getModId();
        this.namespace = modId;
    }

    protected ModContainer() {
        this.modInfo = null;
        this.modId = "";
        this.namespace = "";
    }

    public final String getModId() {
        return modId;
    }

    public final String getNamespace() {
        return namespace;
    }
}

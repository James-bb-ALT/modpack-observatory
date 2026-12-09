// TEST-ONLY stub for offline compile-checks. This is NOT Forge.
// UNVERIFIED: the fml api jar (net.minecraftforge.api) is not present on
// this VM, so Dist could not be checked with javap. The real gate is
// ./gradlew :forge:build on Windows.
package net.minecraftforge.api.distmarker;

public enum Dist {
    CLIENT, DEDICATED_SERVER;

    public boolean isClient() {
        return this == CLIENT;
    }

    public boolean isDedicatedServer() {
        return this == DEDICATED_SERVER;
    }
}

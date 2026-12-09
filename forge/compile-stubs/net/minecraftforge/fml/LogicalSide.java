// TEST-ONLY stub for offline compile-checks. This is NOT Forge.
// UNVERIFIED: the fml api jar is not present on this VM, so LogicalSide
// could not be checked with javap. The real gate is
// ./gradlew :forge:build on Windows.
package net.minecraftforge.fml;

public enum LogicalSide {
    CLIENT, SERVER;

    public boolean isClient() {
        return this == CLIENT;
    }

    public boolean isServer() {
        return this == SERVER;
    }
}

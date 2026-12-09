// TEST-ONLY stub for offline compile-checks. This is NOT Forge.
// UNVERIFIED: IKeyConflictContext is the interface KeyConflictContext
// implements (per the javap output for KeyConflictContext); its own
// methods are not used by the mod. The real gate is
// ./gradlew :forge:build on Windows.
package net.minecraftforge.client.settings;

public interface IKeyConflictContext {
}

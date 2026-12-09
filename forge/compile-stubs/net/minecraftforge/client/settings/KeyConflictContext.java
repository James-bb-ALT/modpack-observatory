// TEST-ONLY stub for offline compile-checks. This is NOT Forge.
// VERIFIED via javap against forge-47.2.0-universal.jar:
//   KeyConflictContext is an abstract class (enum-like) implementing
//   IKeyConflictContext, with public static final UNIVERSAL, GUI,
//   IN_GAME. The real gate is ./gradlew :forge:build on Windows.
package net.minecraftforge.client.settings;

public abstract class KeyConflictContext implements IKeyConflictContext {
    public static final KeyConflictContext UNIVERSAL = new KeyConflictContext() {
    };
    public static final KeyConflictContext GUI = new KeyConflictContext() {
    };
    public static final KeyConflictContext IN_GAME = new KeyConflictContext() {
    };
}

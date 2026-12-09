// TEST-ONLY stub for offline compile-checks. This is NOT Forge.
// UNVERIFIED: ModLoadingStage is referenced by the lifecycle-event
// constructors; its exact values could not be checked here (no
// dedicated javap run — the values are not used by the mod sources).
// The real gate is ./gradlew :forge:build on Windows.
package net.minecraftforge.fml;

public enum ModLoadingStage {
    CONSTRUCT, COMMON_SETUP, SIDED_SETUP, ENQUEUE_IMC, PROCESS_IMC, COMPLETE, DONE, ERROR
}

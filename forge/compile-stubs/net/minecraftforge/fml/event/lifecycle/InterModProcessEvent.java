// TEST-ONLY stub for offline compile-checks. This is NOT Forge.
// VERIFIED via javap against fmlcore-47.2.0.jar: each lifecycle event
// extends ParallelDispatchEvent with ctor(ModContainer, ModLoadingStage).
// The real gate is ./gradlew :forge:build on Windows.
package net.minecraftforge.fml.event.lifecycle;

import net.minecraftforge.fml.ModContainer;
import net.minecraftforge.fml.ModLoadingStage;

public class InterModProcessEvent extends ParallelDispatchEvent {
    public InterModProcessEvent(ModContainer container, ModLoadingStage stage) {
        super(container, stage);
    }
}

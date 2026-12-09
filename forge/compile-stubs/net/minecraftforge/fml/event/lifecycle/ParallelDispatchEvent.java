// TEST-ONLY stub for offline compile-checks. This is NOT Forge.
// VERIFIED via javap against fmlcore-47.2.0.jar: ParallelDispatchEvent
// extends ModLifecycleEvent, ctor(ModContainer, ModLoadingStage),
// enqueueWork(Runnable) and enqueueWork(Supplier<T>) returning
// CompletableFuture. The real gate is ./gradlew :forge:build on Windows.
package net.minecraftforge.fml.event.lifecycle;

import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;
import net.minecraftforge.fml.ModContainer;
import net.minecraftforge.fml.ModLoadingStage;

public class ParallelDispatchEvent extends ModLifecycleEvent {
    public ParallelDispatchEvent(ModContainer container, ModLoadingStage stage) {
        super(container);
    }

    public CompletableFuture<Void> enqueueWork(Runnable runnable) {
        return CompletableFuture.completedFuture(null);
    }

    public <T> CompletableFuture<T> enqueueWork(Supplier<T> supplier) {
        return CompletableFuture.completedFuture(supplier.get());
    }
}

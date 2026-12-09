// TEST-ONLY stub for offline compile-checks. This is NOT Forge.
// VERIFIED via javap against fmlcore-47.2.0.jar: DistExecutor has
// unsafeRunWhenOn(Dist, Supplier<Runnable>) (plus the other run/call
// variants, omitted here — only unsafeRunWhenOn is used by the mod).
// The real gate is ./gradlew :forge:build on Windows.
package net.minecraftforge.fml;

import java.util.function.Supplier;
import net.minecraftforge.api.distmarker.Dist;

public final class DistExecutor {
    private DistExecutor() {
    }

    public static void unsafeRunWhenOn(Dist dist, Supplier<Runnable> toRun) {
    }
}

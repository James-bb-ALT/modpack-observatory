// TEST-ONLY stub for offline compile-checks. This is NOT Forge.
// UNVERIFIED: MinecraftForge.EVENT_BUS is a public static final
// IEventBus in real Forge; the field type/name is what the mod sources
// require. The real gate is ./gradlew :forge:build on Windows.
package net.minecraftforge.common;

import net.minecraftforge.eventbus.api.IEventBus;

public class MinecraftForge {
    public static final IEventBus EVENT_BUS = null;
}

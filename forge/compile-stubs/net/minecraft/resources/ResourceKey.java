// TEST-ONLY stub for offline compile-checks. This is NOT Minecraft.
// UNVERIFIED: no Minecraft jar on this VM (see Minecraft.java).
// location() -> ResourceLocation is the only member the mod uses.
package net.minecraft.resources;

import net.minecraft.core.Registry;

public class ResourceKey<T> {
    public ResourceLocation location() {
        return new ResourceLocation("minecraft", "overworld");
    }

    public static <T> ResourceKey<T> create(ResourceKey<? extends Registry<T>> registry, ResourceLocation location) {
        return new ResourceKey<>();
    }
}

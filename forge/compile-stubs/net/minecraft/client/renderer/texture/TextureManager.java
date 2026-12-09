// TEST-ONLY stub for offline compile-checks. This is NOT Minecraft.
// UNVERIFIED: no Minecraft jar on this VM (see Minecraft.java).
// VERIFIED (forge/README.md, M5, mojmap): TextureManager has the field
// byPath (obfuscated 'c' in 1.20.1) and bindForSetup/getTexture/
// register/release. The mod only reads byPath reflectively (count only).
package net.minecraft.client.renderer.texture;

import java.util.HashMap;
import java.util.Map;
import net.minecraft.resources.ResourceLocation;

public class TextureManager {
    public Map<ResourceLocation, Object> byPath = new HashMap<>();

    public void bindForSetup(ResourceLocation location) {
    }

    public Object getTexture(ResourceLocation location) {
        return null;
    }

    public void register(ResourceLocation location, Object texture) {
    }

    public void release(ResourceLocation location) {
    }
}

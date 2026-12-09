// TEST-ONLY stub for offline compile-checks. This is NOT Minecraft.
// UNVERIFIED: no Minecraft jar on this VM (see Minecraft.java).
package net.minecraft.resources;

public class ResourceLocation {
    private final String namespace;
    private final String path;

    public ResourceLocation(String namespace, String path) {
        this.namespace = namespace;
        this.path = path;
    }

    public ResourceLocation(String location) {
        String[] parts = location.split(":", 2);
        this.namespace = parts.length > 1 ? parts[0] : "minecraft";
        this.path = parts.length > 1 ? parts[1] : parts[0];
    }

    public String getNamespace() {
        return namespace;
    }

    public String getPath() {
        return path;
    }

    @Override
    public String toString() {
        return namespace + ":" + path;
    }
}

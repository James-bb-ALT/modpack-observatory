// TEST-ONLY stub for offline compile-checks. This is NOT Minecraft.
// UNVERIFIED: no Minecraft jar on this VM (see Minecraft.java).
// literal(String) / translatable(String, Object...) are the only
// members the mod uses.
package net.minecraft.network.chat;

public class Component {
    private final String text;

    private Component(String text) {
        this.text = text;
    }

    public static Component literal(String text) {
        return new Component(text);
    }

    public static Component translatable(String key, Object... args) {
        return new Component(key);
    }

    @Override
    public String toString() {
        return text;
    }
}

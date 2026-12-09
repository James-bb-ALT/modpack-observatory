// TEST-ONLY stub for offline compile-checks. This is NOT Minecraft.
// UNVERIFIED: no Minecraft jar is on this VM, so Minecraft's members
// could not be checked with javap; only the mojmap class names in
// ~/workspace/.tmp/client.txt were confirmed. Member signatures match
// what the mod sources require. The real gate is
// ./gradlew :forge:build on Windows.
package net.minecraft.client;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ClientLevel;

public class Minecraft {
    public Screen screen;
    public Player player;
    public ClientLevel level;
    public Font font;

    private static final Minecraft INSTANCE = new Minecraft();

    public static Minecraft getInstance() {
        return INSTANCE;
    }

    public boolean isPaused() {
        return false;
    }

    public TextureManager getTextureManager() {
        return null;
    }

    public LocalPlayer getPlayer() {
        return null;
    }
}

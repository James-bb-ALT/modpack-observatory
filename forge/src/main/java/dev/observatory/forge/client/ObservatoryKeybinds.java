package dev.observatory.forge.client;

import com.mojang.blaze3d.platform.InputConstants;

import dev.observatory.forge.ObservatoryMod;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraftforge.client.event.InputEvent;
import net.minecraftforge.client.event.RegisterKeyMappingsEvent;
import net.minecraftforge.client.settings.KeyConflictContext;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import org.lwjgl.glfw.GLFW;

/**
 * Client-only keybinds (registered on the mod event bus).
 *
 * <p>Defaults: F9 toggles the HUD, F8 marks an event in the active
 * session. Both are rebindable in the vanilla Controls screen under the
 * "Modpack Observatory" category; no keybind is hard-wired to a fixed key.
 */
public final class ObservatoryKeybinds {
    private static final String CATEGORY = "key.observatory.category";

    private final ObservatoryMod mod;

    private final KeyMapping toggleHud = new KeyMapping(
            "key.observatory.toggleHud",
            KeyConflictContext.IN_GAME,
            InputConstants.Type.KEYSYM,
            InputConstants.KEY_F9,
            CATEGORY);

    private final KeyMapping markEvent = new KeyMapping(
            "key.observatory.mark",
            KeyConflictContext.IN_GAME,
            InputConstants.Type.KEYSYM,
            InputConstants.KEY_F8,
            CATEGORY);

    public ObservatoryKeybinds(ObservatoryMod mod) {
        this.mod = mod;
    }

    public void register(RegisterKeyMappingsEvent event) {
        event.register(toggleHud);
        event.register(markEvent);
    }

    @SubscribeEvent
    public void onKeyInput(InputEvent.Key event) {
        if (event.getAction() != GLFW.GLFW_PRESS) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc.screen != null || mc.player == null) {
            return;
        }
        if (toggleHud.getKey().getType() == InputConstants.Type.KEYSYM
                && toggleHud.getKey().getValue() == event.getKey()) {
            boolean on = ObservatoryHud.toggle();
            mc.player.displayClientMessage(
                    Component.literal("Observatory HUD: " + (on ? "ON" : "OFF") + " (F9)"), true);
        }
    }

    @SubscribeEvent
    public void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) {
            return;
        }
        while (toggleHud.consumeClick()) {
            // Handled immediately via InputEvent.Key to avoid conflicts with other F9 keybinds.
        }
        while (markEvent.consumeClick()) {
            if (mod.recorder().isRecording()) {
                mod.recorder().mark("keybind");
            }
        }
    }
}

package dev.observatory.forge.client;

import com.mojang.blaze3d.platform.InputConstants;

import dev.observatory.forge.ObservatoryMod;
import net.minecraft.client.KeyMapping;
import net.minecraftforge.client.event.RegisterKeyMappingsEvent;
import net.minecraftforge.client.settings.KeyConflictContext;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;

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
    public void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) {
            return;
        }
        while (toggleHud.consumeClick()) {
            ObservatoryHud.toggle();
        }
        while (markEvent.consumeClick()) {
            if (mod.recorder().isRecording()) {
                mod.recorder().mark("keybind");
            }
        }
    }
}

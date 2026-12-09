// TEST-ONLY stub for offline compile-checks. This is NOT Forge.
// The genuine Forge source for this class pulls in
// org.jetbrains.annotations (ApiStatus), which is not on this VM, so
// this minimal stub keeps only the API the mod uses.
// UNVERIFIED: the exact RenderGuiEvent shape was not javap-checked
// here; getWindow() / getGuiGraphics() / getPartialTick() and the
// Pre / Post subclasses match what the mod sources require.
// The real gate is ./gradlew :forge:build on Windows.
package net.minecraftforge.client.event;

import com.mojang.blaze3d.platform.Window;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraftforge.eventbus.api.Event;

public abstract class RenderGuiEvent extends Event {
    public Window getWindow() {
        return null;
    }

    public GuiGraphics getGuiGraphics() {
        return null;
    }

    public float getPartialTick() {
        return 0f;
    }

    public static class Pre extends RenderGuiEvent {
    }

    public static class Post extends RenderGuiEvent {
    }
}

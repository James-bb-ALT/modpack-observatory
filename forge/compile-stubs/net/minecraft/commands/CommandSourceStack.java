// TEST-ONLY stub for offline compile-checks. This is NOT Minecraft.
// UNVERIFIED: no Minecraft jar on this VM (see Minecraft.java).
// sendSuccess(Supplier<Component>, boolean) / sendFailure(Component)
// are the only members the mod uses.
package net.minecraft.commands;

import java.util.function.Supplier;
import net.minecraft.network.chat.Component;

public class CommandSourceStack {
    public boolean hasPermission(int level) {
        return false;
    }

    public void sendSuccess(Supplier<Component> message, boolean broadcastToOps) {
    }

    public void sendFailure(Component message) {
    }
}

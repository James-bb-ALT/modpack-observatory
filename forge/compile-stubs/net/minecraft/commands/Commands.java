// TEST-ONLY stub for offline compile-checks. This is NOT Minecraft.
// UNVERIFIED: no Minecraft jar on this VM (see Minecraft.java).
// Commands.literal(String) / argument(String, ArgumentType) and the
// CommandSelection enum are the only members the mod uses.
package net.minecraft.commands;

import com.mojang.brigadier.arguments.ArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;

public class Commands {
    public enum CommandSelection {
        ALL, DEDICATED, INTEGRATED
    }

    public static LiteralArgumentBuilder<CommandSourceStack> literal(String name) {
        return new LiteralArgumentBuilder<>(name);
    }

    public static <T> RequiredArgumentBuilder<CommandSourceStack, T> argument(String name, ArgumentType<T> type) {
        return new RequiredArgumentBuilder<>(name, type);
    }
}

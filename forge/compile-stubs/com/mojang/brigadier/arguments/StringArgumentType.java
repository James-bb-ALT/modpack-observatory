// TEST-ONLY stub for offline compile-checks. This is NOT Brigadier.
// UNVERIFIED: the brigadier jar (com.mojang:brigadier:1.1.8) is not on
// this VM; only the 1.20.1 version manifest names it (forge/README.md,
// M6). StringArgumentType.string() / greedyString() / getString() are
// canonical Brigadier API. The real gate is ./gradlew :forge:build on
// Windows.
package com.mojang.brigadier.arguments;

import com.mojang.brigadier.context.CommandContext;

public class StringArgumentType implements ArgumentType<String> {
    public static StringArgumentType string() {
        return new StringArgumentType();
    }

    public static StringArgumentType greedyString() {
        return new StringArgumentType();
    }

    public static String getString(CommandContext<?> context, String name) {
        return context.getArgument(name, String.class);
    }

    @Override
    public String parse(com.mojang.brigadier.StringReader reader) {
        return "";
    }
}

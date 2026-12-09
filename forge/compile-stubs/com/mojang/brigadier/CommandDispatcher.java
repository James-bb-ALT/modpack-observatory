// TEST-ONLY stub for offline compile-checks. This is NOT Brigadier.
// UNVERIFIED: the brigadier jar is not on this VM (see
// StringArgumentType.java). The real gate is
// ./gradlew :forge:build on Windows.
package com.mojang.brigadier;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;

public class CommandDispatcher<S> {
    public int register(LiteralArgumentBuilder<S> command) {
        return 0;
    }
}

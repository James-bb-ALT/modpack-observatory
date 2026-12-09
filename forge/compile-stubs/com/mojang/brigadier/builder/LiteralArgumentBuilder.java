// TEST-ONLY stub for offline compile-checks. This is NOT Brigadier.
// UNVERIFIED: the brigadier jar is not on this VM (see
// StringArgumentType.java). The real gate is
// ./gradlew :forge:build on Windows.
package com.mojang.brigadier.builder;

public class LiteralArgumentBuilder<S> extends ArgumentBuilder<S, LiteralArgumentBuilder<S>> {
    public LiteralArgumentBuilder(String literal) {
    }
}

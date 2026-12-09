// TEST-ONLY stub for offline compile-checks. This is NOT Brigadier.
// UNVERIFIED: the brigadier jar is not on this VM (see
// StringArgumentType.java). The real gate is
// ./gradlew :forge:build on Windows.
package com.mojang.brigadier.builder;

import com.mojang.brigadier.arguments.ArgumentType;

public class RequiredArgumentBuilder<S, T> extends ArgumentBuilder<S, RequiredArgumentBuilder<S, T>> {
    public RequiredArgumentBuilder(String name, ArgumentType<T> type) {
    }
}

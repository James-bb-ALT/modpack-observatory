// TEST-ONLY stub for offline compile-checks. This is NOT Brigadier.
// UNVERIFIED: the brigadier jar is not on this VM (see
// StringArgumentType.java). The real gate is
// ./gradlew :forge:build on Windows.
package com.mojang.brigadier.builder;

import com.mojang.brigadier.Command;
import com.mojang.brigadier.context.CommandContext;
import java.util.function.Predicate;

public abstract class ArgumentBuilder<S, T extends ArgumentBuilder<S, T>> {
    @SuppressWarnings("unchecked")
    public T then(ArgumentBuilder<S, ?> argument) {
        return (T) this;
    }

    @SuppressWarnings("unchecked")
    public T executes(Command<S> command) {
        return (T) this;
    }

    @SuppressWarnings("unchecked")
    public T requires(Predicate<S> requirement) {
        return (T) this;
    }
}

// TEST-ONLY stub for offline compile-checks. This is NOT Brigadier.
// UNVERIFIED: the brigadier jar is not on this VM (see
// StringArgumentType.java). The real gate is
// ./gradlew :forge:build on Windows.
package com.mojang.brigadier.context;

public class CommandContext<S> {
    private final S source;

    public CommandContext(S source) {
        this.source = source;
    }

    public S getSource() {
        return source;
    }

    public <V> V getArgument(String name, Class<V> clazz) {
        return null;
    }
}

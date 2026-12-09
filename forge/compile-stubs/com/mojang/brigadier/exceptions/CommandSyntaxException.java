// TEST-ONLY stub for offline compile-checks. This is NOT Brigadier.
// UNVERIFIED: the brigadier jar is not on this VM (see
// StringArgumentType.java). The real gate is
// ./gradlew :forge:build on Windows.
package com.mojang.brigadier.exceptions;

public class CommandSyntaxException extends Exception {
    public CommandSyntaxException(String message) {
        super(message);
    }
}

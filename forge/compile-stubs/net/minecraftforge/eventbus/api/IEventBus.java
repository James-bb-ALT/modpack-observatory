// TEST-ONLY stub for offline compile-checks. This is NOT Forge.
// UNVERIFIED: the eventbus jar is not present on this VM (see Event.java).
// The real gate is ./gradlew :forge:build on Windows.
package net.minecraftforge.eventbus.api;

import java.util.function.Consumer;

public interface IEventBus {
    <T extends Event> void addListener(Consumer<T> consumer);

    void register(Object target);

    void unregister(Object target);

    <T extends Event> T post(T event);
}

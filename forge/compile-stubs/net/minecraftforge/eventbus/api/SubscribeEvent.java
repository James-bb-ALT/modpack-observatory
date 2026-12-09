// TEST-ONLY stub for offline compile-checks. This is NOT Forge.
// UNVERIFIED: the eventbus jar is not present on this VM (see Event.java).
// The real gate is ./gradlew :forge:build on Windows.
package net.minecraftforge.eventbus.api;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.METHOD)
public @interface SubscribeEvent {
}

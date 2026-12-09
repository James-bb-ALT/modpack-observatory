// TEST-ONLY stub for offline compile-checks. This is NOT Forge.
// VERIFIED via javap against forge-47.2.0-universal.jar: NetworkDirection
// is an enum with PLAY_TO_SERVER, PLAY_TO_CLIENT, LOGIN_TO_SERVER,
// LOGIN_TO_CLIENT (plus reply()/directionFor()/getEvent() — omitted,
// unused by the mod). The real gate is ./gradlew :forge:build on Windows.
package net.minecraftforge.network;

public enum NetworkDirection {
    PLAY_TO_SERVER, PLAY_TO_CLIENT, LOGIN_TO_SERVER, LOGIN_TO_CLIENT
}

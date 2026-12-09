# Compile-check stubs (TEST-ONLY)

These are **test-only stubs** for offline compile-checks of the Forge
mod sources in `forge/src/`. They are **NOT Forge, NOT Minecraft, NOT
Brigadier, NOT Log4j2, NOT LWJGL** — they are minimal hand-written
classes with the same package, name and member signatures the mod
sources reference, so `javac` can type-check the mod without a real
Forge/Minecraft environment.

## What this tree is for

- `javac` compile-check of all `forge/src/main/java` +
  `forge/src/test/java` sources (57 files), plus running the 83 Forge
  unit tests with the JUnit Platform Console Standalone jar.
- Catching type errors early (this check has already caught real bugs:
  `ChunkStatus.name()` does not exist, there is no
  `ForgeConfigSpec.StringValue`, `RegistrationChangeType` has only
  `REGISTER`/`UNREGISTER`).

## What it is NOT

- Not a substitute for the real gate: `./gradlew :forge:build` on a
  machine with JDK 17 + internet (Windows), then `runClient` /
  `runServer` in a real Forge 1.20.1-47.2.0 instance. The stubs return
  null/empty values; nothing here can run inside Minecraft.
- Not a copy of Forge/Minecraft code, except for two files copied
  verbatim from the genuine Forge sources (LGPL-2.1-only, headers
  intact): `net/minecraftforge/event/TickEvent.java` and
  `net/minecraftforge/event/RegisterCommandsEvent.java`. Everything
  else is a minimal stub written for this repo.

## Verification status

Every stub file header says whether its signatures are **VERIFIED**
(checked with `javap` against the real Forge 47.2.0 jars in
`~/workspace/.tmp/` — `forge-47.2.0-universal.jar`,
`fmlcore-47.2.0.jar`, `fmlloader-47.2.0.jar`, `forgespi-7.0.1.jar` —
or against the real LWJGL 3.3.1 jars) or **UNVERIFIED** (the jar was
not available on this VM, so the signature is exactly what the mod
sources require and must be re-verified on Windows):

| Area | Status | Reason |
|---|---|---|
| Forge events, FML lifecycle, registries, network, forgespi, `ForgeConfigSpec.Builder`, `KeyConflictContext` | VERIFIED via `javap` | jars present |
| `net.minecraftforge.eventbus.api` (`Event`, `IEventBus`, `SubscribeEvent`, `Cancelable`) | UNVERIFIED | eventbus jar not present on this VM |
| `net.minecraftforge.api.distmarker.Dist`, `LogicalSide` | UNVERIFIED | fml api jar not present |
| All `net.minecraft.*` / `com.mojang.blaze3d.*` members | UNVERIFIED | no Minecraft jar on this VM; only mojmap class names (`client.txt`) confirmed |
| Brigadier (`com.mojang.brigadier.*`) | UNVERIFIED | no brigadier jar; only the 1.20.1 manifest naming `com.mojang:brigadier:1.1.8` |
| Log4j2 (`org.apache.logging.log4j.*`) | UNVERIFIED | no Log4j2 jar on this VM |
| `org.joml.Matrix4f` | UNVERIFIED | joml jar not present; parameter type only |
| `RenderGuiEvent` | UNVERIFIED | genuine source needs `org.jetbrains.annotations` (absent); minimal stub kept |
| `IModInfo.getVersion()` | returns `Object` in the stub | real type is `ArtifactVersion` (maven-artifact jar absent); the mod only calls `toString()` on it |
| `NetworkEvent.Context.attr()` | stubbed with `Object` | real type is Netty `Attribute<T>`; netty is not on this VM and the mod never calls it |

One correction the rebuild established: `NetworkEvent$Context` **does**
have `getSender()` and `getNetworkManager()` in Forge 47.2.0 (javap,
2026-12-09) — the M6 README claim that it does not was wrong. The mod
never calls them.

## Layout

Package directories mirror the real packages, e.g.
`net/minecraftforge/event/level/ChunkDataEvent.java`,
`net/minecraft/client/Minecraft.java`. Stubs contain only the members
the mod sources use, plus constructors needed by the stub hierarchy.

## How to run the check

```bash
export JAVA_HOME=/home/hatch/jdk17 PATH=$JAVA_HOME/bin:$PATH
LWJGL=~/downloads   # lwjgl-3.3.1.jar + lwjgl-opengl-3.3.1.jar (real jars)
JUNIT=~/workspace/.tmp/junit-platform-console-standalone-1.10.1.jar
rm -rf /tmp/forge-classes && mkdir -p /tmp/forge-classes
javac -encoding UTF-8 -cp "$JUNIT:$LWJGL/lwjgl-3.3.1.jar:$LWJGL/lwjgl-opengl-3.3.1.jar" \
  -d /tmp/forge-classes \
  $(find forge/compile-stubs -name '*.java') \
  $(find forge/src/main/java forge/src/test/java -name '*.java')
java -jar "$JUNIT" --class-path /tmp/forge-classes --scan-class-path
# expected: 83 tests found, 83 successful, 0 failed
```

Or simply: `bash scripts/release-smoke.sh` (the `forge-tests` step
defaults to this tree).

## History

The previous stub tree lived in `/tmp/m4-stubs` (a 512 MB tmpfs) and
was lost on a VM restart; only 5 early stubs survived in
`~/workspace/.tmp/`, of which 2 (TickEvent, RegisterCommandsEvent)
were reused verbatim and 2 more (RenderGuiEvent,
RegisterKeyMappingsEvent) were replaced by minimal stubs because the
genuine sources need `org.jetbrains.annotations` /
`org.apache.commons.lang3`, which are not on this VM. This tree lives
in the repo so it survives restarts and is committed with the code.

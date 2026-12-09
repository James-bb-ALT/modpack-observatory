// TEST-ONLY stub for offline compile-checks. This is NOT Forge.
// VERIFIED via javap against forge-47.2.0-universal.jar:
//   LevelEvent(LevelAccessor), getLevel() -> LevelAccessor;
//   nested Load / Unload / Save (each ctor(LevelAccessor)).
// The real gate is ./gradlew :forge:build on Windows.
package net.minecraftforge.event.level;

import net.minecraft.world.level.LevelAccessor;
import net.minecraftforge.eventbus.api.Event;

public class LevelEvent extends Event {
    private final LevelAccessor level;

    public LevelEvent(LevelAccessor level) {
        this.level = level;
    }

    public LevelAccessor getLevel() {
        return level;
    }

    public static class Load extends LevelEvent {
        public Load(LevelAccessor level) {
            super(level);
        }
    }

    public static class Unload extends LevelEvent {
        public Unload(LevelAccessor level) {
            super(level);
        }
    }

    public static class Save extends LevelEvent {
        public Save(LevelAccessor level) {
            super(level);
        }
    }
}

// TEST-ONLY stub for offline compile-checks. This is NOT Forge.
// VERIFIED via javap against forge-47.2.0-universal.jar:
//   EntityJoinLevelEvent(Entity, Level[, boolean]),
//   getLevel() -> Level, loadedFromDisk().
// The real gate is ./gradlew :forge:build on Windows.
package net.minecraftforge.event.entity;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;

public class EntityJoinLevelEvent extends EntityEvent {
    private final Level level;

    public EntityJoinLevelEvent(Entity entity, Level level) {
        super(entity);
        this.level = level;
    }

    public EntityJoinLevelEvent(Entity entity, Level level, boolean loadedFromDisk) {
        super(entity);
        this.level = level;
    }

    public Level getLevel() {
        return level;
    }

    public boolean loadedFromDisk() {
        return false;
    }
}

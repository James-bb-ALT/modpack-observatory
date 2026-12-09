// TEST-ONLY stub for offline compile-checks. This is NOT Forge.
// VERIFIED via javap against forge-47.2.0-universal.jar:
//   RenderLevelStageEvent(Stage, LevelRenderer, PoseStack, Matrix4f,
//   int, float, Camera, Frustum), getStage() -> Stage;
//   Stage is a CLASS (not an enum) with public static final Stage
//   AFTER_SKY, AFTER_SOLID_BLOCKS, AFTER_CUTOUT_MIPPED_BLOCKS_BLOCKS,
//   AFTER_CUTOUT_BLOCKS, AFTER_ENTITIES, AFTER_BLOCK_ENTITIES,
//   AFTER_TRANSLUCENT_BLOCKS, AFTER_TRIPWIRE_BLOCKS, AFTER_PARTICLES,
//   AFTER_WEATHER, AFTER_LEVEL.
// The real gate is ./gradlew :forge:build on Windows.
package net.minecraftforge.client.event;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Camera;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraftforge.eventbus.api.Event;
import org.joml.Matrix4f;

public class RenderLevelStageEvent extends Event {
    private final Stage stage;

    public RenderLevelStageEvent(Stage stage, LevelRenderer renderer, PoseStack poseStack,
            Matrix4f projectionMatrix, int renderTick, float partialTick,
            Camera camera, Frustum frustum) {
        this.stage = stage;
    }

    public Stage getStage() {
        return stage;
    }

    public static class Stage {
        public static final Stage AFTER_SKY = new Stage("AFTER_SKY");
        public static final Stage AFTER_SOLID_BLOCKS = new Stage("AFTER_SOLID_BLOCKS");
        public static final Stage AFTER_CUTOUT_MIPPED_BLOCKS_BLOCKS = new Stage("AFTER_CUTOUT_MIPPED_BLOCKS_BLOCKS");
        public static final Stage AFTER_CUTOUT_BLOCKS = new Stage("AFTER_CUTOUT_BLOCKS");
        public static final Stage AFTER_ENTITIES = new Stage("AFTER_ENTITIES");
        public static final Stage AFTER_BLOCK_ENTITIES = new Stage("AFTER_BLOCK_ENTITIES");
        public static final Stage AFTER_TRANSLUCENT_BLOCKS = new Stage("AFTER_TRANSLUCENT_BLOCKS");
        public static final Stage AFTER_TRIPWIRE_BLOCKS = new Stage("AFTER_TRIPWIRE_BLOCKS");
        public static final Stage AFTER_PARTICLES = new Stage("AFTER_PARTICLES");
        public static final Stage AFTER_WEATHER = new Stage("AFTER_WEATHER");
        public static final Stage AFTER_LEVEL = new Stage("AFTER_LEVEL");

        private final String name;

        private Stage(String name) {
            this.name = name;
        }

        @Override
        public String toString() {
            return name;
        }
    }
}

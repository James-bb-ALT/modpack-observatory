package dev.observatory.forge;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.EntityJoinLevelEvent;
import net.minecraftforge.event.entity.EntityLeaveLevelEvent;
import net.minecraftforge.event.level.ChunkEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.registries.ForgeRegistries;

/**
 * Entity / block-entity tracking (M4, prompt §4.5).
 *
 * <p>Event-based only, zero mixins. Verified Forge 1.20.1 symbols
 * (real Forge 47.2.0 jar + mojmap): {@code EntityJoinLevelEvent} /
 * {@code EntityLeaveLevelEvent} ({@code getEntity()},
 * {@code getLevel()}), {@code TickEvent.LevelTickEvent}
 * ({@code level} field, {@code Phase.START}/{@code END}),
 * {@code ChunkAccess#getBlockEntitiesPos()},
 * {@code ForgeRegistries.ENTITY_TYPES#getKey(EntityType)}.
 *
 * <p>What is measured: joins/leaves per entity registry id and per
 * dimension, live counts per type, block-entity counts per chunk at load
 * time, and per-dimension level-tick duration (the level tick is the
 * only tick cost measured here).
 *
 * <p>What is <b>not</b> measured, honestly: per-entity and per-block-
 * entity tick cost. There is no Forge event with a duration for one
 * entity's tick — {@code LivingEvent.LivingTickEvent} fires per living
 * entity per tick but carries no phase, so a duration cannot be taken
 * from it without wrapping every tick, and block entities have no tick
 * event at all. Measuring them would need a mixin or a per-entity
 * sampler that this slice does not ship. Counts and level-tick time are
 * reported side by side so a human can correlate them; no per-type
 * cost is ever synthesized from counts. Position export is off by
 * default ({@code exportEntityPositions=false}); when on, only chunk
 * coordinates are recorded, never exact block positions.
 */
public final class EntityTracker {
    public static final String CAPABILITY_GAP =
            "per-entity / per-block-entity tick cost not measured: no Forge "
                    + "1.20.1 event carries one entity's tick duration "
                    + "(LivingTickEvent has no phase; block entities have no tick "
                    + "event); a mixin into the entity/block-entity tick loop is "
                    + "required and is not shipped in this slice";

    private static final int MAX_TYPES = 512;

    private final Map<String, Long> liveByType = new LinkedHashMap<>();
    private final Map<String, Long> joinsByType = new LinkedHashMap<>();
    private final Map<String, Long> perDimensionLive = new LinkedHashMap<>();
    private final Map<String, Stats> levelTickMsByDimension = new LinkedHashMap<>();
    private final Map<String, Long> levelTickStartNs = new LinkedHashMap<>();

    private long joinsTotal;
    private long leavesTotal;
    private long blockEntitiesCounted;
    private long chunksWithBlockEntities;
    private long droppedTypes;

    @SubscribeEvent
    public void onEntityJoin(EntityJoinLevelEvent event) {
        if (!ObservatoryConfig.isEnabled()) {
            return;
        }
        Entity entity = event.getEntity();
        String typeId = typeIdOf(entity);
        String dimension = dimensionOf(event.getLevel());
        joinsTotal++;
        joinsByType.merge(typeId, 1L, Long::sum);
        if (!liveByType.containsKey(typeId) && liveByType.size() >= MAX_TYPES) {
            droppedTypes++;
        } else {
            liveByType.merge(typeId, 1L, Long::sum);
        }
        perDimensionLive.merge(dimension, 1L, Long::sum);
    }

    @SubscribeEvent
    public void onEntityLeave(EntityLeaveLevelEvent event) {
        if (!ObservatoryConfig.isEnabled()) {
            return;
        }
        Entity entity = event.getEntity();
        String typeId = typeIdOf(entity);
        String dimension = dimensionOf(event.getLevel());
        leavesTotal++;
        liveByType.computeIfPresent(typeId, (k, v) -> v > 0 ? v - 1 : 0L);
        perDimensionLive.computeIfPresent(dimension, (k, v) -> v > 0 ? v - 1 : 0L);
    }

    @SubscribeEvent
    public void onLevelTick(TickEvent.LevelTickEvent event) {
        if (!ObservatoryConfig.isEnabled() || event.level == null) {
            return;
        }
        String dimension = dimensionOf(event.level);
        if (event.phase == TickEvent.Phase.START) {
            levelTickStartNs.put(dimension, System.nanoTime());
        } else if (event.phase == TickEvent.Phase.END) {
            Long start = levelTickStartNs.remove(dimension);
            if (start != null) {
                double ms = (System.nanoTime() - start) / 1_000_000.0;
                levelTickMsByDimension.computeIfAbsent(dimension, k -> new Stats(1200)).add(ms);
            }
        }
    }

    @SubscribeEvent
    public void onChunkLoad(ChunkEvent.Load event) {
        if (!ObservatoryConfig.isEnabled()
                || !ObservatoryConfig.atLeast(ObservatoryConfig.Mode.STANDARD)) {
            return;
        }
        ChunkAccess chunk = event.getChunk();
        int beCount = chunk.getBlockEntitiesPos().size();
        blockEntitiesCounted += beCount;
        if (beCount > 0) {
            chunksWithBlockEntities++;
        }
    }

    public synchronized Snapshot snapshot() {
        List<TypeCount> top = new ArrayList<>();
        for (Map.Entry<String, Long> e : liveByType.entrySet()) {
            top.add(new TypeCount(e.getKey(), e.getValue()));
        }
        top.sort((a, b) -> Long.compare(b.count(), a.count()));
        if (top.size() > 10) {
            top = top.subList(0, 10);
        }
        Map<String, TickSummary> ticks = new LinkedHashMap<>();
        for (Map.Entry<String, Stats> e : levelTickMsByDimension.entrySet()) {
            Stats s = e.getValue();
            ticks.put(e.getKey(), new TickSummary(s.mean(), s.percentile(95), s.percentile(99), s.max()));
        }
        return new Snapshot(
                joinsTotal,
                leavesTotal,
                List.copyOf(top),
                Map.copyOf(perDimensionLive),
                Map.copyOf(ticks),
                blockEntitiesCounted,
                chunksWithBlockEntities,
                droppedTypes);
    }

    /** Registry id of an entity's type, or "unknown" when the registry has no key for it. */
    static String typeIdOf(Entity entity) {
        try {
            Object key = ForgeRegistries.ENTITY_TYPES.getKey(entity.getType());
            return key == null ? "unknown" : key.toString();
        } catch (RuntimeException e) {
            return "unknown";
        }
    }

    static String dimensionOf(Level level) {
        if (level == null) {
            return "unknown";
        }
        try {
            return level.dimension().location().toString();
        } catch (RuntimeException e) {
            return "unknown";
        }
    }

    public static String capabilityGap() {
        return CAPABILITY_GAP;
    }

    public record TypeCount(String registryId, long count) {
    }

    public record TickSummary(double meanMs, double p95Ms, double p99Ms, double maxMs) {
    }

    public record Snapshot(
            long joinsTotal,
            long leavesTotal,
            List<TypeCount> topTypes,
            Map<String, Long> liveByDimension,
            Map<String, TickSummary> levelTickByDimension,
            long blockEntitiesCounted,
            long chunksWithBlockEntities,
            long droppedTypes) {
    }
}

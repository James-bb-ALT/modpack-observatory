package dev.observatory.forge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * Unit tests for {@link WorldgenStats} and {@link TicketTracker} —
 * pure-Java M4 aggregation (chunk lifecycle, duplicates, completeness,
 * heatmap tiles, ticket retention). No Minecraft/Forge classes involved.
 */
public class WorldgenStatsTest {

    @Test
    void loadUnloadCountsAndChunksAtFullAreDistinct() {
        WorldgenStats s = new WorldgenStats(100, 32);
        assertFalse(s.noteLoad("minecraft:overworld", 0, 0, "NOISE", true, 0L));
        assertFalse(s.noteLoad("minecraft:overworld", 1, 0, "FULL", true, 0L));
        assertFalse(s.noteLoad("minecraft:overworld", 2, 0, "FULL", false, 0L));
        WorldgenStats.Snapshot snap = s.snapshot();
        assertEquals(3, snap.loadedNow());
        assertEquals(2, snap.chunksAtFull());
        assertEquals(2, snap.generatedTotal()); // only two loads were new chunks
        s.noteUnload("minecraft:overworld", 1, 0);
        assertEquals(1, s.snapshot().chunksAtFull());
        assertEquals(2, s.snapshot().loadedNow());
    }

    @Test
    void duplicateLoadIsDetectedAndCountedOnce() {
        WorldgenStats s = new WorldgenStats(100, 32);
        s.noteLoad("minecraft:overworld", 5, 5, "FULL", false, 0L);
        assertTrue(s.noteLoad("minecraft:overworld", 5, 5, "FULL", false, 0L));
        WorldgenStats.Snapshot snap = s.snapshot();
        assertEquals(1, snap.duplicateLoads());
        assertEquals(1, snap.loadedNow());
        assertEquals(1, snap.chunksAtFull(), "FULL counted once for one distinct chunk");
    }

    @Test
    void perStatusAndPerDimensionCounts() {
        WorldgenStats s = new WorldgenStats(100, 32);
        s.noteLoad("minecraft:overworld", 0, 0, "NOISE", true, 0L);
        s.noteLoad("minecraft:overworld", 1, 0, "FULL", false, 0L);
        s.noteLoad("minecraft:the_nether", 0, 0, "FULL", false, 0L);
        WorldgenStats.Snapshot snap = s.snapshot();
        assertEquals(1L, snap.perStatus().get("NOISE"));
        assertEquals(2L, snap.perStatus().get("FULL"));
        assertEquals(2L, snap.perDimension().get("minecraft:overworld")[0]);
        assertEquals(1L, snap.perDimension().get("minecraft:the_nether")[0]);
    }

    @Test
    void heatmapTilesAggregateByTile() {
        WorldgenStats s = new WorldgenStats(100, 32);
        s.noteLoad("minecraft:overworld", 0, 0, "FULL", false, 0L);
        s.noteLoad("minecraft:overworld", 31, 31, "FULL", false, 0L);
        s.noteLoad("minecraft:overworld", 32, 0, "FULL", false, 0L);
        WorldgenStats.Snapshot snap = s.snapshot();
        assertEquals(2, snap.topTiles().size());
        assertEquals(2L, snap.topTiles().get(0).loads());
        assertEquals(0, snap.topTiles().get(0).tileX());
    }

    @Test
    void expectedStagesAreTheTwelveChunkStatuses() {
        assertEquals(12, WorldgenStats.EXPECTED_STAGES.size());
        assertEquals("EMPTY", WorldgenStats.EXPECTED_STAGES.get(0));
        assertEquals("FULL", WorldgenStats.EXPECTED_STAGES.get(11));
        assertTrue(WorldgenStats.EXPECTED_STAGES.contains("FEATURES"));
    }

    @Test
    void statusDistributionTracksHighestStatusPerChunk() {
        WorldgenStats s = new WorldgenStats(100, 32);
        s.noteLoad("minecraft:overworld", 0, 0, "NOISE", false, 0L);
        s.noteLoad("minecraft:overworld", 0, 0, "FULL", false, 0L);
        assertEquals(1, (int) s.statusDistribution().get("FULL"));
        assertFalse(s.statusDistribution().containsKey("NOISE"));
    }

    @Test
    void ticketRetentionOnlyAfterGracePeriod() {
        TicketTracker t = new TicketTracker();
        t.noteLoaded("minecraft:overworld", 0, 0, 0L);
        t.noteLoaded("minecraft:overworld", 1, 0, 0L);
        assertEquals(0, t.snapshot(600_000L, 100_000L).retainedCount());
        TicketTracker.Snapshot snap = t.snapshot(600_000L, 700_000L);
        assertEquals(2, snap.retainedCount());
        assertEquals("unknown", snap.oldestRetained().get(0).owner());
        t.noteUnloaded("minecraft:overworld", 0, 0);
        assertEquals(1, t.snapshot(600_000L, 700_000L).retainedCount());
    }

    @Test
    void ticketCapabilityGapNamesTheMissingHook() {
        assertTrue(TicketTracker.capabilityGap().contains("DistanceManager"));
        assertTrue(TicketTracker.capabilityGap().contains("not measured"));
        assertTrue(TicketTracker.KNOWN_TICKET_TYPES.contains("FORCED"));
        assertTrue(TicketTracker.KNOWN_TICKET_TYPES.contains("PLAYER"));
    }
}

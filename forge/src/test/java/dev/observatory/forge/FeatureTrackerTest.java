package dev.observatory.forge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

/**
 * Unit tests for {@link FeatureTracker} — pure-Java aggregation, duplicate
 * detection and completeness logic (M4). These run on plain JUnit 5
 * (see §8.1 of the master prompt); no Minecraft/Forge classes involved.
 */
public class FeatureTrackerTest {

    @Test
    void duplicateDetectionCountsSecondExecution() {
        FeatureTracker t = new FeatureTracker();
        assertFalse(t.noteRequest("vanilla", "minecraft:overworld", 1, 2, "FEATURES", 0L, false));
        assertTrue(t.noteRequest("vanilla", "minecraft:overworld", 1, 2, "FEATURES", 0L, false));
        assertEquals(1, t.snapshot().duplicateExecutions());
        assertEquals(2, t.snapshot().totalRequests());
    }

    @Test
    void coalescedRequestsAreNotDuplicates() {
        FeatureTracker t = new FeatureTracker();
        t.noteRequest("vanilla", "minecraft:overworld", 1, 2, "FEATURES", 0L, false);
        assertFalse(t.noteRequest("vanilla", "minecraft:overworld", 1, 2, "FEATURES", 0L, true));
        assertEquals(0, t.snapshot().duplicateExecutions());
        assertEquals(2, t.snapshot().totalRequests());
    }

    @Test
    void differentStageOrChunkIsNotADuplicate() {
        FeatureTracker t = new FeatureTracker();
        t.noteRequest("vanilla", "minecraft:overworld", 1, 2, "NOISE", 0L, false);
        assertFalse(t.noteRequest("vanilla", "minecraft:overworld", 1, 2, "SURFACE", 0L, false));
        assertFalse(t.noteRequest("vanilla", "minecraft:overworld", 1, 3, "NOISE", 0L, false));
        assertEquals(0, t.snapshot().duplicateExecutions());
    }

    @Test
    void missingStagesListsOnlyTheMissingOnes() {
        List<String> missing = FeatureTracker.missingStages(
                Set.of("EMPTY", "NOISE", "FEATURES", "FULL"),
                Set.of("EMPTY", "NOISE"));
        assertEquals(List.of("FEATURES", "FULL"), missing.stream().sorted().toList());
        assertTrue(FeatureTracker.missingStages(Set.of("FULL"), Set.of("FULL")).isEmpty());
    }

    @Test
    void featureAggregationTracksAttemptsAndErrors() {
        FeatureTracker t = new FeatureTracker();
        t.recordFeature("minecraft:oak", "minecraft:overworld", 10_000_000L, true);
        t.recordFeature("minecraft:oak", "minecraft:overworld", 30_000_000L, true);
        t.recordFeature("minecraft:oak", "minecraft:overworld", 5_000_000L, false);
        FeatureTracker.Snapshot s = t.snapshot();
        assertEquals(1, s.topFeatures().size());
        FeatureTracker.FeatureStats f = s.topFeatures().get(0);
        assertEquals(3, f.attempts());
        assertEquals(2, f.successes());
        assertEquals(1, f.errors());
        assertEquals(45.0, f.totalMs(), 0.001);
        assertEquals(15.0, f.meanMs(), 0.001);
    }

    @Test
    void stageAggregationTracksMeanAndMax() {
        FeatureTracker t = new FeatureTracker();
        t.recordStage("FEATURES", 20_000_000L);
        t.recordStage("FEATURES", 40_000_000L);
        FeatureTracker.StageSummary s = t.snapshot().stages().get("FEATURES");
        assertEquals(2, s.count());
        assertEquals(30.0, s.meanMs(), 0.001);
        assertEquals(40.0, s.maxMs(), 0.001);
    }

    @Test
    void capabilityGapNamesTheMissingHook() {
        assertTrue(FeatureTracker.capabilityGap().contains("PlacedFeature"));
        assertTrue(FeatureTracker.capabilityGap().contains("not measured"));
    }
}

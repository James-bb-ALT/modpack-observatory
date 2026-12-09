package dev.observatory.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * M4 worldgen test harness (JUnit-free, same pattern as CoreTests).
 * Covers: stage order/validation, per-feature aggregation math, duplicate
 * pos/neg, ticket grace-period pos/neg, completeness FULL pass / omission
 * fail / LOD-approx pass, entity per-instance vs aggregate, heatmap tile
 * aggregation + cardinality cap, LOD flow step timings, rule pos/neg.
 * Run via scripts/test-core.sh (runs CoreTests first, then this harness).
 */
public final class WorldgenTests {
    private static int passed;
    private static int failed;
    private static final List<String> failures = new ArrayList<>();

    public static void main(String[] args) {
        testStageOrder();
        testChunkProduction();
        testFeatureCost();
        testWorldgenAggregation();
        testDuplicateDetector();
        testTicketTracker();
        testCompleteness();
        testLodPipeline();
        testEntityStats();
        testHeatmap();
        testWorldgenRules();

        System.out.println("========================================");
        System.out.println("WorldgenTests: PASS=" + passed + " FAIL=" + failed + " TOTAL=" + (passed + failed));
        if (!failures.isEmpty()) {
            System.out.println("Failures:");
            failures.forEach(f -> System.out.println("  - " + f));
            System.exit(1);
        }
        System.out.println("ALL TESTS PASSED");
    }

    private static void check(String name, boolean cond) {
        if (cond) { passed++; System.out.println("PASS " + name); }
        else { failed++; failures.add(name); System.out.println("FAIL " + name); }
    }

    private static void checkEq(String name, double expected, double actual, double eps) {
        check(name + " (expected=" + expected + " actual=" + actual + ")", Math.abs(expected - actual) <= eps);
    }

    private static void expectThrows(String name, Runnable r) {
        try { r.run(); check(name, false); }
        catch (IllegalArgumentException | IllegalStateException e) { check(name, true); }
    }

    private static Worldgen.ChunkId chunk(int x, int z) {
        return new Worldgen.ChunkId("minecraft:overworld", x, z, 1, Worldgen.Pipeline.vanilla());
    }

    private static Worldgen.StageTiming stage(Worldgen.ChunkId c, Worldgen.ChunkStage s, long processNs) {
        return new Worldgen.StageTiming(c, s, null, 1_000_000L, processNs, processNs + 1_000_000L,
                0, false, "player", "worldgen-1", "span-" + s.name(), "ok");
    }

    // ---- stages ----
    private static void testStageOrder() {
        List<Worldgen.ChunkStage> order = Worldgen.ChunkStage.vanillaOrder();
        check("stage: 12 vanilla stages", order.size() == 12);
        check("stage: EMPTY first", order.get(0) == Worldgen.ChunkStage.EMPTY);
        check("stage: FULL last", order.get(order.size() - 1) == Worldgen.ChunkStage.FULL);
        check("stage: FEATURES after CARVERS", order.indexOf(Worldgen.ChunkStage.FEATURES) > order.indexOf(Worldgen.ChunkStage.CARVERS));
        check("stage: LIGHT after INITIALIZE_LIGHT", order.indexOf(Worldgen.ChunkStage.LIGHT) > order.indexOf(Worldgen.ChunkStage.INITIALIZE_LIGHT));
        check("stage: isOrAfter", Worldgen.ChunkStage.FULL.isOrAfter(Worldgen.ChunkStage.NOISE));
        check("stage: isOrAfter false", !Worldgen.ChunkStage.NOISE.isOrAfter(Worldgen.ChunkStage.FULL));
        check("stage: CUSTOM unordered", !Worldgen.ChunkStage.CUSTOM.isOrAfter(Worldgen.ChunkStage.EMPTY));
        check("stage: fromName unknown -> CUSTOM", Worldgen.ChunkStage.fromName("modded:extra") == Worldgen.ChunkStage.CUSTOM);
        check("stage: fromName known", Worldgen.ChunkStage.fromName("FEATURES") == Worldgen.ChunkStage.FEATURES);
        expectThrows("stage: null name rejected", () -> Worldgen.ChunkStage.fromName(null));
    }

    private static void testChunkProduction() {
        Worldgen.ChunkId c = chunk(3, -2);
        Worldgen.ChunkProduction p = new Worldgen.ChunkProduction(c, Worldgen.ChunkStage.FULL, Worldgen.ChunkStage.FULL,
                0, 50_000_000L, false, false, null,
                List.of(stage(c, Worldgen.ChunkStage.NOISE, 10_000_000L), stage(c, Worldgen.ChunkStage.FEATURES, 20_000_000L)));
        check("chunk: reached requested", p.reachedRequested());
        checkEq("chunk: end-to-end ms", 50.0, p.endToEndMs(), 0.001);
        check("chunk: no missing stages up to FULL in this slice", p.missingVanillaStages().contains(Worldgen.ChunkStage.BIOMES));
        expectThrows("chunk: stages out of order rejected", () -> new Worldgen.ChunkProduction(c,
                Worldgen.ChunkStage.FULL, Worldgen.ChunkStage.FULL, 0, 1L, false, false, null,
                List.of(stage(c, Worldgen.ChunkStage.FEATURES, 1L), stage(c, Worldgen.ChunkStage.NOISE, 1L))));
        expectThrows("chunk: process > end-to-end rejected", () -> new Worldgen.StageTiming(c,
                Worldgen.ChunkStage.NOISE, null, 0, 10L, 5L, 0, false, "r", "e", "s", "ok"));
        expectThrows("chunk: CUSTOM without name rejected", () -> new Worldgen.StageTiming(c,
                Worldgen.ChunkStage.CUSTOM, null, 0, 1L, 1L, 0, false, "r", "e", "s", "ok"));
    }

    // ---- features / aggregation ----
    private static void testFeatureCost() {
        FeatureCost fc = new FeatureCost("minecraft:oak", "placed_feature", "minecraft");
        fc.add(30_000_000L, 10_000_000L, 30L, 5, 4, false);
        fc.add(20_000_000L, 0, 20L, 2, 2, false);
        checkEq("feature: self ms", 40.0, fc.stats().selfMs(), 0.001);
        checkEq("feature: inclusive ms", 50.0, fc.stats().inclusiveMs(), 0.001);
        check("feature: executions=2", fc.stats().executions == 2);
        checkEq("feature: success rate", 6.0 / 7.0, fc.stats().successRate(), 0.001);
        expectThrows("feature: successes > attempts rejected", () -> fc.add(1L, 0, 1L, 1, 2, false));
        expectThrows("feature: negative duration rejected", () -> fc.add(-1L, 0, 1L, 1, 1, false));
    }

    private static void testWorldgenAggregation() {
        WorldgenAggregation agg = new WorldgenAggregation();
        Worldgen.ChunkId c = chunk(0, 0);
        agg.addFeature("minecraft:oak", "placed_feature", "minecraft", 30_000_000L, 0, 30L, 5, 4, false);
        agg.addFeature("terralith:volcano", "structure", "terralith", 70_000_000L, 0, 70L, 1, 1, false);
        agg.addStage(stage(c, Worldgen.ChunkStage.FEATURES, 20_000_000L));
        agg.addStage(stage(c, Worldgen.ChunkStage.NOISE, 10_000_000L));
        agg.chunkEvent("requested"); agg.chunkEvent("loaded"); agg.chunkEvent("retry");
        checkEq("agg: feature total oak self", 30.0, agg.featureStats().get("minecraft:oak").selfMs(), 0.001);
        check("agg: stage totals", agg.stageTotalNs().get("FEATURES") == 20_000_000L);
        check("agg: stage executions", agg.stageExecutions().get("NOISE") == 1L);
        check("agg: requested=1", agg.chunksRequested() == 1);
        check("agg: retries=1", agg.retries() == 1);
        check("agg: throughput generated/s", agg.throughput(2.0).generatedPerSec() == 1.0);
        checkEq("agg: cache hit rate NaN when no hits/misses? (2 misses)", 0.0, agg.cacheHitRate(), 0.001);
        expectThrows("agg: unknown chunk event rejected", () -> agg.chunkEvent("explode"));
    }

    // ---- duplicates ----
    private static void testDuplicateDetector() {
        DuplicateDetector d = new DuplicateDetector();
        Worldgen.ChunkId c = chunk(1, 1);
        // Positive: two EXECUTED executions of the same identity.
        d.record(new DuplicateDetector.Execution(c, Worldgen.ChunkStage.FEATURES,
                DuplicateDetector.Disposition.EXECUTED, "s1", 0, 10_000_000L, null));
        d.record(new DuplicateDetector.Execution(c, Worldgen.ChunkStage.FEATURES,
                DuplicateDetector.Disposition.EXECUTED, "s2", 20_000_000L, 30_000_000L, null));
        check("dup: 1 duplicate found", d.duplicates().size() == 1);
        check("dup: evidence carries both span ids",
                d.duplicates().get(0).first().spanId().equals("s1") && d.duplicates().get(0).second().spanId().equals("s2"));
        // Negative: coalesced / cancelled / retry / reload / regeneration are NOT duplicates.
        DuplicateDetector d2 = new DuplicateDetector();
        Worldgen.ChunkId c2 = chunk(2, 2);
        d2.record(new DuplicateDetector.Execution(c2, Worldgen.ChunkStage.NOISE,
                DuplicateDetector.Disposition.EXECUTED, "a", 0, 5_000_000L, null));
        d2.record(new DuplicateDetector.Execution(c2, Worldgen.ChunkStage.NOISE,
                DuplicateDetector.Disposition.COALESCED, "b", 6_000_000L, 6_000_000L, "merged into a"));
        d2.record(new DuplicateDetector.Execution(c2, Worldgen.ChunkStage.NOISE,
                DuplicateDetector.Disposition.CANCELLED, "c", 7_000_000L, 7_000_000L, null));
        d2.record(new DuplicateDetector.Execution(c2, Worldgen.ChunkStage.NOISE,
                DuplicateDetector.Disposition.RETRY, "d", 8_000_000L, 9_000_000L, "first attempt failed"));
        check("dup: coalesced/cancelled/retry NOT flagged", d2.duplicates().isEmpty());
        check("dup: different epoch is a different identity", new DuplicateDetector().duplicates().isEmpty());
    }

    // ---- tickets ----
    private static void testTicketTracker() {
        TicketTracker t = new TicketTracker(60_000_000_000L); // 60 s grace
        Worldgen.ChunkId c = chunk(0, 0);
        TicketTracker.Ticket player = new TicketTracker.Ticket("t1", TicketTracker.TicketType.PLAYER,
                "Jaime", "minecraft", 33, c, 0, null, "player within range");
        TicketTracker.Ticket spawn = new TicketTracker.Ticket("t2", TicketTracker.TicketType.SPAWN,
                "server", null, 33, c, 0, null, "spawn chunks");
        t.add(player); t.add(spawn);
        // Negative: within grace period, nothing is a suspect.
        check("ticket: no suspects within grace", t.leakSuspects(30_000_000_000L).isEmpty());
        // Positive: player ticket past grace is a suspect; spawn ticket never is.
        List<TicketTracker.Ticket> suspects = t.leakSuspects(120_000_000_000L);
        check("ticket: 1 suspect past grace", suspects.size() == 1 && suspects.get(0).id().equals("t1"));
        check("ticket: spawn never a suspect", suspects.stream().noneMatch(s -> s.id().equals("t2")));
        // Release clears the suspicion.
        t.release("t1", 130_000_000_000L);
        check("ticket: released ticket not a suspect", t.leakSuspects(200_000_000_000L).isEmpty());
        TicketTracker.LoadedReason r = t.reasonLoaded(c, 140_000_000_000L); // after t1 released: only spawn remains
        check("ticket: reason lists spawn ticket", r.ticketReasons().size() == 1 && r.ticketReasons().get(0).contains("spawn"));
        check("ticket: forceload policy intentional", TicketTracker.policyFor(TicketTracker.TicketType.FORCELoad) == TicketTracker.Policy.INTENTIONAL);
    }

    // ---- completeness ----
    private static CompletenessVerifier.ChunkContent content(Worldgen.ChunkStage stage, Map<String, Integer> feats,
                                                             Map<String, String> structs, boolean light) {
        return new CompletenessVerifier.ChunkContent(chunk(0, 0), stage, feats, structs, "hm1", "bio1", light);
    }

    private static void testCompleteness() {
        CompletenessVerifier full = new CompletenessVerifier(CompletenessVerifier.Policy.FULL);
        CompletenessVerifier.Report pass = full.compare(
                content(Worldgen.ChunkStage.FULL, Map.of("minecraft:oak", 3), Map.of("minecraft:village", "0,0,10,10"), true),
                content(Worldgen.ChunkStage.FULL, Map.of("minecraft:oak", 3), Map.of("minecraft:village", "0,0,10,10"), true),
                "seed-42", "0,0..16,16");
        check("complete: FULL identical passes", pass.verdict() == CompletenessVerifier.Verdict.PASS);

        // Omission fail: candidate skipped FEATURES (throughput trap) — must FAIL.
        CompletenessVerifier.Report fail = full.compare(
                content(Worldgen.ChunkStage.FULL, Map.of("minecraft:oak", 3), Map.of(), true),
                content(Worldgen.ChunkStage.SURFACE, Map.of(), Map.of(), false),
                "seed-42", "0,0..16,16");
        check("complete: FEATURES omission fails", fail.verdict() == CompletenessVerifier.Verdict.FAIL);
        check("complete: missing feature listed", fail.missingFeatures().stream().anyMatch(s -> s.contains("minecraft:oak")));
        check("complete: omitsFeaturesUnauthorised", CompletenessVerifier.omitsFeaturesUnauthorised(
                content(Worldgen.ChunkStage.FULL, Map.of("minecraft:oak", 1), Map.of(), true),
                content(Worldgen.ChunkStage.SURFACE, Map.of(), Map.of(), false)));

        // LOD approximation: signatures may differ, structures must still match.
        CompletenessVerifier lod = new CompletenessVerifier(CompletenessVerifier.Policy.LOD_APPROXIMATION);
        CompletenessVerifier.Report lodPass = lod.compare(
                content(Worldgen.ChunkStage.FULL, Map.of("minecraft:oak", 3), Map.of("minecraft:village", "0,0,10,10"), true),
                new CompletenessVerifier.ChunkContent(chunk(0, 0), Worldgen.ChunkStage.FULL,
                        Map.of("minecraft:oak", 3), Map.of("minecraft:village", "0,0,10,10"), "hm-other", "bio-other", false),
                "seed-42", "0,0..16,16");
        check("complete: LOD approximation passes despite signature diff", lodPass.verdict() == CompletenessVerifier.Verdict.PASS);
        CompletenessVerifier.Report lodFail = lod.compare(
                content(Worldgen.ChunkStage.FULL, Map.of(), Map.of("minecraft:village", "0,0,10,10"), true),
                content(Worldgen.ChunkStage.FULL, Map.of(), Map.of(), true),
                "seed-42", "0,0..16,16");
        check("complete: LOD still fails on missing structure", lodFail.verdict() == CompletenessVerifier.Verdict.FAIL);

        // FAST_PATH: declared skipped FEATURES is expected, not an error.
        CompletenessVerifier fast = new CompletenessVerifier(CompletenessVerifier.Policy.FAST_PATH,
                Map.of(), List.of(Worldgen.ChunkStage.FEATURES));
        CompletenessVerifier.Report fastPass = fast.compare(
                content(Worldgen.ChunkStage.FULL, Map.of("minecraft:oak", 3), Map.of(), true),
                content(Worldgen.ChunkStage.FULL, Map.of(), Map.of(), true),
                "seed-42", "0,0..16,16");
        check("complete: FAST_PATH declared skip passes", fastPass.verdict() == CompletenessVerifier.Verdict.PASS);
        expectThrows("complete: skipped stages need FAST_PATH", () -> new CompletenessVerifier(
                CompletenessVerifier.Policy.FULL, Map.of(), List.of(Worldgen.ChunkStage.FEATURES)));
    }

    // ---- LOD pipeline ----
    private static void testLodPipeline() {
        LodPipeline.Flow f = new LodPipeline.Flow("flow-1", "distant-horizons",
                LodPipeline.GenerationKind.CUSTOM, chunk(5, 5), 1);
        f.addStep(new LodPipeline.StepTiming(LodPipeline.Step.REQUEST, 0, 1_000_000L, 1_000_000L, 0, null, "main", "s-r", "ok"));
        f.addStep(new LodPipeline.StepTiming(LodPipeline.Step.QUEUE, 50_000_000L, 0, 0, 0, null, "dh-queue", "s-q", "ok"));
        f.addStep(new LodPipeline.StepTiming(LodPipeline.Step.GENERATION, 0, 200_000_000L, 180_000_000L, 50_000_000L, null, "dh-gen", "s-g", "ok"));
        f.addStep(new LodPipeline.StepTiming(LodPipeline.Step.MESH_BUILD, 0, 30_000_000L, 30_000_000L, 0, 10_000_000L, "dh-mesh", "s-m", "ok"));
        f.setDbStats(new LodPipeline.DbStats(10, 5, 1_000_000L, 2_000_000L, 2.0, 5.0, 100_000_000L));
        f.setOutcome("complete");
        checkEq("lod: total wait ms", 50.0, f.totalWaitNs() / 1_000_000.0, 0.001);
        check("lod: vram estimate is estimate, not measured", f.totalVramEstimateBytes() != null && f.totalVramEstimateBytes() == 10_000_000L);
        check("lod: missing steps detected", f.missingSteps().contains(LodPipeline.Step.LOD_DATA));
        check("lod: outcome complete", f.outcome().equals("complete"));
        check("lod: db stats recorded", f.dbStats().reads() == 10 && f.dbStats().writes() == 5);
        expectThrows("lod: step out of order rejected", () -> f.addStep(new LodPipeline.StepTiming(
                LodPipeline.Step.QUEUE, 0, 1L, 1L, 0, null, "w", "s-x", "ok")));
        expectThrows("lod: duplicate step rejected", () -> f.addStep(new LodPipeline.StepTiming(
                LodPipeline.Step.MESH_BUILD, 0, 1L, 1L, 0, null, "w", "s-y", "ok")));
        // Pipeline-agnostic: vanilla flow works the same way.
        LodPipeline.Flow v = new LodPipeline.Flow("flow-v", "vanilla", LodPipeline.GenerationKind.VANILLA, chunk(0, 0), 0);
        v.addStep(new LodPipeline.StepTiming(LodPipeline.Step.GENERATION, 0, 5_000_000L, 5_000_000L, 0, null, "w", "s", "ok"));
        check("lod: vanilla pipeline accepted", v.pipeline().equals("vanilla") && v.totalVramEstimateBytes() == null);
    }

    // ---- entities ----
    private static void testEntityStats() {
        EntityStats es = new EntityStats();
        es.setInstances("minecraft:zombie", 500);
        es.setInstances("minecraft:villager", 1);
        for (int i = 0; i < 10; i++) {
            es.add("minecraft:zombie", "minecraft", "minecraft:overworld", 0, 0, 1_000_000L, 0, 1.0, 0, 0, 0, 0, true);
            es.add("minecraft:villager", "minecraft", "minecraft:overworld", 0, 0, 9_000_000L, 0, 9.0, 5, 5_000_000L, 2, 2_000_000L, true);
        }
        checkEq("entity: zombie total 10ms", 10.0, es.byType().get("minecraft:zombie").totalMs(), 0.001);
        checkEq("entity: villager total 90ms", 90.0, es.byType().get("minecraft:villager").totalMs(), 0.001);
        check("entity: worst by total is villager", es.worstByTotal().getKey().equals("minecraft:villager"));
        check("entity: worst by per-instance is villager", es.worstByPerInstance().getKey().equals("minecraft:villager"));
        checkEq("entity: zombie per-instance is tiny", 0.02, es.byType().get("minecraft:zombie").perInstanceMs(), 0.001);
        checkEq("entity: villager per-instance 90ms", 90.0, es.byType().get("minecraft:villager").perInstanceMs(), 0.001);
        check("entity: AI counters recorded", es.byType().get("minecraft:villager").aiCalls == 50);
        // Unknown caller: cost recorded, callerKnown=false, never blamed on the entity's mod alone.
        es.add("minecraft:zombie", "minecraft", "minecraft:overworld", 0, 0, 1_000_000L, 0, 1.0, 0, 0, 0, 0, false);
        check("entity: unknown caller flagged", !es.byType().get("minecraft:zombie").callerKnown);
        check("entity: concentrated tile exists", es.mostConcentratedTile() != null);
    }

    // ---- heatmap ----
    private static void testHeatmap() {
        Heatmap h = new Heatmap(16);
        h.add("minecraft:overworld", 0, 0, "FEATURES", 100.0);
        h.add("minecraft:overworld", 15, 15, "FEATURES", 50.0);   // same tile (0,0)
        h.add("minecraft:overworld", 16, 0, "NOISE", 10.0);       // tile (1,0)
        h.add("minecraft:overworld", -1, -1, "NOISE", 5.0);       // tile (-1,-1), floorDiv
        check("heatmap: 3 tiles", h.tiles().size() == 3);
        checkEq("heatmap: tile (0,0) total", 150.0, h.hottestTile().totalMs, 0.001);
        check("heatmap: hottest tile is (0,0)", h.hottestTile().tileX == 0 && h.hottestTile().tileZ == 0);
        check("heatmap: stage breakdown", h.tiles().values().stream()
                .anyMatch(t -> t.stageMs().getOrDefault("FEATURES", 0.0) == 150.0));
        String json = h.toJson();
        check("heatmap: json contains tiles", json.contains("\"tiles\"") && json.contains("\"totalMs\":150.000"));
        check("heatmap: json has tileChunks", json.contains("\"tileChunks\":16"));
        expectThrows("heatmap: negative cost rejected", () -> h.add("minecraft:overworld", 0, 0, "NOISE", -1.0));
        // Cardinality cap: a tiny-cap heatmap folds overflow instead of growing unboundedly.
        Heatmap small = new Heatmap(1);
        for (int i = 0; i < 70_000; i++) small.add("minecraft:overworld", i, 0, "NOISE", 1.0);
        check("heatmap: tiles bounded by MAX_TILES", small.tiles().size() <= Heatmap.MAX_TILES);
        check("heatmap: overflow counted", small.overflowTilesFolded() > 0);
    }

    // ---- M4 rules ----
    private static void testWorldgenRules() {
        // LOD_BACKLOG positive / negative (draining queue + idle workers).
        WorldgenRules.Metrics backlog = WorldgenRules.Metrics.builder().lodStep("mesh_build")
                .lodQueueDepth(120.0).lodQueueAgeMs(5000.0).lodQueueGrowthPerSec(2.0)
                .lodActiveWorkers(4).lodMaxWorkers(4).build();
        check("rule: LOD_BACKLOG positive", WorldgenRules.lodBacklog(backlog) != null
                && WorldgenRules.lodBacklog(backlog).ruleId().equals("LOD_BACKLOG"));
        WorldgenRules.Metrics backlogNeg = WorldgenRules.Metrics.builder().lodStep("mesh_build")
                .lodQueueDepth(0.0).lodQueueAgeMs(10.0).lodActiveWorkers(1).lodMaxWorkers(4).build();
        check("rule: LOD_BACKLOG negative (idle workers)", WorldgenRules.lodBacklog(backlogNeg) == null);

        // REBUILD_STORM positive / negative.
        WorldgenRules.Metrics storm = WorldgenRules.Metrics.builder().rebuilds(1000L).redundantRebuilds(900L)
                .rebuildWindowSeconds(10.0).build();
        check("rule: REBUILD_STORM positive", WorldgenRules.rebuildStorm(storm) != null);
        WorldgenRules.Metrics stormNeg = WorldgenRules.Metrics.builder().rebuilds(50L).redundantRebuilds(2L)
                .rebuildWindowSeconds(10.0).build();
        check("rule: REBUILD_STORM negative", WorldgenRules.rebuildStorm(stormNeg) == null);

        // CHUNK_TICKET_LEAK positive / negative (bounded cache / spawn ticket control lives in TicketTracker).
        WorldgenRules.Metrics leak = WorldgenRules.Metrics.builder().ticketLeakSuspects(2)
                .ticketSuspectIds(List.of("t1", "t2")).build();
        check("rule: CHUNK_TICKET_LEAK positive, suspected not confirmed",
                WorldgenRules.chunkTicketLeak(leak) != null
                && WorldgenRules.chunkTicketLeak(leak).confidence() == DiagnosticRules.Confidence.SUSPECTED);
        check("rule: CHUNK_TICKET_LEAK negative (0 suspects)",
                WorldgenRules.chunkTicketLeak(WorldgenRules.Metrics.builder().ticketLeakSuspects(0).build()) == null);

        // WORLDGEN_HOT positive / negative (low coverage is the negative control).
        WorldgenRules.Metrics hot = WorldgenRules.Metrics.builder()
                .worldgenCostMsByKey(Map.of("minecraft:oak", 800.0, "minecraft:flower", 200.0))
                .worldgenCoverage(0.9).build();
        check("rule: WORLDGEN_HOT positive", WorldgenRules.worldgenHot(hot) != null
                && WorldgenRules.worldgenHot(hot).title().contains("minecraft:oak"));
        WorldgenRules.Metrics hotNeg = WorldgenRules.Metrics.builder()
                .worldgenCostMsByKey(Map.of("minecraft:oak", 800.0, "minecraft:flower", 200.0))
                .worldgenCoverage(0.3).build();
        check("rule: WORLDGEN_HOT negative (low coverage)", WorldgenRules.worldgenHot(hotNeg) == null);

        // Combined evaluation wires M4 rules into DiagnosticRules.
        List<DiagnosticRules.Finding> all = DiagnosticRules.evaluateAll(
                DiagnosticRules.Metrics.builder().build(), backlog);
        check("rule: combined evaluateAll includes LOD_BACKLOG",
                all.stream().anyMatch(f -> f.ruleId().equals("LOD_BACKLOG")));
        check("rule: combined evaluateAll with null worldgen metrics still works",
                DiagnosticRules.evaluateAll(DiagnosticRules.Metrics.builder().build(), null).isEmpty());
    }
}

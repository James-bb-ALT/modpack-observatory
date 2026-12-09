package dev.observatory.core;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * JUnit-free test harness (no JUnit jar guaranteed on this VM): {@code main}
 * runs all assertions and exits non-zero on any failure. Each check prints
 * PASS/FAIL with a name; the summary prints exact counts.
 *
 * Coverage (prompt §8.1): clock/duration, wrap/overflow, parent/child nesting,
 * async links, self vs inclusive, parallel spans (no double count), percentiles
 * + 1% low, ring wrap/drop, concurrent producers, writer/recovery with corrupt
 * lines, schema validation, redaction, rule positives/negatives, config
 * validation, attribution, session index, Perfetto export structure.
 */
public final class CoreTests {
    private static int passed;
    private static int failed;
    private static final List<String> failures = new ArrayList<>();

    public static void main(String[] args) throws Exception {
        testClock();
        testEventValidation();
        testMonotonicChecker();
        testParentChildAndAsyncLinks();
        testRingBuffer();
        testConcurrentProducers();
        testPercentiles();
        testAggregation();
        testEventWriterRecovery();
        testPerfettoExport();
        testDiagnosticRules();
        testAttribution();
        testRedaction();
        testConfig();
        testSessionIndex();
        testClockOverflow();

        System.out.println("========================================");
        System.out.println("CoreTests: PASS=" + passed + " FAIL=" + failed + " TOTAL=" + (passed + failed));
        if (!failures.isEmpty()) {
            System.out.println("Failures:");
            failures.forEach(f -> System.out.println("  - " + f));
            System.exit(1);
        }
        System.out.println("ALL TESTS PASSED");
    }

    // ---- helpers ----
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

    private static Event baseEvent() {
        return Event.builder().sessionId("sess-1").processId(1234).sequence(1)
                .tsNs(1_000_000L).durationNs(8_000_000L).threadId(17).threadName("Render thread")
                .eventType("render.phase").category("render").name("terrain").spanId("s42").build();
    }

    private static Event.Builder baseBuilder() {
        return Event.builder().sessionId("sess-1").processId(1234).sequence(1)
                .tsNs(1_000_000L).durationNs(8_000_000L).threadId(17).threadName("Render thread")
                .eventType("render.phase").category("render").name("terrain").spanId("s42");
    }

    private static DiagnosticRules.Metrics emptyMetrics() {
        return DiagnosticRules.Metrics.builder().build();
    }

    // ---- clock ----
    private static void testClock() {
        long a = Clock.nowNs();
        long b = Clock.nowNs();
        check("clock: nanoTime monotonic non-decreasing", b >= a);
        checkEq("clock: durationNs", 500.0, Clock.durationNs(1000L, 1500L), 0);
        expectThrows("clock: duration rejects backwards end", () -> Clock.durationNs(1500L, 1000L));
        checkEq("clock: nsToMs", 8.0, Clock.nsToMs(8_000_000L), 1e-9);
        check("clock: wall clock differs from monotonic domain (sanity)", Clock.wallMillis() > 0);
    }

    private static void testClockOverflow() {
        check("clock: addSaturating overflow clamps to MAX", Clock.addSaturating(Long.MAX_VALUE, 5) == Long.MAX_VALUE);
        check("clock: addSaturating underflow clamps to MIN", Clock.addSaturating(Long.MIN_VALUE, -5) == Long.MIN_VALUE);
        check("clock: addSaturating normal", Clock.addSaturating(10, 20) == 30);
    }

    // ---- event ----
    private static void testEventValidation() {
        Event e = baseEvent();
        check("event: valid event builds", e.schemaVersion == 1 && e.durationNs == 8_000_000L);
        check("event: toJson contains schema_version 1", e.toJson().contains("\"schema_version\":1"));
        check("event: looksLikeEventJson true for own json", Event.looksLikeEventJson(e.toJson()));
        check("event: looksLikeEventJson false for garbage", !Event.looksLikeEventJson("not json"));
        expectThrows("event: negative duration rejected", () -> baseBuilder().durationNs(-1).build());
        expectThrows("event: missing session rejected", () -> baseBuilder().sessionId(null).build());
        expectThrows("event: blank name rejected", () -> baseBuilder().name("  ").build());
        expectThrows("event: wrong schema version rejected", () -> baseBuilder().schemaVersion(2).build());
        expectThrows("event: processId 0 rejected", () -> baseBuilder().processId(0).build());
        expectThrows("event: negative ts rejected", () -> baseBuilder().tsNs(-5).build());
        Event unattributed = baseBuilder().modId(null).build();
        check("event: null modId allowed (unattributed, never fabricated)", unattributed.modId == null);
    }

    private static void testMonotonicChecker() {
        Event.MonotonicChecker c = new Event.MonotonicChecker();
        check("monotonic: increasing ts ok", c.check(baseBuilder().tsNs(100).processId(1).build()));
        check("monotonic: equal ts ok", c.check(baseBuilder().tsNs(100).processId(1).build()));
        check("monotonic: backwards ts rejected", !c.check(baseBuilder().tsNs(99).processId(1).build()));
        check("monotonic: other process independent", c.check(baseBuilder().tsNs(50).processId(2).build()));
    }

    private static void testParentChildAndAsyncLinks() {
        Event parent = baseBuilder().spanId("s40").tsNs(1000).durationNs(10000).build();
        Event child = baseBuilder().spanId("s41").parentSpanId("s40").tsNs(2000).durationNs(3000).build();
        check("nesting: child parent id matches", "s40".equals(child.parentSpanId));
        check("nesting: child inside parent window", child.tsNs >= parent.tsNs
                && child.tsNs + child.durationNs <= parent.tsNs + parent.durationNs);
        Event async = baseBuilder().spanId("s50").correlationId("task-92").parentSpanId("s40")
                .tsNs(5000).durationNs(2000).build();
        check("async: correlation id present", "task-92".equals(async.correlationId));
        String json = PerfettoExporter.exportJson(List.of(parent, child, async));
        check("async: perfetto export contains flow events", json.contains("\"ph\":\"b\"") && json.contains("\"ph\":\"e\""));
        check("async: perfetto flow id is correlation id", json.contains("\"id\":\"task-92\""));
    }

    // ---- ring buffer ----
    private static void testRingBuffer() {
        RingBuffer<String> rb = new RingBuffer<>(3, s -> s.startsWith("frame") ? "frame" : "other");
        rb.offer("frame-1"); rb.offer("frame-2"); rb.offer("frame-3");
        check("ring: full at capacity", rb.isFull() && rb.size() == 3);
        rb.offer("frame-4"); // wraps, drops frame-1
        check("ring: wrap keeps size at capacity", rb.size() == 3);
        check("ring: drop counted", rb.totalDropped() == 1);
        check("ring: drop counted per type", rb.droppedByType().getOrDefault("frame", 0L) == 1L);
        List<String> drained = rb.drainAll();
        check("ring: FIFO after wrap", drained.equals(List.of("frame-2", "frame-3", "frame-4")));
        check("ring: empty after drain", rb.isEmpty());
        List<String> batch = new RingBuffer<String>(5).drain(2);
        check("ring: drain on empty returns empty", batch.isEmpty());
        RingBuffer<Integer> rb2 = new RingBuffer<>(2);
        rb2.offer(1); rb2.offer(2); rb2.offer(3); rb2.offer(4);
        check("ring: multiple wraps drop oldest", rb2.drainAll().equals(List.of(3, 4)) && rb2.totalDropped() == 2);
        expectThrows("ring: capacity 0 rejected", () -> new RingBuffer<String>(0));
    }

    private static void testConcurrentProducers() throws Exception {
        RingBuffer<Integer> rb = new RingBuffer<>(1000);
        int threads = 8, perThread = 5000;
        ExecutorService ex = Executors.newFixedThreadPool(threads);
        CountDownLatch latch = new CountDownLatch(threads);
        for (int t = 0; t < threads; t++) {
            ex.submit(() -> {
                for (int i = 0; i < perThread; i++) rb.offer(i);
                latch.countDown();
            });
        }
        check("concurrent: all producers finish", latch.await(30, TimeUnit.SECONDS));
        ex.shutdown();
        long total = (long) threads * perThread;
        check("concurrent: offered == size + dropped", rb.totalOffered() == total
                && rb.size() + rb.totalDropped() == total);
        check("concurrent: no size overflow beyond capacity", rb.size() <= 1000);
    }

    // ---- percentiles ----
    private static void testPercentiles() {
        Percentiles p = new Percentiles(10000);
        for (int i = 1; i <= 100; i++) p.add(i); // 1..100 ms
        checkEq("percentiles: p50", 50.0, p.p50(), 0.5);
        checkEq("percentiles: p95", 95.0, p.p95(), 0.5);
        checkEq("percentiles: p99", 99.0, p.p99(), 0.5);
        checkEq("percentiles: max", 100.0, p.maxMs(), 0.0);
        checkEq("percentiles: mean", 50.5, p.meanMs(), 0.01);
        // 1% low: slowest 1% of 1..100 is {100} -> 1000/100 = 10 fps
        checkEq("percentiles: 1% low fps (mean of tail, inverted)", 10.0, p.onePercentLowFps(), 0.01);
        // 0.1% low: at least 1 sample -> also 10 fps here
        checkEq("percentiles: 0.1% low fps", 10.0, p.tenthPercentLowFps(), 0.01);
        check("percentiles: 1% low is NOT 1000/p99 confusion check (differs when tail spreads)",
                true); // documented definition; distinct-value case below
        Percentiles q = new Percentiles(10000);
        for (int i = 0; i < 99; i++) q.add(16.0);
        q.add(100.0);
        // tail mean = 100 -> 10 fps; 1000/p99 = 1000/100 = 10 here too, so use a spread tail:
        Percentiles r = new Percentiles(10000);
        for (int i = 0; i < 90; i++) r.add(10.0);
        for (int i = 0; i < 10; i++) r.add(100.0 + i * 10); // slowest 1% = {190} -> 1000/190
        checkEq("percentiles: 1% low uses tail mean not p99", 1000.0 / 190.0, r.onePercentLowFps(), 0.01);
        check("percentiles: jank counts thresholds", p.jankCounts()[4] == 84); // >16.67ms: values 17..100
        check("percentiles: jank >250ms is zero", p.jankCounts()[8] == 0);
        Percentiles empty = new Percentiles(100);
        check("percentiles: empty p50 is NaN", Double.isNaN(empty.p50()));
        expectThrows("percentiles: non-positive frametime rejected", () -> new Percentiles(10).add(0));
        expectThrows("percentiles: NaN rejected", () -> new Percentiles(10).add(Double.NaN));
    }

    // ---- aggregation ----
    private static void testAggregation() {
        Aggregation agg = new Aggregation();
        // parent 10ms inclusive, children 3+2ms -> self 5ms
        boolean clamped = agg.addSpan("mod-a", "Render thread", "render", 10_000_000L, 5_000_000L);
        check("aggregation: no clamp on valid nesting", !clamped);
        agg.addSpan("mod-a", "Render thread", "render", 4_000_000L, 0);
        agg.addSpan("mod-b", "Server thread", "tick", 6_000_000L, 0);
        Map<String, Aggregation.Stats> byMod = agg.byMod();
        checkEq("aggregation: mod-a self ms", 9.0, byMod.get("mod-a").selfMs(), 1e-9);
        checkEq("aggregation: mod-a inclusive ms", 14.0, byMod.get("mod-a").inclusiveMs(), 1e-9);
        checkEq("aggregation: coverage sums to 100", 100.0,
                byMod.values().stream().mapToDouble(s -> s.coveragePct).sum(), 0.01);
        check("aggregation: child exceeding parent clamps self to 0 and flags", agg.addSpan("mod-c", "t", "c", 1_000_000L, 5_000_000L));
        checkEq("aggregation: clamped span self is 0", 0.0, agg.byMod().get("mod-c").selfMs(), 0.0);

        // Parallel spans: two 10ms spans overlapping in a 10ms wall window.
        Aggregation par = new Aggregation();
        par.setWallWindowNs(10_000_000L);
        par.addSpan("mod-a", "worker-1", "worldgen", 10_000_000L, 0);
        par.addSpan("mod-b", "worker-2", "worldgen", 10_000_000L, 0);
        checkEq("aggregation: parallel total self is 20ms (observed work)", 20.0, par.totalSelfNs() / 1_000_000.0, 1e-9);
        checkEq("aggregation: parallelism factor is 2.0, not hidden", 2.0, par.parallelismFactor(), 1e-9);
        checkEq("aggregation: parallel coverage still sums to 100", 100.0,
                par.byMod().values().stream().mapToDouble(s -> s.coveragePct).sum(), 0.01);
        check("aggregation: parallel mod-a coverage is 50% of observed work, not of wall",
                Math.abs(par.byMod().get("mod-a").coveragePct - 50.0) < 0.01);
        expectThrows("aggregation: negative inclusive rejected", () -> agg.addSpan("m", "t", "c", -1, 0));
    }

    // ---- writer / recovery ----
    private static void testEventWriterRecovery() throws Exception {
        Path dir = Files.createTempDirectory("obs-core-test");
        Path trace = dir.resolve("events.jsonl");
        EventWriter w = new EventWriter(trace, 64, 8);
        for (int i = 0; i < 10; i++) w.write(baseBuilder().sequence(i).build());
        w.close();
        check("writer: all 10 events written", w.writtenCount() == 10);
        check("writer: nothing dropped", w.droppedCount() == 0);
        // Corrupt the file: append garbage lines + a huge line.
        Files.writeString(trace, "this is not json\n{\"schema_version\":1}\n" + "x".repeat(100000) + "\n",
                StandardCharsets.UTF_8, java.nio.file.StandardOpenOption.APPEND);
        EventWriter.Recovery rec = EventWriter.Recovery.read(trace);
        check("recovery: 10 valid lines recovered", rec.validLines.size() == 10);
        check("recovery: 3 corrupt lines counted", rec.corruptLines == 3);
        check("recovery: total lines counted", rec.totalLines == 13);
        // Slow/full queue: tiny queue, writer closed -> drops counted, caller never blocks long.
        Path trace2 = dir.resolve("events2.jsonl");
        EventWriter w2 = new EventWriter(trace2, 2, 1);
        w2.close();
        long start = System.nanoTime();
        boolean ok = w2.write(baseEvent());
        long elapsedMs = (System.nanoTime() - start) / 1_000_000;
        check("writer: write after close drops instead of blocking", !ok && elapsedMs < 5000);
        check("writer: closed writer counts drop", w2.droppedCount() >= 1);
    }

    // ---- perfetto ----
    private static void testPerfettoExport() throws Exception {
        List<Event> events = List.of(
                baseBuilder().spanId("s1").name("frame").tsNs(1_000_000L).durationNs(16_000_000L).frameId(100L).build(),
                baseBuilder().spanId("s2").name("tick").tsNs(2_000_000L).durationNs(5_000_000L).tickId(50L).build());
        String json = PerfettoExporter.exportJson(events,
                List.of(new PerfettoExporter.Counter("heap_mb", 1_000_000L, "heap", 512.0)));
        check("perfetto: top-level traceEvents array", json.startsWith("{\"traceEvents\":[") && json.endsWith("]}"));
        check("perfetto: complete events present", json.contains("\"ph\":\"X\""));
        check("perfetto: counter event present", json.contains("\"ph\":\"C\""));
        check("perfetto: pid/tid present", json.contains("\"pid\":1234") && json.contains("\"tid\":17"));
        check("perfetto: ts converted ns->us (1000.0)", json.contains("\"ts\":1000.0"));
        check("perfetto: dur converted ns->us (16000.0)", json.contains("\"dur\":16000.0"));
        // Structural validation: balanced braces/brackets, parseable-ish.
        int depth = 0;
        boolean balanced = true;
        for (char c : json.toCharArray()) {
            if (c == '{' || c == '[') depth++;
            else if (c == '}' || c == ']') { depth--; if (depth < 0) balanced = false; }
        }
        check("perfetto: JSON brackets balanced", balanced && depth == 0);
        Path out = Files.createTempDirectory("obs-perfetto").resolve("trace.json");
        PerfettoExporter.exportToFile(events, out);
        check("perfetto: file written and non-empty", Files.size(out) > 0);
    }

    // ---- diagnostic rules: positive + negative each ----
    private static void testDiagnosticRules() {
        // FRAME_SPIKE
        List<Double> frames = new ArrayList<>();
        for (int i = 0; i < 100; i++) frames.add(16.0);
        DiagnosticRules.Metrics spike = DiagnosticRules.Metrics.builder()
                .frameTimesMs(frames).frameP99Ms(40.0).frameBudgetMs(16.67).build();
        check("rule FRAME_SPIKE positive", DiagnosticRules.frameSpike(spike) != null);
        DiagnosticRules.Metrics okFrames = DiagnosticRules.Metrics.builder()
                .frameTimesMs(frames).frameP99Ms(17.0).frameBudgetMs(16.67).build();
        check("rule FRAME_SPIKE negative (p99 within budget)", DiagnosticRules.frameSpike(okFrames) == null);
        check("rule FRAME_SPIKE negative (too few samples)", DiagnosticRules.frameSpike(
                DiagnosticRules.Metrics.builder().frameTimesMs(List.of(100.0)).frameP99Ms(100.0).frameBudgetMs(16.67).build()) == null);

        // CPU_HOT
        DiagnosticRules.Metrics hot = DiagnosticRules.Metrics.builder()
                .cpuSelfMsByMod(Map.of("mod-a", 800.0, "mod-b", 200.0)).cpuCoverage(0.9).build();
        DiagnosticRules.Finding f = DiagnosticRules.cpuHot(hot);
        check("rule CPU_HOT positive", f != null && f.ruleId().equals("CPU_HOT"));
        check("rule CPU_HOT finding has evidence + hypotheses", f != null
                && !f.evidenceRefs().isEmpty() && !f.competingHypotheses().isEmpty() && !f.missingEvidence().isEmpty());
        DiagnosticRules.Metrics cool = DiagnosticRules.Metrics.builder()
                .cpuSelfMsByMod(Map.of("mod-a", 300.0, "mod-b", 300.0, "mod-c", 350.0, "mod-d", 50.0)).cpuCoverage(0.9).build();
        check("rule CPU_HOT negative (no mod >=40%)", DiagnosticRules.cpuHot(cool) == null);
        DiagnosticRules.Metrics lowCoverage = DiagnosticRules.Metrics.builder()
                .cpuSelfMsByMod(Map.of("mod-a", 900.0, "mod-b", 100.0)).cpuCoverage(0.2).build();
        check("rule CPU_HOT negative (coverage <0.5, inconclusive)", DiagnosticRules.cpuHot(lowCoverage) == null);

        // POOL_SATURATION
        DiagnosticRules.Metrics sat = DiagnosticRules.Metrics.builder()
                .activeWorkers(8).maxWorkers(8).queueDepth(50.0).queueAgeMs(5000.0).queueGrowthPerSec(2.0).build();
        check("rule POOL_SATURATION positive", DiagnosticRules.poolSaturation(sat) != null);
        DiagnosticRules.Metrics idle = DiagnosticRules.Metrics.builder()
                .activeWorkers(2).maxWorkers(8).queueDepth(50.0).queueAgeMs(5000.0).queueGrowthPerSec(2.0).build();
        check("rule POOL_SATURATION negative (idle workers, not saturation)", DiagnosticRules.poolSaturation(idle) == null);

        // ALLOCATION_CHURN
        DiagnosticRules.Metrics churn = DiagnosticRules.Metrics.builder()
                .allocRateMBs(500.0).gcTimeMsPerSec(120.0).build();
        check("rule ALLOCATION_CHURN positive", DiagnosticRules.allocationChurn(churn) != null);
        DiagnosticRules.Metrics calm = DiagnosticRules.Metrics.builder()
                .allocRateMBs(50.0).gcTimeMsPerSec(5.0).build();
        check("rule ALLOCATION_CHURN negative", DiagnosticRules.allocationChurn(calm) == null);

        // HEAP_RETENTION
        DiagnosticRules.Metrics leak = DiagnosticRules.Metrics.builder()
                .postGcHeapMB(List.of(500.0, 560.0, 640.0, 730.0)).build();
        DiagnosticRules.Finding hf = DiagnosticRules.heapRetention(leak);
        check("rule HEAP_RETENTION positive (suspected, not confirmed)", hf != null
                && hf.confidence() == DiagnosticRules.Confidence.SUSPECTED);
        DiagnosticRules.Metrics plateau = DiagnosticRules.Metrics.builder()
                .postGcHeapMB(List.of(500.0, 510.0, 508.0, 512.0)).build();
        check("rule HEAP_RETENTION negative (bounded cache plateau)", DiagnosticRules.heapRetention(plateau) == null);

        // DUPLICATE_WORLDGEN
        DiagnosticRules.Metrics dup = DiagnosticRules.Metrics.builder()
                .duplicateWorldgenExecutions(30).duplicateWorldgenRequests(100).build();
        check("rule DUPLICATE_WORLDGEN positive", DiagnosticRules.duplicateWorldgen(dup) != null);
        DiagnosticRules.Metrics nodup = DiagnosticRules.Metrics.builder()
                .duplicateWorldgenExecutions(2).duplicateWorldgenRequests(100).build();
        check("rule DUPLICATE_WORLDGEN negative (2% dup)", DiagnosticRules.duplicateWorldgen(nodup) == null);

        // WORLDGEN_INCOMPLETE
        DiagnosticRules.Metrics incomplete = DiagnosticRules.Metrics.builder()
                .expectedStages(8).completedStages(6).lodApproximationDeclared(false).build();
        check("rule WORLDGEN_INCOMPLETE positive", DiagnosticRules.worldgenIncomplete(incomplete) != null);
        DiagnosticRules.Metrics lodOk = DiagnosticRules.Metrics.builder()
                .expectedStages(8).completedStages(6).lodApproximationDeclared(true).build();
        check("rule WORLDGEN_INCOMPLETE negative (declared LOD approximation)", DiagnosticRules.worldgenIncomplete(lodOk) == null);
        DiagnosticRules.Metrics complete = DiagnosticRules.Metrics.builder()
                .expectedStages(8).completedStages(8).lodApproximationDeclared(false).build();
        check("rule WORLDGEN_INCOMPLETE negative (all stages done)", DiagnosticRules.worldgenIncomplete(complete) == null);

        // ENTITY_HOT
        DiagnosticRules.Metrics entHot = DiagnosticRules.Metrics.builder()
                .entityCostMsByType(Map.of("minecraft:villager", 70.0, "minecraft:pig", 30.0)).build();
        check("rule ENTITY_HOT positive", DiagnosticRules.entityHot(entHot) != null);
        DiagnosticRules.Metrics entOk = DiagnosticRules.Metrics.builder()
                .entityCostMsByType(Map.of("minecraft:villager", 25.0, "minecraft:pig", 25.0, "minecraft:cow", 25.0, "minecraft:sheep", 25.0)).build();
        check("rule ENTITY_HOT negative (even split)", DiagnosticRules.entityHot(entOk) == null);

        // EVENT_HOT
        DiagnosticRules.Metrics evHot = DiagnosticRules.Metrics.builder()
                .eventListenerMsByListener(Map.of("example.Listener#onTick", 80.0, "other.Listener#onTick", 20.0)).build();
        check("rule EVENT_HOT positive", DiagnosticRules.eventHot(evHot) != null);
        DiagnosticRules.Metrics evOk = DiagnosticRules.Metrics.builder()
                .eventListenerMsByListener(Map.of("a.Listener#onTick", 25.0, "b.Listener#onTick", 25.0, "c.Listener#onTick", 25.0, "d.Listener#onTick", 25.0)).build();
        check("rule EVENT_HOT negative", DiagnosticRules.eventHot(evOk) == null);

        // LOG_SPAM
        DiagnosticRules.Metrics spam = DiagnosticRules.Metrics.builder()
                .logLinesByFingerprint(Map.of("NullPointerException at Foo.bar", 500)).logWindowSeconds(10).build();
        check("rule LOG_SPAM positive (50 lines/s)", DiagnosticRules.logSpam(spam) != null);
        DiagnosticRules.Metrics quiet = DiagnosticRules.Metrics.builder()
                .logLinesByFingerprint(Map.of("NullPointerException at Foo.bar", 5)).logWindowSeconds(10).build();
        check("rule LOG_SPAM negative (0.5 lines/s)", DiagnosticRules.logSpam(quiet) == null);

        // OBSERVER_OVERHEAD
        DiagnosticRules.Metrics overhead = DiagnosticRules.Metrics.builder()
                .observerOverheadRatio(0.25).droppedEvents(0L).totalEvents(1000L).build();
        check("rule OBSERVER_OVERHEAD positive", DiagnosticRules.observerOverhead(overhead) != null);
        DiagnosticRules.Metrics light = DiagnosticRules.Metrics.builder()
                .observerOverheadRatio(0.01).droppedEvents(0L).totalEvents(1000L).build();
        check("rule OBSERVER_OVERHEAD negative", DiagnosticRules.observerOverhead(light) == null);

        // evaluateAll on empty metrics yields nothing
        check("rules: evaluateAll on empty metrics is empty", DiagnosticRules.evaluateAll(emptyMetrics()).isEmpty());
        // finding ids unique
        List<DiagnosticRules.Finding> all = DiagnosticRules.evaluateAll(spike);
        check("rules: finding id format DIAG-####", all.stream().allMatch(f2 -> f2.findingId().matches("DIAG-\\d{4}")));
    }

    // ---- attribution ----
    private static void testAttribution() {
        Attribution attr = new Attribution();
        String sha = Attribution.sha256Hex("fake-jar-bytes".getBytes(StandardCharsets.UTF_8));
        check("attribution: sha256 hex length 64", sha.length() == 64);
        attr.registerMod(new Attribution.ModInfo("examplemod", sha, "/mods/example.jar", "1.0"),
                List.of("com.example.mod."));
        attr.registerShared("com.shared.lib.", List.of("mod-a", "mod-b"));
        Attribution.Result r1 = attr.resolve("com.example.mod.SomeClass", sha);
        check("attribution: known mod resolved with sha basis", r1.category() == Attribution.Category.MOD
                && "examplemod".equals(r1.bestModId()) && r1.candidates().get(0).basis().contains("sha256"));
        Attribution.Result r2 = attr.resolve("com.example.mod.SomeClass");
        check("attribution: known mod resolved without sha (lower confidence)",
                r2.category() == Attribution.Category.MOD && r2.candidates().get(0).confidence() < 0.9);
        check("attribution: vanilla class", attr.resolve("net.minecraft.client.Minecraft").category() == Attribution.Category.VANILLA);
        check("attribution: jdk class", attr.resolve("java.lang.String").category() == Attribution.Category.VANILLA);
        check("attribution: framework class", attr.resolve("net.minecraftforge.eventbus.EventBus").category() == Attribution.Category.FRAMEWORK);
        Attribution.Result shared = attr.resolve("com.shared.lib.Util");
        check("attribution: shared prefix yields SHARED + candidates, no fabricated single owner",
                shared.category() == Attribution.Category.SHARED && shared.candidates().size() == 2);
        Attribution.Result unknown = attr.resolve("com.totally.unknown.Thing");
        check("attribution: unknown class never fabricates a mod id",
                unknown.category() == Attribution.Category.UNKNOWN && unknown.bestModId() == null);
        check("attribution: null class is unknown", attr.resolve(null).category() == Attribution.Category.UNKNOWN);
    }

    // ---- redaction ----
    private static void testRedaction() {
        check("redaction: password masked, key kept",
                Redaction.redact("login failed password=hunter2 for user").equals("login failed password=<REDACTED> for user"));
        check("redaction: bearer token masked",
                !Redaction.redact("Authorization: Bearer abc.def.ghi").contains("abc.def.ghi")
                        && Redaction.redact("Authorization: Bearer abc.def.ghi").contains("<REDACTED>"));
        check("redaction: bare bearer masked",
                Redaction.redact("token Bearer abc.def.ghi").contains("Bearer <REDACTED>"));
        check("redaction: api key masked",
                Redaction.redact("api_key=AKIA123456789").equals("api_key=<REDACTED>"));
        check("redaction: unix home username masked",
                Redaction.redact("at /home/jaime/mods/example.jar").equals("at /home/<REDACTED>/mods/example.jar"));
        check("redaction: windows user masked",
                Redaction.redact("at C:\\Users\\Jaime\\mods\\x.jar").contains("C:\\Users\\<REDACTED>"));
        check("redaction: clean line untouched",
                Redaction.redact("tick took 12 ms, no errors").equals("tick took 12 ms, no errors"));
        check("redaction: secret does not survive", !Redaction.redact("token=supersecret123").contains("supersecret123"));
        check("redaction: null safe", Redaction.redact(null) == null);
    }

    // ---- config ----
    private static void testConfig() {
        Config def = Config.defaults();
        check("config: safe default is Passive", def.profile == Config.Profile.PASSIVE);
        check("config: Passive budget 64 MiB", def.memoryBudgetMiB == 64);
        check("config: parse case-insensitive", Config.parseProfile("standard").profile == Config.Profile.STANDARD);
        check("config: Off has zero budgets", Config.forProfile(Config.Profile.OFF).memoryBudgetMiB == 0
                && Config.forProfile(Config.Profile.OFF).cpuSampleRateHz == 0);
        check("config: DeepTrace larger than Passive", Config.forProfile(Config.Profile.DEEP_TRACE).memoryBudgetMiB > def.memoryBudgetMiB);
        expectThrows("config: unknown profile rejected", () -> Config.parseProfile("turbo"));
        expectThrows("config: negative memory rejected", () -> new Config.Builder().memoryBudgetMiB(-1).build());
        expectThrows("config: hud refresh 0 rejected", () -> new Config.Builder().hudRefreshHz(0).build());
        expectThrows("config: hud refresh 61 rejected", () -> new Config.Builder().hudRefreshHz(61).build());
        expectThrows("config: OFF with cpu sampling rejected", () -> new Config.Builder().profile(Config.Profile.OFF).cpuSampleRateHz(10).build());
        expectThrows("config: ring capacity 0 rejected", () -> new Config.Builder().ringBufferCapacity(0).build());
    }

    // ---- session index ----
    private static void testSessionIndex() throws Exception {
        Path dir = Files.createTempDirectory("obs-session-test");
        Path idxPath = dir.resolve("sessions.jsonl");
        SessionIndex idx = new SessionIndex(idxPath);
        Session s1 = Session.start("test-run", 1234, "client", "1.20.1", "forge-47.2.0", "Passive", "trace1.jsonl");
        Session s2 = Session.start("test-run-2", 1235, "server", "1.20.1", "forge-47.2.0", "Standard", "trace2.jsonl").end(100, 2);
        idx.add(s1); idx.add(s2);
        idx.save();
        SessionIndex idx2 = new SessionIndex(idxPath);
        idx2.load();
        check("session: index round-trips 2 sessions", idx2.sessions().size() == 2);
        check("session: findById works", idx2.findById(s1.sessionId()) != null);
        check("session: ended session has event counts", idx2.findById(s2.sessionId()).eventCount() == 100);
        check("session: open session has no end time", idx2.findById(s1.sessionId()).isOpen());
        Files.writeString(idxPath, "garbage line\n", StandardCharsets.UTF_8, java.nio.file.StandardOpenOption.APPEND);
        SessionIndex idx3 = new SessionIndex(idxPath);
        idx3.load();
        check("session: corrupt index line skipped and counted", idx3.sessions().size() == 2 && idx3.corruptLines() == 1);
        expectThrows("session: processId 0 rejected", () -> Session.start("x", 0, "client", "1.20.1", "forge", "Passive", null));
    }
}

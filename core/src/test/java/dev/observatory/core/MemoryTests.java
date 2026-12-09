package dev.observatory.core;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * M5 memory/GPU test harness (JUnit-free, same pattern as CoreTests /
 * WorldgenTests). Covers: live MXBean sampling, post-GC comparability,
 * histogram parse/diff, retained import parse + missing-retained honesty,
 * weak-ref lifecycle pos/neg + no strong reference, NMT parse, GL ledger
 * orphan/reload negative control, timer-query delayed reads + backlog,
 * sensor unavailability, rule pos/neg, dump preflight/quota.
 * Run via scripts/test-core.sh (runs CoreTests, WorldgenTests, then this).
 */
public final class MemoryTests {
    private static int passed;
    private static int failed;
    private static final List<String> failures = new ArrayList<>();

    public static void main(String[] args) throws Exception {
        testMeasurementKind();
        testMemoryStatsLive();
        testPostGcComparability();
        testHeapHistogram();
        testMiniJson();
        testRetainedAnalysis();
        testLifecycleTracker();
        testNativeMemory();
        testGlLedger();
        testGpuMetrics();
        testMemoryRules();
        testHeapDumpGuard();

        System.out.println("========================================");
        System.out.println("MemoryTests: PASS=" + passed + " FAIL=" + failed + " TOTAL=" + (passed + failed));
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
        check(name + " (expected=" + expected + " actual=" + actual + ")",
                Math.abs(expected - actual) <= eps);
    }

    private static void expectThrows(String name, Runnable r) {
        try { r.run(); check(name, false); }
        catch (IllegalArgumentException | IllegalStateException e) { check(name, true); }
    }

    // ---- measurement kind ----
    private static void testMeasurementKind() {
        check("kind: measured label", MeasurementKind.MEASURED.label().equals("measured"));
        check("kind: fromLabel estimated", MeasurementKind.fromLabel("estimated") == MeasurementKind.ESTIMATED);
        check("kind: fromLabel 'not measured'", MeasurementKind.fromLabel("not measured") == MeasurementKind.NOT_MEASURED);
        check("kind: fromLabel unknown -> NOT_MEASURED", MeasurementKind.fromLabel("bogus") == MeasurementKind.NOT_MEASURED);
        check("kind: fromLabel null -> NOT_MEASURED", MeasurementKind.fromLabel(null) == MeasurementKind.NOT_MEASURED);
    }

    // ---- live memory stats ----
    private static void testMemoryStatsLive() throws Exception {
        MemoryStats stats = new MemoryStats();
        MemoryStats.Sample s1 = stats.sample();
        check("mem: heap used > 0", s1.heapUsedBytes() != null && s1.heapUsedBytes() > 0);
        check("mem: heap committed >= used", s1.heapCommittedBytes() != null && s1.heapCommittedBytes() >= s1.heapUsedBytes());
        check("mem: heap max present", s1.heapMaxBytes() != null && s1.heapMaxBytes() > 0);
        check("mem: classes loaded > 0", s1.loadedClassCount() != null && s1.loadedClassCount() > 0);
        check("mem: gc count >= 0", s1.gcCollections() != null && s1.gcCollections() >= 0);
        check("mem: rss NOT_AVAILABLE from MXBeans (never 0)", s1.rssBytes() == null
                && s1.rssKind() == MeasurementKind.NOT_AVAILABLE);
        check("mem: os name present", s1.osName() != null && !s1.osName().isBlank());
        check("mem: attributes omit absent rss", !s1.toAttributes().containsKey("rss.mb"));
        check("mem: attributes carry heap kind", "measured".equals(s1.toAttributes().get("measurement_kind.heap")));

        // Second sample after allocating: allocation rate becomes measurable.
        byte[] sink = new byte[0];
        for (int i = 0; i < 200; i++) { sink = new byte[50_000]; }
        if (sink.length == 0) System.out.println("unreachable");
        Thread.sleep(15);
        MemoryStats.Sample s2 = stats.sample();
        check("mem: alloc rate measured on 2nd sample", s2.allocRateMBps() != null && !s2.allocRateMBps().isNaN()
                && s2.allocRateMBps() >= 0);

        MemoryStats.Sample withOs = MemoryStats.withOsFigures(s2, 800L * 1024 * 1024, null, null, null, null);
        check("mem: withOsFigures fills rss + kind", withOs.rssBytes() != null
                && withOs.rssKind() == MeasurementKind.MEASURED);
        check("mem: withOsFigures keeps heap", withOs.heapUsedBytes().equals(s2.heapUsedBytes()));
    }

    private static MemoryStats.Sample sampleWith(long tsNs, long heapBytes, String cause) {
        return new MemoryStats.Sample(tsNs, heapBytes, heapBytes, heapBytes * 2, heapBytes,
                null, null, null, null, null, 0L, 0L, null, null, null, null,
                null, null, null, null, null, null, null,
                0L, 0L, cause, null, null, "Linux", MeasurementKind.MEASURED,
                MeasurementKind.NOT_MEASURED, MeasurementKind.MEASURED);
    }

    private static void testPostGcComparability() {
        List<MemoryStats.Sample> samples = List.of(
                sampleWith(0, 100L * 1024 * 1024, "G1 Evacuation Pause"),
                sampleWith(1_000_000_000L, 120L * 1024 * 1024, "G1 Evacuation Pause"),
                sampleWith(2_000_000_000L, 140L * 1024 * 1024, "Allocation Failure"),
                sampleWith(3_000_000_000L, 150L * 1024 * 1024, null),
                sampleWith(4_000_000_000L, 160L * 1024 * 1024, "G1 Evacuation Pause"));
        List<Long> g1 = MemoryStats.postGcLiveSet(samples, "G1 Evacuation Pause");
        check("postgc: only same-cause samples", g1.size() == 3);
        check("postgc: values in order", g1.get(0) == 100L * 1024 * 1024 && g1.get(2) == 160L * 1024 * 1024);
        check("postgc: unknown cause -> empty", MemoryStats.postGcLiveSet(samples, "nope").isEmpty());
        check("postgc: null cause -> empty", MemoryStats.postGcLiveSet(samples, null).isEmpty());

        checkEq("postgc: slope 100MB/min over 60s",
                100.0, MemoryStats.postGcSlopeMBPerMin(
                        List.of(100L * 1024 * 1024, 200L * 1024 * 1024),
                        List.of(0L, 60_000_000_000L)), 0.01);
        check("postgc: slope NaN with <2 samples",
                Double.isNaN(MemoryStats.postGcSlopeMBPerMin(List.of(1L), List.of(0L))));
        check("postgc: rising by >= 50MB",
                MemoryStats.strictlyRisingByAtLeast(
                        List.of(100L, 200L, 300L), 50L));
        check("postgc: plateau is NOT rising (negative control)",
                !MemoryStats.strictlyRisingByAtLeast(List.of(100L, 200L, 200L), 50L));
        check("postgc: <3 samples is NOT rising",
                !MemoryStats.strictlyRisingByAtLeast(List.of(100L, 200L), 0L));
        checkEq("gc: overhead 5%", 5.0, MemoryStats.gcOverheadPct(50, 1000), 0.001);
        check("gc: overhead NaN on bad window", Double.isNaN(MemoryStats.gcOverheadPct(50, 0)));
    }

    // ---- histogram ----
    private static void testHeapHistogram() {
        HeapHistogram.Histogram h = HeapHistogram.of(List.of(
                new HeapHistogram.Entry("a.A", 10, 1000),
                new HeapHistogram.Entry("b.B", 5, 500),
                new HeapHistogram.Entry("c.C", 1, 100)), 2);
        check("hist: top-2 kept + __other__", h.entries().size() == 3 && h.otherClasses() == 1);
        check("hist: __other__ folds the rest", h.entries().get(HeapHistogram.OTHER).shallowBytes() == 100);
        check("hist: totals include folded", h.totalBytes() == 1600 && h.totalInstances() == 16);
        check("hist: topByBytes order", h.topByBytes(1).get(0).className().equals("a.A"));

        HeapHistogram.Histogram base = HeapHistogram.of(List.of(
                new HeapHistogram.Entry("a.A", 10, 800),
                new HeapHistogram.Entry("b.B", 5, 500),
                new HeapHistogram.Entry("gone.G", 3, 300)));
        List<HeapHistogram.DiffEntry> diff = h.diff(base);
        check("hist: diff top grower is a.A (+200B)", diff.get(0).className().equals("a.A")
                && diff.get(0).deltaBytes() == 200);
        check("hist: diff includes vanished class negative",
                diff.stream().anyMatch(d -> d.className().equals("gone.G") && d.deltaBytes() == -300));
        check("hist: topGrowers threshold",
                h.topGrowers(base, 150).size() == 1 && h.topGrowers(base, 1000).isEmpty());

        String jcmd = " num     #instances         #bytes  class name (module)\n"
                + "-------------------------------------------------------\n"
                + "   1:        123456      123456789  java.lang.String\n"
                + "   2:          2345        1234567  [B (java.base@17.0.21)\n"
                + "   3:             9            144  com.example.Cache\n"
                + "garbage line without numbers\n"
                + "Total        125810      124691500\n";
        HeapHistogram.Histogram parsed = HeapHistogram.parseJcmdHistogram(jcmd);
        check("hist: jcmd parses 3 classes", parsed.entries().size() == 3);
        check("hist: jcmd strips module suffix", parsed.entries().containsKey("[B"));
        check("hist: jcmd counts malformed line", parsed.malformedLines() == 1);
        check("hist: jcmd total bytes", parsed.totalBytes() == 123456789L + 1234567L + 144L);

        HeapHistogram.Histogram csv = HeapHistogram.parseCsvHistogram(
                "class,instances,bytes\ncom.example.A,10,1000\nbadline\ncom.example.B,2,200\n");
        check("hist: csv parses 2 classes + 1 malformed", csv.entries().size() == 2 && csv.malformedLines() == 1);
        expectThrows("hist: null text rejected", () -> HeapHistogram.parseJcmdHistogram(null));
    }

    // ---- mini json ----
    private static void testMiniJson() {
        Object v = MiniJson.parse("{\"a\": [1, 2.5, \"x\\n\\u0041\", true, null], \"b\": {}}");
        Map<String, Object> obj = MiniJson.asObject(v, "root");
        check("json: array size 5", MiniJson.asArray(obj.get("a"), "a").size() == 5);
        check("json: string escapes", MiniJson.asArray(obj.get("a"), "a").get(2).equals("x\nA"));
        check("json: number types", MiniJson.asLong(MiniJson.asArray(obj.get("a"), "a").get(0), "n") == 1L);
        check("json: duplicate keys last wins",
                MiniJson.asLong(MiniJson.asObject(MiniJson.parse("{\"k\":1,\"k\":2}"), "o").get("k"), "k") == 2L);
        expectThrows("json: trailing content rejected", () -> MiniJson.parse("{} junk"));
        expectThrows("json: unterminated object rejected", () -> MiniJson.parse("{\"a\":"));
        expectThrows("json: bad escape rejected", () -> MiniJson.parse("\"\\q\""));
    }

    private static final String RETAINED_JSON = "{"
            + "\"format\": \"observatory-retained-v1\", \"tool\": \"MAT\", \"tool_version\": \"1.15.0\","
            + "\"generated_at\": \"2026-12-09T10:00:00Z\", \"heap_dump\": \"heap.hprof\","
            + "\"dominators\": ["
            + "  {\"id\": 1, \"class_name\": \"com.example.Cache\", \"shallow_bytes\": 48,"
            + "   \"retained_bytes\": 1932735284, \"retained_instances\": 18420,"
            + "   \"gc_root_path\": [{\"class_name\": \"com.example.Main\", \"field\": \"cache\", \"kind\": \"static\"},"
            + "                    {\"class_name\": \"com.example.Cache\", \"field\": \"entries\", \"kind\": \"field\"}]},"
            + "  {\"id\": 2, \"class_name\": \"java.util.HashMap\", \"shallow_bytes\": 56,"
            + "   \"retained_bytes\": 1024, \"retained_instances\": 3}"
            + "]}";

    private static void testRetainedAnalysis() {
        RetainedAnalysis.Report empty = RetainedAnalysis.empty();
        check("retained: empty report has no retained data",
                empty.retainedBytesFor("com.example.Cache").isEmpty() && empty.dominators().isEmpty());

        RetainedAnalysis.Report r = RetainedAnalysis.parse(RETAINED_JSON);
        check("retained: tool + dump recorded", "MAT".equals(r.tool()) && "heap.hprof".equals(r.heapDump()));
        check("retained: 2 dominators", r.dominators().size() == 2);
        check("retained: bytes for Cache",
                r.retainedBytesFor("com.example.Cache").orElse(-1) == 1932735284L);
        check("retained: absent class -> empty (honest, not 0)",
                r.retainedBytesFor("no.Such").isEmpty());
        check("retained: suspects >= 1MB is only Cache", r.suspects(1024L * 1024L).size() == 1);
        check("retained: gc root path present", r.gcRootPathFor("com.example.Cache").size() == 2
                && r.gcRootPathFor("com.example.Cache").get(0).field().equals("cache"));
        check("retained: gc root path unknown -> empty list",
                r.gcRootPathFor("java.util.HashMap").isEmpty());
        check("retained: total retained", r.totalRetainedBytes() == 1932735284L + 1024L);
        check("retained: describe mentions class + bytes",
                RetainedAnalysis.describe(r.dominators().get(0)).contains("com.example.Cache"));

        expectThrows("retained: wrong format rejected",
                () -> RetainedAnalysis.parse("{\"format\":\"other\",\"tool\":\"MAT\",\"dominators\":[]}"));
        expectThrows("retained: retained < shallow rejected",
                () -> RetainedAnalysis.parse("{\"format\":\"observatory-retained-v1\",\"tool\":\"MAT\","
                        + "\"dominators\":[{\"class_name\":\"x.Y\",\"shallow_bytes\":100,\"retained_bytes\":50}]}"));
        expectThrows("retained: missing retained_bytes rejected",
                () -> RetainedAnalysis.parse("{\"format\":\"observatory-retained-v1\",\"tool\":\"MAT\","
                        + "\"dominators\":[{\"class_name\":\"x.Y\"}]}"));
        expectThrows("retained: malformed JSON rejected",
                () -> RetainedAnalysis.parse("{not json"));
    }

    // ---- lifecycle tracker ----
    private static void testLifecycleTracker() throws Exception {
        LifecycleTracker t = new LifecycleTracker(0, 0);
        Object kept = new Object();
        t.watch(kept, "kept-1", LifecycleTracker.Category.CHUNK, "example");
        check("lifecycle: watched, no event -> no suspect", t.suspects(1000).isEmpty());
        t.lifecycleEvent("kept-1", 1000);
        check("lifecycle: event + still alive -> suspect", t.suspects(1000).size() == 1
                && t.suspects(1000).get(0).id().equals("kept-1"));
        check("lifecycle: suspect carries owner", t.suspects(1000).get(0).ownerMod().equals("example"));

        // Grace period not elapsed -> no suspect.
        LifecycleTracker slow = new LifecycleTracker(60_000, 2);
        Object kept2 = new Object();
        slow.watch(kept2, "kept-2", LifecycleTracker.Category.WORLD, "example");
        slow.lifecycleEvent("kept-2", 1000);
        check("lifecycle: grace not elapsed -> no suspect", slow.suspects(2000).isEmpty());
        // Not enough GC cycles -> no suspect even after grace.
        slow.noteGcCycle();
        check("lifecycle: 1 GC < min 2 -> no suspect", slow.suspects(100_000).isEmpty());
        slow.noteGcCycle();
        check("lifecycle: grace + 2 GCs -> suspect", slow.suspects(100_000).size() == 1);

        // Released object: sentinel must NOT keep it alive, and it must never be a suspect.
        LifecycleTracker rel = new LifecycleTracker(0, 0);
        rel.watch(new byte[1_000_000], "released-1", LifecycleTracker.Category.ENTITY, "example");
        rel.lifecycleEvent("released-1", 0);
        boolean collected = false;
        for (int i = 0; i < 50 && !collected; i++) {
            System.gc();
            Thread.sleep(10);
            collected = rel.drainCollected().contains("released-1");
        }
        check("lifecycle: sentinel does not keep referent alive (collected)", collected);
        check("lifecycle: released object is COLLECTED state",
                rel.state("released-1") == LifecycleTracker.State.COLLECTED);
        check("lifecycle: released object never a suspect", rel.suspects(System.currentTimeMillis()).isEmpty());

        expectThrows("lifecycle: null referent rejected",
                () -> new LifecycleTracker().watch(null, "x", LifecycleTracker.Category.CHUNK, "m"));
        LifecycleTracker f = new LifecycleTracker();
        f.watch(new Object(), "gone", LifecycleTracker.Category.CACHE, "m");
        f.forget("gone");
        check("lifecycle: forget removes watch", f.state("gone") == null && f.watchedCount() == 0);
    }

    // ---- native memory ----
    private static final String NMT_SAMPLE = "Native Memory Tracking:\n"
            + "\n"
            + "Total: reserved=123456789, committed=98765432\n"
            + "-                 Java Heap (reserved=83886080, committed=67108864)\n"
            + "-                     Class (reserved=12345678, committed=11234567)\n"
            + "-                    Thread (reserved=1234567, committed=123456)\n"
            + "-                      Code (reserved=12345678, committed=1234567)\n"
            + "Some unexpected line\n";

    private static void testNativeMemory() {
        NativeMemory.NmtSummary nmt = NativeMemory.parseNmtSummary(NMT_SAMPLE);
        check("nmt: totals parsed", nmt.totalCommittedBytes() == 98765432L);
        check("nmt: 4 categories", nmt.categories().size() == 4);
        check("nmt: heap committed", nmt.committedFor("Java Heap") == 67108864L);
        check("nmt: unknown category -> null", nmt.committedFor("Nope") == null);
        check("nmt: malformed line counted", nmt.malformedLines() == 1);

        NativeMemory.NmtSummary off = NativeMemory.parseNmtSummary(
                "Native Memory Tracking is not enabled\n");
        check("nmt: NMT off -> no totals (NOT_AVAILABLE, not zero)",
                off.totalCommittedBytes() == null && off.categories().isEmpty());

        NativeMemory.NmtSummary suffixed = NativeMemory.parseNmtSummary(
                "Total: reserved=100M, committed=50M\n-  Java Heap (reserved=80M, committed=40M)\n");
        check("nmt: M suffix parsed", suffixed.totalCommittedBytes() == 50L * 1024 * 1024);
        expectThrows("nmt: null text rejected", () -> NativeMemory.parseNmtSummary(null));

        NativeMemory.DirectBufferLedger ledger = new NativeMemory.DirectBufferLedger();
        ledger.allocate("b1", "example", 1024, "com.example.A#alloc:42");
        ledger.allocate("b2", "example", 2048, "com.example.B#alloc:7");
        ledger.allocate("b3", "other", 512, "com.example.A#alloc:42");
        check("nmt: ledger live bytes", ledger.liveBytes() == 3584);
        check("nmt: ledger peak", ledger.peakLiveBytes() == 3584);
        check("nmt: ledger live for owner", ledger.liveForOwner("example").size() == 2);
        check("nmt: ledger top stack is largest (B, 2048)",
                ledger.topStacks(1).get(0).getValue() == 2048L);
        check("nmt: ledger groups same stack hash (A totals 1536)",
                ledger.topStacks(10).stream().anyMatch(e -> e.getValue() == 1536L));
        check("nmt: release unknown id -> false", !ledger.release("nope"));
        check("nmt: release reduces live", ledger.release("b1") && ledger.liveBytes() == 2560);
        check("nmt: release returns bytes", ledger.totalReleasedBytes() == 1024);

        NativeMemory.DirectBufferLedger big = new NativeMemory.DirectBufferLedger();
        for (int i = 0; i < 520; i++) big.allocate("x" + i, "m", 8, "stack-" + i);
        check("nmt: stack-hash cardinality capped (overflow counted)",
                big.overflowStacks() > 0);

        NativeMemory.Reconciliation rec = NativeMemory.reconcile(
                8L * 1024 * 1024 * 1024, 4L * 1024 * 1024 * 1024, 512L * 1024 * 1024, null);
        check("nmt: reconcile remainder explicit",
                rec.unaccountedBytes() == 8L * 1024 * 1024 * 1024 - (4L * 1024 * 1024 * 1024 + 512L * 1024 * 1024));
        check("nmt: reconcile prefers NMT when present",
                NativeMemory.reconcile(8L, 4L, 1L, 5L).accountedBytes() == 5L);
        check("nmt: reconcile without RSS -> unknown remainder",
                NativeMemory.reconcile(null, 4L, 1L, 5L).unaccountedBytes() == null);
        check("nmt: reconcile negative remainder warns",
                NativeMemory.reconcile(1L, 4L, 1L, 5L).warning() != null);
    }

    // ---- GL ledger ----
    private static void testGlLedger() {
        checkEq("gl: texture 1024x1024 RGBA with mipmaps",
                5592405, GlLedger.estimateTextureBytes(1024, 1024, 4.0, true, 1), 1.0);
        checkEq("gl: texture without mipmaps",
                4194304, GlLedger.estimateTextureBytes(1024, 1024, 4.0, false, 1), 1.0);
        checkEq("gl: cubemap 6 layers",
                25165824, GlLedger.estimateTextureBytes(1024, 1024, 4.0, false, 6), 1.0);
        check("gl: shader estimate is source*4", GlLedger.estimateShaderBytes(100) == 400);
        expectThrows("gl: bad texture size rejected",
                () -> GlLedger.estimateTextureBytes(0, 64, 4.0, false, 1));

        GlLedger ledger = new GlLedger();
        ledger.create(1, GlLedger.ResourceType.TEXTURE, "example", "atlas", "ctx1",
                GlLedger.estimateTextureBytes(512, 512, 4.0, true, 1));
        ledger.create(2, GlLedger.ResourceType.BUFFER, "example", "vbo", "ctx1", 4096);
        ledger.create(3, GlLedger.ResourceType.PROGRAM, "other", "shader", "ctx1", 8000);
        check("gl: live count 3", ledger.liveCount() == 3);
        check("gl: estimated bytes by owner",
                ledger.estimatedBytesForOwner("example") == 1398101L + 4096L);
        check("gl: peak tracked", ledger.peakEstimatedBytes() == ledger.liveEstimatedBytes());
        check("gl: resize updates bytes",
                ledger.resize(2, 8192) && ledger.estimatedBytesForOwner("example") == 1398101L + 8192L);
        check("gl: delete unknown -> false", !ledger.delete(99));
        check("gl: delete works", ledger.delete(3) && ledger.liveCount() == 2);

        // Reload: old texture never recreated -> orphan; recreated one -> not an orphan.
        ledger.beginReload();
        check("gl: orphan after reload (never recreated)", ledger.orphansAfterReload().size() == 2);
        ledger.create(4, GlLedger.ResourceType.TEXTURE, "example", "atlas", "ctx1",
                GlLedger.estimateTextureBytes(512, 512, 4.0, true, 1));
        List<GlLedger.Orphan> orphans = ledger.orphansAfterReload();
        check("gl: recreated logical name is NOT an orphan (negative control)",
                orphans.size() == 1 && orphans.get(0).logicalName().equals("vbo"));
        check("gl: orphan carries owner + estimated bytes",
                orphans.get(0).ownerMod().equals("example") && orphans.get(0).estimatedBytes() == 8192);

        List<GlLedger.Orphan> dead = ledger.destroyContext("ctx1");
        check("gl: context destroy orphans all live in it", dead.size() == 3 && ledger.liveCount() == 0);
        check("gl: totals counted", ledger.totalCreated() == 4 && ledger.totalReleased() == 4);
    }

    // ---- GPU metrics ----
    private static void testGpuMetrics() {
        GpuMetrics.TimerQueryPool pool = new GpuMetrics.TimerQueryPool(2, 3);
        Optional<GpuMetrics.TimerQuery> q1 = pool.begin(10);
        Optional<GpuMetrics.TimerQuery> q2 = pool.begin(10);
        check("gpu: pool accepts up to capacity", q1.isPresent() && q2.isPresent());
        check("gpu: pool full -> dropped + empty", pool.begin(10).isEmpty() && pool.dropped() == 1);
        check("gpu: backlog counts old queries", pool.backlog(20, 5) == 2);
        int id1 = q1.get().id();
        check("gpu: result NOT available before delay", !pool.complete(id1, 8_000_000L, 12));
        check("gpu: result available after delay", pool.complete(id1, 8_000_000L, 13));
        check("gpu: completed counted", pool.completed() == 1);
        check("gpu: complete unknown id -> false", !pool.complete(999, 1L, 100));
        check("gpu: available lists delayed queries", pool.available(13).size() == 1);
        check("gpu: destroyContext invalidates + drops",
                pool.destroyContext().size() == 1 && pool.inflightCount() == 0 && pool.dropped() == 2);

        GpuMetrics.RenderPassAggregation agg = new GpuMetrics.RenderPassAggregation();
        agg.add(new GpuMetrics.PassStats(GpuMetrics.RenderPass.TERRAIN, 5.0, 8.0,
                100L, 120L, 20L, 40L, 1000L, 2000L, 1024L, 0L, Map.of()));
        agg.add(new GpuMetrics.PassStats(GpuMetrics.RenderPass.TERRAIN, 7.0, null,
                90L, 110L, 20L, 35L, 900L, 1800L, 512L, 0L, Map.of()));
        checkEq("gpu: mean CPU uses both samples", 6.0, agg.meanCpuMs(GpuMetrics.RenderPass.TERRAIN), 0.001);
        checkEq("gpu: mean GPU uses only covered sample (never CPU fallback)",
                8.0, agg.meanGpuMs(GpuMetrics.RenderPass.TERRAIN), 0.001);
        checkEq("gpu: coverage 50%", 0.5, agg.gpuCoverage(GpuMetrics.RenderPass.TERRAIN), 0.001);
        check("gpu: coverage NaN with no samples",
                Double.isNaN(agg.gpuCoverage(GpuMetrics.RenderPass.SHADOWS)));
        check("gpu: total draw calls summed", agg.totalDrawCalls(GpuMetrics.RenderPass.TERRAIN) == 75);
        check("gpu: total upload bytes summed", agg.totalUploadBytes(GpuMetrics.RenderPass.TERRAIN) == 1536);

        GpuMetrics.Sensors none = GpuMetrics.unavailable("no-nvml");
        check("gpu: unavailable sensors -> no metrics (never 0)",
                none.availableMetrics().isEmpty() && none.vramUsedMB() == null);
        GpuMetrics.Sensors some = new GpuMetrics.Sensors(42.0, 1800.0, 65.0, 220.0,
                8192L, 10240L, null, null, "nvml", "device-global");
        check("gpu: available metrics listed", some.availableMetrics().size() == 6);
        check("gpu: process memory absent stays absent", some.processMemoryMB() == null);

        check("gpu: bottleneck needs measured GPU time",
                !GpuMetrics.gpuBottleneckEvidence(
                        new GpuMetrics.FrameGpu(1, 2.0, null, MeasurementKind.NOT_MEASURED, 0, 0), 16.67));
        check("gpu: bottleneck evidence when GPU busy + CPU idle",
                GpuMetrics.gpuBottleneckEvidence(
                        new GpuMetrics.FrameGpu(1, 2.0, 15.0, MeasurementKind.MEASURED, 1, 0), 16.67));
        check("gpu: no bottleneck when CPU is the limiter",
                !GpuMetrics.gpuBottleneckEvidence(
                        new GpuMetrics.FrameGpu(1, 14.0, 15.0, MeasurementKind.MEASURED, 1, 0), 16.67));
    }

    // ---- memory rules ----
    private static void testMemoryRules() {
        MemoryRules.Metrics growth = MemoryRules.Metrics.builder()
                .rssBytes(List.of(1_000_000_000L, 1_100_000_000L, 1_200_000_000L))
                .heapCommittedBytes(List.of(500_000_000L, 500_000_000L, 500_000_000L))
                .rssGrowthBytes(200_000_000L).warmup(false).build();
        var f = MemoryRules.nativeGrowth(growth);
        check("rule: NATIVE_GROWTH positive", f != null && f.ruleId().equals("NATIVE_GROWTH"));
        check("rule: NATIVE_GROWTH is SUSPECTED, never confirmed",
                f != null && f.confidence() == DiagnosticRules.Confidence.SUSPECTED);
        check("rule: NATIVE_GROWTH names no owner",
                f != null && !f.title().contains("example") && !f.title().contains("minecraft"));

        check("rule: NATIVE_GROWTH negative on warmup",
                MemoryRules.nativeGrowth(MemoryRules.Metrics.builder()
                        .rssBytes(List.of(1_000_000_000L, 1_100_000_000L, 1_200_000_000L))
                        .heapCommittedBytes(List.of(500_000_000L, 500_000_000L, 500_000_000L))
                        .rssGrowthBytes(200_000_000L).warmup(true).build()) == null);
        check("rule: NATIVE_GROWTH negative when heap explains growth",
                MemoryRules.nativeGrowth(MemoryRules.Metrics.builder()
                        .rssBytes(List.of(1_000_000_000L, 1_100_000_000L, 1_200_000_000L))
                        .heapCommittedBytes(List.of(500_000_000L, 600_000_000L, 700_000_000L))
                        .rssGrowthBytes(200_000_000L).warmup(false).build()) == null);
        check("rule: NATIVE_GROWTH negative with <3 samples",
                MemoryRules.nativeGrowth(MemoryRules.Metrics.builder()
                        .rssBytes(List.of(1_000_000_000L, 1_100_000_000L))
                        .rssGrowthBytes(200_000_000L).warmup(false).build()) == null);
        check("rule: NATIVE_GROWTH negative without heap data (inconclusive)",
                MemoryRules.nativeGrowth(MemoryRules.Metrics.builder()
                        .rssBytes(List.of(1_000_000_000L, 1_100_000_000L, 1_200_000_000L))
                        .rssGrowthBytes(200_000_000L).warmup(false).build()) == null);

        var gl = MemoryRules.glResourceLeak(MemoryRules.Metrics.builder()
                .glOrphans(6).glOrphanEstimatedBytes(10L * 1024 * 1024).glLiveCount(100).build());
        check("rule: GL_RESOURCE_LEAK positive (>=5 orphans)",
                gl != null && gl.confidence() == DiagnosticRules.Confidence.SUSPECTED);
        check("rule: GL_RESOURCE_LEAK negative below thresholds",
                MemoryRules.glResourceLeak(MemoryRules.Metrics.builder()
                        .glOrphans(4).glOrphanEstimatedBytes(1L * 1024 * 1024).build()) == null);
        check("rule: GL_RESOURCE_LEAK negative with no orphans",
                MemoryRules.glResourceLeak(MemoryRules.Metrics.builder().glOrphans(0).build()) == null);
        check("rule: GL_RESOURCE_LEAK positive on bytes alone",
                MemoryRules.glResourceLeak(MemoryRules.Metrics.builder()
                        .glOrphans(1).glOrphanEstimatedBytes(100L * 1024 * 1024).build()) != null);

        var life = MemoryRules.leakSuspectLifecycle(MemoryRules.Metrics.builder()
                .lifecycleSuspects(2).lifecycleSuspectIds(List.of("chunk-1", "chunk-2"))
                .postGcRising(true).postGcSlopeMBPerMin(12.5).warmup(false).build());
        check("rule: LEAK_SUSPECT_LIFECYCLE corroborated -> PROBABLE",
                life != null && life.confidence() == DiagnosticRules.Confidence.PROBABLE);
        var life2 = MemoryRules.leakSuspectLifecycle(MemoryRules.Metrics.builder()
                .lifecycleSuspects(1).postGcRising(false).warmup(false).build());
        check("rule: LEAK_SUSPECT_LIFECYCLE uncorroborated -> SUSPECTED",
                life2 != null && life2.confidence() == DiagnosticRules.Confidence.SUSPECTED);
        check("rule: LEAK_SUSPECT_LIFECYCLE negative on warmup",
                MemoryRules.leakSuspectLifecycle(MemoryRules.Metrics.builder()
                        .lifecycleSuspects(3).postGcRising(true).warmup(true).build()) == null);
        check("rule: LEAK_SUSPECT_LIFECYCLE negative with no suspects",
                MemoryRules.leakSuspectLifecycle(MemoryRules.Metrics.builder()
                        .lifecycleSuspects(0).build()) == null);

        List<DiagnosticRules.Finding> all = DiagnosticRules.evaluateAll(
                DiagnosticRules.Metrics.builder().build(), null,
                MemoryRules.Metrics.builder()
                        .rssBytes(List.of(1_000_000_000L, 1_100_000_000L, 1_200_000_000L))
                        .heapCommittedBytes(List.of(500_000_000L, 500_000_000L, 500_000_000L))
                        .rssGrowthBytes(200_000_000L).warmup(false)
                        .glOrphans(6).glOrphanEstimatedBytes(10L * 1024 * 1024).build());
        check("rule: combined evaluateAll includes both M5 rules",
                all.stream().anyMatch(x -> x.ruleId().equals("NATIVE_GROWTH"))
                        && all.stream().anyMatch(x -> x.ruleId().equals("GL_RESOURCE_LEAK")));
        check("rule: combined evaluateAll with null memory metrics still works",
                DiagnosticRules.evaluateAll(DiagnosticRules.Metrics.builder().build(), null, null).isEmpty());
    }

    // ---- heap dump guard ----
    private static void testHeapDumpGuard() throws Exception {
        Path dir = Files.createTempDirectory(Path.of("core", "build"), "heapdump-test");
        try {
            HeapDump guard = new HeapDump();
            check("dump: no opt-in rejected",
                    !guard.request(dir, "heap.hprof", 1024, false, "test").allowed());
            check("dump: missing dir rejected",
                    !guard.request(Path.of("core", "build", "no-such-dir"), "heap.hprof", 1024, true, "test").allowed());
            check("dump: zero estimate rejected",
                    !guard.request(dir, "heap.hprof", 0, true, "test").allowed());
            check("dump: absurd estimate rejected (disk space)",
                    !guard.request(dir, "heap.hprof", Long.MAX_VALUE / 2, true, "test").allowed());
            HeapDump.Preflight ok = guard.request(dir, "heap.hprof", 1024, true, "test");
            check("dump: valid request allowed", ok.allowed() && ok.manifest() != null);
            check("dump: manifest carries anonymisation warning",
                    ok.manifest().warning() != null && ok.manifest().warning().contains("NOT reliably anonymisable"));

            // Cooldown: a dump 1 minute ago blocks a new request (default cooldown 10 min).
            HeapDump cool = new HeapDump();
            cool.recordDumpForTest(System.currentTimeMillis() - 60_000, 1024);
            check("dump: cooldown blocks", !cool.request(dir, "heap.hprof", 1024, true, "test").allowed());
            // Quota: 3 dumps taken blocks the 4th.
            HeapDump quota = new HeapDump();
            quota.recordDumpForTest(System.currentTimeMillis() - 60_000_000, 1024);
            quota.recordDumpForTest(System.currentTimeMillis() - 60_000_000, 1024);
            quota.recordDumpForTest(System.currentTimeMillis() - 60_000_000, 1024);
            check("dump: quota blocks 4th dump",
                    !quota.request(dir, "heap.hprof", 1024, true, "test").allowed());

            // A real dump of this small test JVM, then delete it.
            HeapDump real = new HeapDump();
            HeapDump.Preflight pre = real.request(dir, "real.hprof", 1024, true, "test");
            check("dump: real preflight allowed", pre.allowed());
            Path written = real.perform(pre.manifest());
            check("dump: real heap dump written", Files.exists(written) && Files.size(written) > 0);
            check("dump: counters updated", real.dumpsTaken() == 1 && real.totalDumpBytes() > 0);
            Files.deleteIfExists(written);
            expectThrows("dump: perform without manifest rejected",
                    () -> {
                        try { real.perform(null); } catch (Exception e) { throw new IllegalStateException(e); }
                    });
        } finally {
            Files.deleteIfExists(dir.resolve("heap.hprof"));
            Files.deleteIfExists(dir);
        }
    }
}

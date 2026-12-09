package dev.observatory.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * M6 test harness (JUnit-free, same pattern as CoreTests /
 * WorldgenTests / MemoryTests). Covers: startup waterfall ordering,
 * gaps, unobserved phases, cold/warm compare; payload-free packet
 * aggregation + endpoint separation; I/O stall correlation pos/neg;
 * mixin index import + overlap classification; EventBus heavy
 * listeners + registration-leak pos/neg; incident T-minus timeline,
 * cause-chain parsing, black-box budget + OOM path, heartbeat;
 * evidence refs resolve/unresolved; all 9 new M6 rules pos/neg;
 * combined evaluateAll wiring. Run via scripts/test-core.sh.
 */
public final class M6Tests {
    private static int passed;
    private static int failed;
    private static final List<String> failures = new ArrayList<>();

    public static void main(String[] args) throws Exception {
        testStartup();
        testNetworkIo();
        testMixinIndex();
        testEventBusProfile();
        testIncident();
        testEvidenceRef();
        testM6Rules();
        testCombinedEvaluateAll();

        System.out.println("========================================");
        System.out.println("M6Tests: PASS=" + passed + " FAIL=" + failed + " TOTAL=" + (passed + failed));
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
        catch (IllegalArgumentException e) { check(name, true); }
    }

    // ---- startup ----

    private static void testStartup() {
        Startup.Timeline t = new Startup.Timeline(Startup.StartKind.COLD, 0);
        t.add(new Startup.Phase(Startup.PhaseKind.MOD_DISCOVERY, -1, -1, null,
                Startup.PhaseStatus.UNOBSERVED, List.of(), null));
        t.add(new Startup.Phase(Startup.PhaseKind.CLASS_LOADING, 0, 500_000_000L, null,
                Startup.PhaseStatus.MEASURED, List.of(), null));
        t.add(new Startup.Phase(Startup.PhaseKind.REGISTRY_INIT, 700_000_000L, 900_000_000L, "example",
                Startup.PhaseStatus.MEASURED, List.of("slow registry"), null));
        check("startup: unobserved phase listed", t.unobserved().size() == 1);
        checkEq("startup: total duration ms", 900.0, t.totalDurationNs() / 1_000_000.0, 0.01);
        check("startup: one gap found", t.gaps().size() == 1);
        checkEq("startup: gap is 200 ms", 200.0, t.gaps().get(0).durationMs(), 0.01);
        String wf = t.waterfallText();
        check("startup: waterfall shows unobserved", wf.contains("unobserved"));
        check("startup: waterfall shows gap", wf.contains("gap 200.0 ms"));
        check("startup: waterfall shows attributed mod", wf.contains("mod=example"));

        Startup.Timeline bad = new Startup.Timeline(Startup.StartKind.COLD, 0);
        bad.add(new Startup.Phase(Startup.PhaseKind.CLASS_LOADING, 100, 200, null,
                Startup.PhaseStatus.MEASURED, List.of(), null));
        expectThrows("startup: out-of-order phase rejected", () ->
                bad.add(new Startup.Phase(Startup.PhaseKind.REGISTRY_INIT, 150, 300, null,
                        Startup.PhaseStatus.MEASURED, List.of(), null)));

        Startup.Timeline base = new Startup.Timeline(Startup.StartKind.COLD, 0);
        base.add(new Startup.Phase(Startup.PhaseKind.CLASS_LOADING, 0, 400_000_000L, null,
                Startup.PhaseStatus.MEASURED, List.of(), null));
        List<Startup.PhaseDelta> deltas = t.compare(base);
        check("startup: compare finds class-loading delta", deltas.stream()
                .anyMatch(d -> d.kind() == Startup.PhaseKind.CLASS_LOADING && d.deltaMs() != null
                        && Math.abs(d.deltaMs() - 100.0) < 0.01));
        check("startup: same start kind, no mismatch", deltas.stream().noneMatch(Startup.PhaseDelta::coldVsWarmMismatch));

        Startup.Timeline warm = new Startup.Timeline(Startup.StartKind.WARM, 0);
        warm.add(new Startup.Phase(Startup.PhaseKind.CLASS_LOADING, 0, 100_000_000L, null,
                Startup.PhaseStatus.MEASURED, List.of(), null));
        check("startup: cold vs warm mismatch flagged",
                warm.compare(base).stream().allMatch(Startup.PhaseDelta::coldVsWarmMismatch));

        Startup.Timeline err = new Startup.Timeline(Startup.StartKind.COLD, 0);
        err.add(new Startup.Phase(Startup.PhaseKind.MENU_READY, 0, 10, null,
                Startup.PhaseStatus.ERROR, List.of(), "menu failed to open"));
        check("startup: error phase listed", err.errors().size() == 1);
        check("startup: error in waterfall", err.waterfallText().contains("ERROR: menu failed to open"));
        expectThrows("startup: measured phase with end < start rejected", () ->
                new Startup.Phase(Startup.PhaseKind.MENU_READY, 500, 100, null,
                        Startup.PhaseStatus.MEASURED, List.of(), null));
    }

    // ---- network / I/O ----

    private static void testNetworkIo() {
        NetworkIo net = new NetworkIo();
        NetworkIo.PacketKey key = new NetworkIo.PacketKey("play:custom", NetworkIo.Direction.SERVERBOUND, "example:channel");
        for (int i = 0; i < 10; i++) {
            net.recordPacket(key, 100 + i, 100_000, 200_000, 500_000, true, i == 9, 12.5,
                    NetworkIo.EndpointKind.REMOTE, 3);
        }
        NetworkIo.PacketStats s = net.packetStats().get(key);
        check("net: count exact", s.count() == 10);
        check("net: bytes exact", s.bytes() == 1045);
        checkEq("net: rate per sec over 10 s", 1.0, s.ratePerSec(10.0), 0.001);
        checkEq("net: mean handler ms", 0.5, s.meanHandlerMs(), 0.001);
        checkEq("net: error rate", 0.1, s.errorRate(), 0.001);
        checkEq("net: size p50", 104.0, s.sizeP50(), 1.0);
        checkEq("net: size max", 109.0, s.sizeMax(), 0.001);
        checkEq("net: observed latency p50 (never RTT)", 12.5, s.observedLatencyP50Ms(), 0.001);
        check("net: remote endpoint counted", net.endpointCounts().get(NetworkIo.EndpointKind.REMOTE)[0] == 10);
        check("net: integrated endpoint absent (separate)", !net.endpointCounts().containsKey(NetworkIo.EndpointKind.INTEGRATED));
        check("net: topByCount finds the key", net.topByCount(1).get(0).key().equals(key));
        expectThrows("net: negative size rejected", () ->
                net.recordPacket(key, -1, 0, 0, 0, true, false, null, NetworkIo.EndpointKind.REMOTE, 0));
        expectThrows("net: blank channel rejected", () ->
                new NetworkIo.PacketKey("play:custom", NetworkIo.Direction.CLIENTBOUND, " "));

        // Size samples are bounded but counts stay exact.
        NetworkIo net2 = new NetworkIo();
        NetworkIo.PacketKey k2 = new NetworkIo.PacketKey("play:keepalive", NetworkIo.Direction.CLIENTBOUND, "minecraft:keepalive");
        for (int i = 0; i < 5000; i++) net2.recordPacket(k2, 10, 0, 0, 0, false, false, null, NetworkIo.EndpointKind.INTEGRATED, 0);
        NetworkIo.PacketStats s2 = net2.packetStats().get(k2);
        check("net: 5000 packets counted exactly", s2.count() == 5000);
        check("net: size samples capped, drops counted", s2.droppedSizeSamples() == 5000 - 4096);

        // Disk I/O + stall correlation.
        NetworkIo io = new NetworkIo();
        io.recordIo(new NetworkIo.IoEvent(NetworkIo.IoSubsystem.REGION_FILES, NetworkIo.IoKind.READ,
                65536, 80_000_000L, false, 2, 1_000_000_000L, 1_080_000_000L));
        io.recordIo(new NetworkIo.IoEvent(NetworkIo.IoSubsystem.SAVE, NetworkIo.IoKind.WRITE,
                4096, 5_000_000L, true, 0, 2_000_000_000L, 2_005_000_000L));
        check("io: region reads counted", io.ioStats().get(NetworkIo.IoSubsystem.REGION_FILES).reads() == 1);
        check("io: save error counted", io.ioStats().get(NetworkIo.IoSubsystem.SAVE).errors() == 1);
        Optional<NetworkIo.IoStallCorrelation> pos =
                io.correlateStall(1_050_000_000L, 1_200_000_000L);
        check("io: stall correlates with overlapping I/O", pos.isPresent());
        check("io: overlap is 30 ms", pos.isPresent() && Math.abs(pos.get().overlapNs() - 30_000_000L) < 1);
        check("io: correlation carries uncertainty note", pos.isPresent() && pos.get().uncertainty().contains("correlation only"));
        check("io: no overlap means no correlation (async I/O not blamed)",
                io.correlateStall(3_000_000_000L, 3_100_000_000L).isEmpty());
        check("io: inverted interval means no correlation", io.correlateStall(5, 5).isEmpty());
    }

    // ---- mixin index ----

    private static final String MIXIN_JSON = """
            {"format":"observatory-mixin-index-v1","mixins":[
              {"configId":"a.mixins.json","mixinClass":"com.example.MixinA","modId":"moda",
               "targetClass":"net.minecraft.client.Minecraft","targetMethod":"tick","descriptor":"()V",
               "injectionType":"REDIRECT","priority":1000,"remap":true,"refmap":"OK"},
              {"configId":"b.mixins.json","mixinClass":"com.example.MixinB","modId":"modb",
               "targetClass":"net.minecraft.client.Minecraft","targetMethod":"tick","descriptor":"()V",
               "injectionType":"REDIRECT","priority":1000,"remap":true,"refmap":"OK"},
              {"configId":"c.mixins.json","mixinClass":"com.example.MixinC","modId":"modc",
               "targetClass":"net.minecraft.world.level.Level","targetMethod":"tick","descriptor":"()V",
               "injectionType":"INJECT","priority":1000,"remap":true,"refmap":"OK"},
              {"configId":"d.mixins.json","mixinClass":"com.example.MixinD","modId":"modd",
               "targetClass":"net.minecraft.world.level.Level","targetMethod":"tick","descriptor":"()V",
               "injectionType":"MODIFY_VARIABLE","priority":1000,"remap":true,"refmap":"MISSING"}
            ]}""";

    private static void testMixinIndex() {
        List<MixinIndex.MixinEntry> entries = MixinIndex.importJson(MIXIN_JSON);
        check("mixin: 4 entries imported", entries.size() == 4);
        List<MixinIndex.Overlap> overlaps = MixinIndex.findOverlaps(entries);
        check("mixin: 2 overlaps found", overlaps.size() == 2);
        MixinIndex.Overlap redirect = overlaps.stream()
                .filter(o -> o.kind() == MixinIndex.OverlapKind.REDIRECT_COMPETITION).findFirst().orElse(null);
        check("mixin: redirect competition classified", redirect != null);
        check("mixin: redirect verdict says investigate", redirect != null && redirect.verdict().contains("INVESTIGATE"));
        MixinIndex.Overlap compat = overlaps.stream()
                .filter(o -> o.kind() == MixinIndex.OverlapKind.COMPATIBLE_INJECTIONS).findFirst().orElse(null);
        check("mixin: inject+modify is compatible", compat != null);
        check("mixin: broken lists refmap MISSING", MixinIndex.broken(entries).size() == 1);
        check("mixin: hot target is Minecraft#tick",
                MixinIndex.hotTargets(entries).get(0).getKey().contains("Minecraft#tick"));
        check("mixin: sites by mod", MixinIndex.sitesByMod(entries).get("moda").size() == 1);

        expectThrows("mixin: unknown injection type rejected", () ->
                MixinIndex.importJson("{\"format\":\"observatory-mixin-index-v1\",\"mixins\":["
                        + "{\"configId\":\"x\",\"mixinClass\":\"M\",\"modId\":\"m\",\"targetClass\":\"T\","
                        + "\"targetMethod\":\"t\",\"descriptor\":\"()V\",\"injectionType\":\"TELEPORT\"}]}"));
        expectThrows("mixin: wrong format rejected", () ->
                MixinIndex.importJson("{\"format\":\"other-v2\",\"mixins\":[]}"));
        expectThrows("mixin: blank modId rejected", () ->
                new MixinIndex.MixinEntry("c", "M", " ", "T", "t", "()V",
                        MixinIndex.InjectionType.INJECT, 1000, true, MixinIndex.RefmapStatus.OK, null, false));

        String overwriteJson = """
                {"format":"observatory-mixin-index-v1","mixins":[
                  {"configId":"a","mixinClass":"M1","modId":"m1","targetClass":"T","targetMethod":"t","descriptor":"()V","injectionType":"OVERWRITE","priority":1000},
                  {"configId":"b","mixinClass":"M2","modId":"m2","targetClass":"T","targetMethod":"t","descriptor":"()V","injectionType":"INJECT","priority":1000},
                  {"configId":"c","mixinClass":"M3","modId":"m3","targetClass":"U","targetMethod":"u","descriptor":"()V","injectionType":"INJECT","priority":1000,"applyError":"mixin failed to apply"}
                ]}""";
        List<MixinIndex.Overlap> o2 = MixinIndex.findOverlaps(MixinIndex.importJson(overwriteJson));
        check("mixin: overwrite classified", o2.stream().anyMatch(o -> o.kind() == MixinIndex.OverlapKind.OVERWRITE_CONFLICT));
        check("mixin: single-entry site with apply error is not an overlap",
                o2.stream().noneMatch(o -> o.site().contains("#u")));
    }

    // ---- EventBus profile ----

    private static void testEventBusProfile() {
        EventBusProfile p = new EventBusProfile();
        EventBusProfile.ListenerKey a = new EventBusProfile.ListenerKey("moda", "TickEvent", EventBusProfile.Side.SERVER, 0, "moda.Listener#onTick");
        EventBusProfile.ListenerKey b = new EventBusProfile.ListenerKey("modb", "TickEvent", EventBusProfile.Side.SERVER, 0, "modb.Listener#onTick");
        p.register(a);
        p.register(b);
        p.recordCall(a.listenerId(), 10_000_000L, 8_000_000L, false, null);
        p.recordCall(a.listenerId(), 20_000_000L, 15_000_000L, true, "hash-abc");
        p.recordCall(b.listenerId(), 5_000_000L, 5_000_000L, false, null);
        check("eventbus: top by total is moda", p.topByTotal(1).get(0).key().equals(a));
        checkEq("eventbus: moda total ms", 30.0, p.topByTotal(1).get(0).totalMs(), 0.001);
        checkEq("eventbus: moda mean ms", 15.0, p.topByTotal(1).get(0).meanMs(), 0.001);
        check("eventbus: exception counted + stack hash kept", p.listeners().get(a.listenerId()).exceptions() == 1
                && "hash-abc".equals(p.listeners().get(a.listenerId()).stackHash()));
        check("eventbus: cost by event type", Math.abs(p.costByEventType().get("TickEvent") - 35.0) < 0.001);
        expectThrows("eventbus: unknown listener rejected", () -> p.recordCall("nobody#x", 1, 1, false, null));
        expectThrows("eventbus: self > duration rejected", () -> p.recordCall(a.listenerId(), 1, 2, false, null));
        p.unregister(b.listenerId());
        check("eventbus: unregister flagged", p.listeners().get(b.listenerId()).unregistered());

        // Registration-leak suspicion: owner unloaded, still called after grace.
        long t0 = 1_000_000_000L;
        p.markOwnerUnloaded("moda", t0);
        p.recordCall(a.listenerId(), 1_000_000L, 1_000_000L, false, null); // after unload
        check("eventbus: leak suspect after grace", p.leakSuspects(t0 + 400_000_000_000L, 300_000_000_000L).size() == 1);
        check("eventbus: no suspect inside grace period", p.leakSuspects(t0 + 10_000_000_000L, 300_000_000_000L).isEmpty());
        check("eventbus: modb (owner loaded) never a suspect",
                p.leakSuspects(t0 + 400_000_000_000L, 300_000_000_000L).stream()
                        .noneMatch(s -> s.key().ownerMod().equals("modb")));
    }

    // ---- incident ----

    private static void testIncident() {
        expectThrows("incident: window below 60 s rejected", () ->
                new Incident.IncidentRecord("I1", Incident.IncidentType.OOM, "s", 0,
                        DiagnosticRules.Severity.CRITICAL, DiagnosticRules.Confidence.PROBABLE,
                        59, 0, List.of(), null, List.of(), "unknown", List.of(), null, null,
                        Incident.ExitKind.ABRUPT, false));
        expectThrows("incident: window above 120 s rejected", () ->
                new Incident.IncidentRecord("I1", Incident.IncidentType.OOM, "s", 0,
                        DiagnosticRules.Severity.CRITICAL, DiagnosticRules.Confidence.PROBABLE,
                        121, 0, List.of(), null, List.of(), "unknown", List.of(), null, null,
                        Incident.ExitKind.ABRUPT, false));

        Incident.IncidentRecord rec = new Incident.IncidentRecord("I1", Incident.IncidentType.NATIVE_CRASH, "s", 0,
                DiagnosticRules.Severity.CRITICAL, DiagnosticRules.Confidence.PROBABLE, 90, 5000,
                List.of(new Incident.TimelineEntry(-1000, "e1", "last good frame"),
                        new Incident.TimelineEntry(0, "e2", "process died")),
                null, List.of("moda", "modb"), "stack",
                List.of(new Incident.Attachment("latest.log", "logs/latest.log", 1024, true, 512),
                        new Incident.Attachment("hs_err", "hs_err.log", 2048, false, 0)),
                42L, null, Incident.ExitKind.ABRUPT, false);
        check("incident: native kill has a data gap", rec.hasDataGap());
        check("incident: dropped bytes summed", rec.totalDroppedBytes() == 512);
        check("incident: timeline kept", rec.timeline().size() == 2);

        List<String> log = List.of(
                "java.lang.RuntimeException: tick failed password=hunter2",
                "at com.example.Foo.tick(Foo.java:10)",
                "at org.spongepowered.asm.mixin.transformer.MixinTransformer.transform(MixinTransformer.java:1)",
                "Caused by: java.lang.NullPointerException: null value",
                "at com.example.Bar.run(Bar.java:5)",
                "Suppressed: java.lang.IllegalStateException: suppressed one");
        Incident.CauseNode root = Incident.parseCauseChain(log);
        check("incident: cause chain parsed", root != null);
        check("incident: root type", root != null && root.exceptionType().equals("java.lang.RuntimeException"));
        check("incident: secret redacted from message", root != null && !root.message().contains("hunter2"));
        check("incident: mixin frame flagged", root != null && root.mixinFrame());
        check("incident: cause chain depth 2", root != null && root.chainDepth() == 2);
        check("incident: cause type", root != null && root.cause() != null
                && root.cause().exceptionType().equals("java.lang.NullPointerException"));
        check("incident: suppressed attached", root != null && root.cause() != null
                && root.cause().suppressed().size() == 1);
        check("incident: no exception line means null", Incident.parseCauseChain(List.of("hello world")) == null);

        Incident.BlackBoxRecorder bb = new Incident.BlackBoxRecorder(16);
        bb.record("0123456789ABCDEF"); // fills exactly
        bb.record("GHIJ"); // wraps, drops counted
        check("incident: black box wrapped", bb.wrapped());
        check("incident: black box dropped bytes counted", bb.droppedBytes() == 4);
        check("incident: black box snapshot keeps latest bytes", bb.snapshot().contains("GHIJ"));
        bb.recordOom();
        check("incident: OOM marker recorded without new allocation path", bb.totalBytes() > 20);

        Incident.Heartbeat hb = new Incident.Heartbeat("render", 1_000_000_000L, 5_000_000_000L, false);
        check("incident: heartbeat stalled after threshold", hb.isStalled(7_000_000_000L));
        check("incident: heartbeat not stalled before threshold", !hb.isStalled(2_000_000_000L));
        Incident.Heartbeat paused = new Incident.Heartbeat("render", 1_000_000_000L, 5_000_000_000L, true);
        check("incident: expected pause is not a freeze", !paused.isStalled(100_000_000_000L));
    }

    // ---- evidence refs ----

    private static void testEvidenceRef() {
        check("evidence: event ref parses", EvidenceRef.parse("event:s42") != null
                && EvidenceRef.parse("event:s42").kind() == EvidenceRef.Kind.EVENT);
        check("evidence: chunk ref parses", EvidenceRef.parse("chunk:minecraft:overworld:12,-4") != null);
        check("evidence: method ref parses", EvidenceRef.parse("method:com.example.Foo#bar") != null);
        check("evidence: heap ref parses", EvidenceRef.parse("heap:example.Cache->items") != null);
        check("evidence: unknown kind is null", EvidenceRef.parse("bogus:x") == null);
        check("evidence: no colon is null", EvidenceRef.parse("event") == null);
        expectThrows("evidence: malformed chunk rejected", () -> new EvidenceRef.Ref(EvidenceRef.Kind.CHUNK, "nocomma"));
        expectThrows("evidence: malformed method rejected", () -> new EvidenceRef.Ref(EvidenceRef.Kind.METHOD, "NoHash"));
        check("evidence: builders round-trip", EvidenceRef.chunk("minecraft:overworld", 12, -4).toString()
                .equals("chunk:minecraft:overworld:12,-4"));
        check("evidence: method builder", EvidenceRef.method("com.example.Foo", "bar").toString()
                .equals("method:com.example.Foo#bar"));

        DiagnosticRules.Finding f = new DiagnosticRules.Finding("DIAG-1", "FRAME_SPIKE", "1.0.0",
                DiagnosticRules.Severity.HIGH, DiagnosticRules.Confidence.PROBABLE, "t", "d",
                List.of("event:s42", "span:s40", "chunk:minecraft:overworld:1,2", "metric:frame.p99_ms=99.00"),
                List.of(), List.of(), "s");
        check("evidence: fromFinding finds canonical refs", EvidenceRef.fromFinding(f).size() == 3);
        check("evidence: unresolved lists missing event",
                EvidenceRef.unresolved(f, Set.of("s40"), Set.of("s40")).size() == 1);
        check("evidence: all resolve when known",
                EvidenceRef.unresolved(f, Set.of("s42"), Set.of("s40", "s42")).isEmpty());
    }

    // ---- M6 rules ----

    private static M6Rules.Metrics.Builder base() { return M6Rules.Metrics.builder(); }

    private static void testM6Rules() {
        // CPU_BOTTLENECK
        DiagnosticRules.Finding cpu = M6Rules.cpuBottleneck(base()
                .renderThreadCpuPct(92.0).gpuUtilPct(25.0).frameP99Ms(40.0).frameBudgetMs(16.67).build());
        check("rule CPU_BOTTLENECK positive", cpu != null && cpu.ruleId().equals("CPU_BOTTLENECK"));
        check("rule CPU_BOTTLENECK negative: VSync/cap excluded", M6Rules.cpuBottleneck(base()
                .renderThreadCpuPct(92.0).gpuUtilPct(25.0).frameP99Ms(40.0).frameBudgetMs(16.67)
                .fpsCapOrVsync(true).build()) == null);
        check("rule CPU_BOTTLENECK negative: GPU unmeasured cannot confirm", M6Rules.cpuBottleneck(base()
                .renderThreadCpuPct(92.0).frameP99Ms(40.0).frameBudgetMs(16.67).build()) == null);
        check("rule CPU_BOTTLENECK negative: GPU busy, not CPU-bound", M6Rules.cpuBottleneck(base()
                .renderThreadCpuPct(92.0).gpuUtilPct(90.0).frameP99Ms(40.0).frameBudgetMs(16.67).build()) == null);
        check("rule CPU_BOTTLENECK negative: warmup", M6Rules.cpuBottleneck(base()
                .renderThreadCpuPct(92.0).gpuUtilPct(25.0).frameP99Ms(40.0).frameBudgetMs(16.67)
                .warmup(true).build()) == null);

        // GPU_BOTTLENECK
        DiagnosticRules.Finding gpu = M6Rules.gpuBottleneck(base()
                .gpuDurationP95Ms(15.0).gpuBudgetMs(16.67).gpuQueryCoverage(0.9).gpuUtilPct(95.0).build());
        check("rule GPU_BOTTLENECK positive", gpu != null && gpu.ruleId().equals("GPU_BOTTLENECK"));
        check("rule GPU_BOTTLENECK negative: utilisation alone insufficient (low coverage)",
                M6Rules.gpuBottleneck(base().gpuDurationP95Ms(15.0).gpuBudgetMs(16.67)
                        .gpuQueryCoverage(0.1).gpuUtilPct(99.0).build()) == null);
        check("rule GPU_BOTTLENECK negative: GPU p95 under budget", M6Rules.gpuBottleneck(base()
                .gpuDurationP95Ms(5.0).gpuBudgetMs(16.67).gpuQueryCoverage(0.9).build()) == null);

        // LOCK_CONTENTION
        DiagnosticRules.Finding lock = M6Rules.lockContention(base()
                .lockWaiterThread("Server thread").lockOwnerThread("Worker-1").lockWaitMs(120.0)
                .lockOwnerStackPresent(true).lockId("chunk-lock").build());
        check("rule LOCK_CONTENTION positive", lock != null && lock.ruleId().equals("LOCK_CONTENTION"));
        check("rule LOCK_CONTENTION negative: short wait", M6Rules.lockContention(base()
                .lockWaiterThread("A").lockOwnerThread("B").lockWaitMs(10.0)
                .lockOwnerStackPresent(true).lockId("l").build()) == null);
        check("rule LOCK_CONTENTION negative: no owner stack, no causal link", M6Rules.lockContention(base()
                .lockWaiterThread("A").lockOwnerThread("B").lockWaitMs(120.0)
                .lockOwnerStackPresent(false).lockId("l").build()) == null);
        check("rule LOCK_CONTENTION negative: waiter==owner", M6Rules.lockContention(base()
                .lockWaiterThread("A").lockOwnerThread("A").lockWaitMs(120.0)
                .lockOwnerStackPresent(true).lockId("l").build()) == null);

        // DEADLOCK
        DiagnosticRules.Finding dl = M6Rules.deadlock(base()
                .deadlockCycle(List.of("Thread-A", "Thread-B")).deadlockCycleObserved(true).build());
        check("rule DEADLOCK positive", dl != null && dl.ruleId().equals("DEADLOCK"));
        check("rule DEADLOCK confirmed by observed cycle",
                dl != null && dl.confidence() == DiagnosticRules.Confidence.CONFIRMED);
        check("rule DEADLOCK negative: idle workers, no cycle", M6Rules.deadlock(base()
                .deadlockCycleObserved(false).build()) == null);
        check("rule DEADLOCK negative: single-thread wait is not a cycle", M6Rules.deadlock(base()
                .deadlockCycle(List.of("Thread-A")).deadlockCycleObserved(true).build()) == null);

        // OVERSUBSCRIPTION
        DiagnosticRules.Finding over = M6Rules.oversubscription(base()
                .totalPools(6).runnableWorkers(40).cores(8).runnableRatio(0.9)
                .schedulerLatencyP95Ms(25.0).build());
        check("rule OVERSUBSCRIPTION positive", over != null && over.ruleId().equals("OVERSUBSCRIPTION"));
        check("rule OVERSUBSCRIPTION negative: mostly idle threads", M6Rules.oversubscription(base()
                .totalPools(6).runnableWorkers(40).cores(8).runnableRatio(0.2)
                .schedulerLatencyP95Ms(25.0).build()) == null);
        check("rule OVERSUBSCRIPTION negative: scheduler latency fine", M6Rules.oversubscription(base()
                .totalPools(6).runnableWorkers(40).cores(8).runnableRatio(0.9)
                .schedulerLatencyP95Ms(2.0).build()) == null);

        // IO_STALL
        DiagnosticRules.Finding io = M6Rules.ioStall(base()
                .blockedThreadMs(200.0).ioOverlapMs(80.0).ioBytes(1_000_000L).ioEventPresent(true).build());
        check("rule IO_STALL positive", io != null && io.ruleId().equals("IO_STALL"));
        check("rule IO_STALL negative: no I/O event", M6Rules.ioStall(base()
                .blockedThreadMs(200.0).ioOverlapMs(80.0).ioBytes(1L).ioEventPresent(false).build()) == null);
        check("rule IO_STALL negative: no overlap (async I/O not blamed)", M6Rules.ioStall(base()
                .blockedThreadMs(200.0).ioOverlapMs(0.0).ioBytes(1L).ioEventPresent(true).build()) == null);

        // NETWORK_SPAM
        DiagnosticRules.Finding spam = M6Rules.networkSpam(base()
                .networkChannel("example:spam").networkRatePerSec(250.0).networkBaselineRatePerSec(10.0)
                .networkLoginPhase(false).networkPlayerIdle(true).networkWindowSeconds(60).build());
        check("rule NETWORK_SPAM positive", spam != null && spam.ruleId().equals("NETWORK_SPAM"));
        check("rule NETWORK_SPAM negative: login burst excluded", M6Rules.networkSpam(base()
                .networkChannel("example:spam").networkRatePerSec(250.0).networkBaselineRatePerSec(10.0)
                .networkLoginPhase(true).networkWindowSeconds(60).build()) == null);
        check("rule NETWORK_SPAM negative: rate near baseline", M6Rules.networkSpam(base()
                .networkChannel("example:spam").networkRatePerSec(150.0).networkBaselineRatePerSec(100.0)
                .networkLoginPhase(false).networkWindowSeconds(60).build()) == null);

        // MIXIN_OVERLAP
        DiagnosticRules.Finding mo = M6Rules.mixinOverlap(base()
                .mixinOverlapKind(MixinIndex.OverlapKind.REDIRECT_COMPETITION)
                .mixinTarget("net.minecraft.client.Minecraft#tick()V").mixinCount(2).build());
        check("rule MIXIN_OVERLAP positive (redirect)", mo != null && mo.ruleId().equals("MIXIN_OVERLAP"));
        check("rule MIXIN_OVERLAP never claims confirmed conflict",
                mo != null && mo.title().contains("not a confirmed conflict"));
        DiagnosticRules.Finding moFail = M6Rules.mixinOverlap(base()
                .mixinOverlapKind(MixinIndex.OverlapKind.APPLY_FAILURE)
                .mixinTarget("T#t()V").mixinCount(1).build());
        check("rule MIXIN_OVERLAP apply failure is high severity",
                moFail != null && moFail.severity() == DiagnosticRules.Severity.HIGH);
        check("rule MIXIN_OVERLAP negative: compatible injections", M6Rules.mixinOverlap(base()
                .mixinOverlapKind(MixinIndex.OverlapKind.COMPATIBLE_INJECTIONS)
                .mixinTarget("T#t()V").mixinCount(2).build()) == null);
        check("rule MIXIN_OVERLAP signature change is probable", M6Rules.mixinOverlap(base()
                .mixinOverlapKind(MixinIndex.OverlapKind.SIGNATURE_CHANGE)
                .mixinTarget("T#t()V").mixinCount(1).build()) != null);

        // CRASH_CAUSE
        DiagnosticRules.Finding cc = M6Rules.crashCause(base()
                .crashOccurred(true).hasCrashReport(true).hasTimeline(true).hasCauseChain(true)
                .gapAtCrashMoment(false).crashType("java.lang.OutOfMemoryError").build());
        check("rule CRASH_CAUSE confirmed with full chain",
                cc != null && cc.confidence() == DiagnosticRules.Confidence.CONFIRMED);
        DiagnosticRules.Finding ccGap = M6Rules.crashCause(base()
                .crashOccurred(true).hasCrashReport(true).hasTimeline(true).hasCauseChain(true)
                .gapAtCrashMoment(true).crashType("native crash").build());
        check("rule CRASH_CAUSE gap caps at probable",
                ccGap != null && ccGap.confidence() == DiagnosticRules.Confidence.PROBABLE);
        DiagnosticRules.Finding cc2 = M6Rules.crashCause(base()
                .crashOccurred(true).hasCrashReport(true).hasTimeline(true).hasCauseChain(false)
                .gapAtCrashMoment(false).crashType("crash").build());
        check("rule CRASH_CAUSE probable with 2 pieces",
                cc2 != null && cc2.confidence() == DiagnosticRules.Confidence.PROBABLE);
        DiagnosticRules.Finding cc1 = M6Rules.crashCause(base()
                .crashOccurred(true).hasCrashReport(true).hasTimeline(false).hasCauseChain(false)
                .gapAtCrashMoment(false).crashType("crash").build());
        check("rule CRASH_CAUSE suspected with 1 piece",
                cc1 != null && cc1.confidence() == DiagnosticRules.Confidence.SUSPECTED);
        DiagnosticRules.Finding cc0 = M6Rules.crashCause(base()
                .crashOccurred(true).hasCrashReport(false).hasTimeline(false).hasCauseChain(false)
                .gapAtCrashMoment(false).crashType("crash").build());
        check("rule CRASH_CAUSE inconclusive with no evidence",
                cc0 != null && cc0.confidence() == DiagnosticRules.Confidence.INCONCLUSIVE);
        check("rule CRASH_CAUSE negative: no crash", M6Rules.crashCause(base()
                .crashOccurred(false).hasCrashReport(true).hasTimeline(true).hasCauseChain(true)
                .gapAtCrashMoment(false).crashType("crash").build()) == null);
    }

    private static void testCombinedEvaluateAll() {
        M6Rules.Metrics m6 = base()
                .renderThreadCpuPct(92.0).gpuUtilPct(25.0).frameP99Ms(40.0).frameBudgetMs(16.67)
                .deadlockCycle(List.of("A", "B")).deadlockCycleObserved(true).build();
        List<DiagnosticRules.Finding> all = M6Rules.evaluateAll(m6);
        check("combined: M6 evaluateAll finds 2 findings", all.size() == 2);
        check("combined: all 9 M6 rules evaluated (no crash in empty metrics)",
                M6Rules.evaluateAll(base().build()).isEmpty());

        DiagnosticRules.Metrics base2 = DiagnosticRules.Metrics.builder()
                .frameP99Ms(40.0).frameBudgetMs(16.67)
                .frameTimesMs(List.of(40.0, 40.0, 40.0, 40.0, 40.0, 40.0, 40.0, 40.0, 40.0, 40.0,
                        40.0, 40.0, 40.0, 40.0, 40.0, 40.0, 40.0, 40.0, 40.0, 40.0,
                        40.0, 40.0, 40.0, 40.0, 40.0, 40.0, 40.0, 40.0, 40.0, 40.0))
                .build();
        List<DiagnosticRules.Finding> combined =
                DiagnosticRules.evaluateAll(base2, null, null, m6);
        check("combined: 4-arg overload includes base + M6 findings",
                combined.stream().anyMatch(f -> f.ruleId().equals("FRAME_SPIKE"))
                        && combined.stream().anyMatch(f -> f.ruleId().equals("CPU_BOTTLENECK"))
                        && combined.stream().anyMatch(f -> f.ruleId().equals("DEADLOCK")));
        List<DiagnosticRules.Finding> skipped =
                DiagnosticRules.evaluateAll(base2, null, null, null);
        check("combined: null M6 metrics skips M6 rules",
                skipped.stream().noneMatch(f -> f.ruleId().equals("CPU_BOTTLENECK")));
    }
}

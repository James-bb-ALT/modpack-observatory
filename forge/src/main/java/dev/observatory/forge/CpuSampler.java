package dev.observatory.forge;

import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * Lightweight 10 Hz JVM stack sampler for real CPU/Thread and mod attribution.
 *
 * <p>Runs on a daemon thread only while {@link SessionRecorder#isRecording()}
 * is true. Samples {@code Render thread}, {@code Server thread}, and
 * {@code Worker-*} threads, attributes the top non-JDK frame when unambiguous
 * via {@link ModAttribution} / {@link MixinIndex}, and emits canonical
 * {@code span} events with {@code measurement_kind="sampled"} so the
 * dashboard's CPU/Threads flamegraph and Mods ranking show real game data.
 */
public final class CpuSampler {
    private static final Logger LOGGER = LogManager.getLogger();
    private static final long SAMPLE_INTERVAL_MS = 100L;
    private static final long SAMPLE_DURATION_NS = SAMPLE_INTERVAL_MS * 1_000_000L;

    private final SessionRecorder recorder;
    private final AtomicBoolean running = new AtomicBoolean(false);
    private volatile Map<String, String> uniquePkgToMod = Map.of();
    private Thread thread;

    public CpuSampler(SessionRecorder recorder) {
        this.recorder = recorder;
    }

    /**
     * Builds a lock-free unique-package -> modId lookup from {@link ModAttribution}
     * and {@link MixinIndex}. Ambiguous packages owned by multiple mods are excluded
     * so we never guess attribution.
     */
    public void configureAttribution(ModAttribution modIndex, MixinIndex mixinIndex) {
        Map<String, String> map = new HashMap<>();
        Set<String> ambiguous = new HashSet<>();

        if (mixinIndex != null) {
            for (MixinIndex.MixinConfig cfg : mixinIndex.configs()) {
                addPkg(map, ambiguous, cfg.pkg(), cfg.modId());
            }
        }
        if (modIndex != null) {
            for (ModAttribution.ModEntry entry : modIndex.entries().values()) {
                for (String pkg : entry.topLevelPackages()) {
                    if (pkg.length() >= 3 && !"net".equals(pkg) && !"com".equals(pkg) && !"org".equals(pkg)) {
                        addPkg(map, ambiguous, pkg, entry.modId());
                    }
                }
            }
        }
        this.uniquePkgToMod = Map.copyOf(map);
    }

    private static void addPkg(Map<String, String> map, Set<String> ambiguous, String pkg, String modId) {
        if (pkg == null || pkg.isBlank() || modId == null || modId.isBlank()) {
            return;
        }
        if (ambiguous.contains(pkg)) {
            return;
        }
        String prev = map.get(pkg);
        if (prev == null) {
            map.put(pkg, modId);
        } else if (!prev.equals(modId)) {
            map.remove(pkg);
            ambiguous.add(pkg);
        }
    }

    public synchronized void start() {
        if (running.getAndSet(true)) {
            return;
        }
        thread = new Thread(this::loop, "observatory-cpu-sampler");
        thread.setDaemon(true);
        thread.start();
    }

    public synchronized void stop() {
        running.set(false);
        if (thread != null) {
            thread.interrupt();
            thread = null;
        }
    }

    private void loop() {
        while (running.get()) {
            try {
                Thread.sleep(SAMPLE_INTERVAL_MS);
            } catch (InterruptedException e) {
                if (!running.get()) {
                    return;
                }
            }
            if (!recorder.isRecording() || !ObservatoryConfig.isEnabled()) {
                continue;
            }
            try {
                sampleOnce();
            } catch (RuntimeException e) {
                LOGGER.debug("[observatory] CPU sampler tick error", e);
            }
        }
    }

    private void sampleOnce() {
        Map<Thread, StackTraceElement[]> traces = Thread.getAllStackTraces();
        for (Map.Entry<Thread, StackTraceElement[]> entry : traces.entrySet()) {
            Thread t = entry.getKey();
            String tname = t.getName();
            if (!isTargetThread(tname)) {
                continue;
            }
            Thread.State st = t.getState();
            if (st != Thread.State.RUNNABLE && st != Thread.State.BLOCKED) {
                continue;
            }
            StackTraceElement[] stack = entry.getValue();
            if (stack == null || stack.length == 0) {
                continue;
            }
            StackTraceElement top = pickMeaningfulFrame(stack);
            if (top == null) {
                continue;
            }
            String cls = top.getClassName();
            int dot = cls.lastIndexOf('.');
            String simpleCls = dot >= 0 ? cls.substring(dot + 1) : cls;
            String spanName = simpleCls + "." + top.getMethodName();
            String modId = resolveModId(cls);

            Map<String, Object> attrs = new LinkedHashMap<>();
            attrs.put("name", spanName);
            attrs.put("class", cls);
            attrs.put("method", top.getMethodName());
            attrs.put("thread_state", st.name());
            attrs.put("sample_interval_ms", SAMPLE_INTERVAL_MS);
            if (modId != null) {
                attrs.put("mod_id", modId);
            }
            recorder.recordSpan(spanName, tname, modId, SAMPLE_DURATION_NS, attrs);
        }
    }

    private static boolean isTargetThread(String name) {
        if (name == null) {
            return false;
        }
        return name.equals("Render thread")
                || name.equals("Server thread")
                || name.startsWith("Worker-Main")
                || name.startsWith("Worker-ResourceReload")
                || name.startsWith("Chunk Batcher")
                || name.startsWith("DH-")
                || name.startsWith("C2ME");
    }

    private static StackTraceElement pickMeaningfulFrame(StackTraceElement[] stack) {
        for (StackTraceElement el : stack) {
            String c = el.getClassName();
            if (c.startsWith("java.") || c.startsWith("jdk.") || c.startsWith("sun.")
                    || c.startsWith("dev.observatory.")) {
                continue;
            }
            return el;
        }
        return stack[0];
    }

    private String resolveModId(String className) {
        if (className == null) {
            return null;
        }
        if (className.startsWith("net.minecraft.") || className.startsWith("com.mojang.")) {
            return "minecraft";
        }
        if (className.startsWith("net.minecraftforge.") || className.startsWith("cpw.mods.")) {
            return "forge";
        }
        Map<String, String> pkgs = this.uniquePkgToMod;
        for (Map.Entry<String, String> e : pkgs.entrySet()) {
            String prefix = e.getKey() + ".";
            if (className.startsWith(prefix)) {
                return e.getValue();
            }
        }
        return null;
    }
}

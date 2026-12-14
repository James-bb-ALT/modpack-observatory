package dev.observatory.forge;

import java.lang.management.ManagementFactory;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.management.MBeanServer;
import javax.management.ObjectName;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * Periodic non-blocking shallow-heap-per-mod sampler using HotSpot's
 * {@code DiagnosticCommand#gcClassHistogram} MBean on a low-priority daemon thread.
 */
public final class ModHeapSampler {
    private static final Logger LOGGER = LogManager.getLogger();
    private static final long SAMPLE_INTERVAL_NS = 60_000_000_000L;
    private static final long WARMUP_NS = 15_000_000_000L;
    private static final int MAX_MODS_PER_SAMPLE = 50;
    private static final Pattern HIST_LINE = Pattern.compile("^\\s*\\d+:\\s+(\\d+)\\s+(\\d+)\\s+(\\S+).*$");

    public record ModHeapEntry(String modId, long bytes, long instances, int classes) {}

    private final AtomicBoolean running = new AtomicBoolean(false);
    private final AtomicLong sampleSeq = new AtomicLong(0);
    private final long startNs = System.nanoTime();
    private volatile long lastSampleNs = 0L;
    private volatile boolean unsupported = false;

    public void maybeSampleAsync(Function<String, String> modResolver, Consumer<List<ModHeapEntry>> onResult) {
        if (unsupported || running.get()) {
            return;
        }
        long now = System.nanoTime();
        if (now - startNs < WARMUP_NS) {
            return;
        }
        if (lastSampleNs != 0L && now - lastSampleNs < SAMPLE_INTERVAL_NS) {
            return;
        }
        if (!running.compareAndSet(false, true)) {
            return;
        }
        lastSampleNs = now;
        Thread t = new Thread(() -> {
            try {
                String raw = invokeClassHistogram();
                if (raw != null && !raw.isEmpty()) {
                    List<ModHeapEntry> entries = parseAndAggregate(raw, modResolver);
                    if (!entries.isEmpty()) {
                        onResult.accept(entries);
                    }
                }
            } catch (Throwable e) {
                LOGGER.debug("[Observatory] gcClassHistogram unavailable: {}", e.toString());
                unsupported = true;
            } finally {
                running.set(false);
            }
        }, "Observatory-HeapHistogram");
        t.setDaemon(true);
        t.setPriority(Thread.MIN_PRIORITY);
        t.start();
    }

    public long nextSampleId() {
        return sampleSeq.incrementAndGet();
    }

    private static String invokeClassHistogram() throws Exception {
        MBeanServer server = ManagementFactory.getPlatformMBeanServer();
        ObjectName name = new ObjectName("com.sun.management:type=DiagnosticCommand");
        Object res = server.invoke(
                name,
                "gcClassHistogram",
                new Object[]{new String[0]},
                new String[]{"[Ljava.lang.String;"});
        return res != null ? res.toString() : null;
    }

    static List<ModHeapEntry> parseAndAggregate(String histogramText, Function<String, String> modResolver) {
        Map<String, long[]> acc = new LinkedHashMap<>(); // [bytes, instances, classes]
        String[] lines = histogramText.split("\\R");
        for (String line : lines) {
            Matcher m = HIST_LINE.matcher(line);
            if (!m.matches()) {
                continue;
            }
            long instances = Long.parseLong(m.group(1));
            long bytes = Long.parseLong(m.group(2));
            String cls = m.group(3);
            String modId = classify(cls, modResolver);
            long[] slot = acc.computeIfAbsent(modId, k -> new long[3]);
            slot[0] += bytes;
            slot[1] += instances;
            slot[2] += 1;
        }
        List<ModHeapEntry> list = new ArrayList<>(acc.size());
        for (Map.Entry<String, long[]> e : acc.entrySet()) {
            long[] v = e.getValue();
            list.add(new ModHeapEntry(e.getKey(), v[0], v[1], (int) v[2]));
        }
        list.sort(Comparator.comparingLong(ModHeapEntry::bytes).reversed());
        if (list.size() > MAX_MODS_PER_SAMPLE) {
            return list.subList(0, MAX_MODS_PER_SAMPLE);
        }
        return list;
    }

    private static String classify(String cls, Function<String, String> modResolver) {
        if (cls.startsWith("[")) {
            return "jvm/arrays";
        }
        if (cls.startsWith("java.") || cls.startsWith("javax.")
                || cls.startsWith("sun.") || cls.startsWith("jdk.")) {
            return "jvm/stdlib";
        }
        String modId = modResolver.apply(cls);
        return modId != null ? modId : "other";
    }
}

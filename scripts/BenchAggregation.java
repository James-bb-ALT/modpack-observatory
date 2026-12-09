// BenchAggregation — micro-benchmark for core Aggregation throughput.
//
// NOT a game-overhead measurement: it times how fast the pure-Java
// aggregation path ingests spans/samples on this machine, so the M8
// overhead report can state the core's own cost honestly. Run via
// scripts/bench-overhead.py (compiles into core/build/bench-classes).
//
// Usage: java -cp <core-classes>:<bench-classes> BenchAggregation <spans> <repeats>
// Prints one JSON object per repeat: {"spans": N, "seconds": x, "spans_per_s": y}
package dev.observatory.core;

public final class BenchAggregation {
    private BenchAggregation() {}

    public static void main(String[] args) {
        int spans = args.length > 0 ? Integer.parseInt(args[0]) : 100_000;
        int repeats = args.length > 1 ? Integer.parseInt(args[1]) : 5;
        String[] mods = {"minecraft", "examplemod", "examplelib", "embeddium", "unknown"};
        String[] threads = {"Render thread", "Server thread", "Worker 1", "Worker 2"};
        String[] cats = {"render", "tick", "worldgen", "io"};
        for (int r = 0; r < repeats; r++) {
            Aggregation agg = new Aggregation();
            long t0 = System.nanoTime();
            for (int i = 0; i < spans; i++) {
                String mod = mods[i % mods.length];
                String th = threads[i % threads.length];
                String cat = cats[i % cats.length];
                if ((i & 1) == 0) {
                    agg.addSpan(mod, th, cat, 16_000_000L, 4_000_000L);
                } else {
                    agg.addSample(mod, th, cat, 12_000_000L);
                }
            }
            // Force the snapshot path too (what report/dashboard consume).
            agg.byMod();
            agg.byThread();
            agg.byCategory();
            double seconds = (System.nanoTime() - t0) / 1e9;
            System.out.printf("{\"repeat\": %d, \"spans\": %d, \"seconds\": %.3f, "
                    + "\"spans_per_s\": %.0f, \"total_self_ms\": %.1f}%n",
                    r, spans, seconds, spans / seconds,
                    agg.totalSelfNs() / 1_000_000.0);
        }
    }
}

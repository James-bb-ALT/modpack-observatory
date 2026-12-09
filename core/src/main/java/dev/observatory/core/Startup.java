package dev.observatory.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Startup / loading phase model (prompt §4.8).
 *
 * Phases run from process start when the watchdog/agent is available.
 * The mod alone cannot observe anything before its own entrypoint: such
 * phases are recorded as {@link PhaseStatus#UNOBSERVED} with start/end
 * -1, never invented. Cold vs warm start is an explicit flag (caches
 * and IO differ); a warm start is never compared against a cold one
 * without that flag in the comparison output.
 *
 * Times are monotonic nanoseconds relative to process start (nanoTime
 * domain), never wall clock. Gaps between phases are explicit in the
 * waterfall — an unaccounted gap is shown, not hidden.
 */
public final class Startup {
    private Startup() {}

    public enum PhaseKind {
        MOD_DISCOVERY, DEPENDENCY_RESOLUTION, CLASS_LOADING, MIXINS_TRANSFORMERS,
        REGISTRY_INIT, COMMON_SETUP, CLIENT_SETUP, SERVER_SETUP,
        RESOURCE_PACKS, DATAPACKS, RECIPES_TAGS, MODELS_TEXTURES,
        SHADER_COMPILE, MENU_READY, WORLD_CREATE, WORLD_LOAD,
        FIRST_PLAYABLE_FRAME, FIRST_STABLE_INTERVAL
    }

    public enum PhaseStatus { MEASURED, UNOBSERVED, ERROR, SKIPPED }

    /** One phase. startNs/endNs are ns since process start; -1 when UNOBSERVED. */
    public record Phase(PhaseKind kind, long startNs, long endNs, String modId,
                        PhaseStatus status, List<String> warnings, String error) {
        public Phase {
            if (status == PhaseStatus.MEASURED || status == PhaseStatus.ERROR) {
                if (startNs < 0 || endNs < startNs)
                    throw new IllegalArgumentException("measured phase needs 0 <= startNs <= endNs");
            }
            if (modId != null && modId.isBlank()) throw new IllegalArgumentException("modId must not be blank");
            warnings = warnings == null ? List.of() : List.copyOf(warnings);
        }

        public long durationNs() {
            return status == PhaseStatus.MEASURED || status == PhaseStatus.ERROR ? endNs - startNs : -1;
        }

        public double durationMs() { return durationNs() < 0 ? -1 : durationNs() / 1_000_000.0; }
    }

    public record Gap(long startNs, long endNs) {
        public long durationNs() { return endNs - startNs; }
        public double durationMs() { return durationNs() / 1_000_000.0; }
    }

    public record PhaseDelta(PhaseKind kind, Double baselineMs, Double candidateMs,
                             Double deltaMs, Double ratio, boolean coldVsWarmMismatch) {}

    public enum StartKind { COLD, WARM }

    /** Ordered, validated timeline of one startup. */
    public static final class Timeline {
        private final List<Phase> phases = new ArrayList<>();
        private final StartKind startKind;
        private final long processStartNs;

        public Timeline(StartKind startKind, long processStartNs) {
            this.startKind = startKind;
            this.processStartNs = processStartNs;
        }

        public StartKind startKind() { return startKind; }

        /** Adds a phase; measured phases must not start before the previous measured phase ended. */
        public void add(Phase p) {
            for (Phase prev : phases) {
                if (prev.status() == PhaseStatus.MEASURED && p.status() == PhaseStatus.MEASURED
                        && p.startNs() < prev.endNs()) {
                    throw new IllegalArgumentException("phase " + p.kind() + " starts before " + prev.kind() + " ends");
                }
            }
            phases.add(p);
        }

        public List<Phase> phases() { return Collections.unmodifiableList(phases); }

        /** Total measured span, from first measured start to last measured end; -1 if nothing measured. */
        public long totalDurationNs() {
            long first = -1, last = -1;
            for (Phase p : phases) {
                if (p.status() == PhaseStatus.MEASURED || p.status() == PhaseStatus.ERROR) {
                    if (first < 0) first = p.startNs();
                    last = Math.max(last, p.endNs());
                }
            }
            return first < 0 ? -1 : last - first;
        }

        /** Gaps between consecutive measured phases (unaccounted time, shown explicitly). */
        public List<Gap> gaps() {
            List<Gap> out = new ArrayList<>();
            Long prevEnd = null;
            for (Phase p : phases) {
                if (p.status() != PhaseStatus.MEASURED && p.status() != PhaseStatus.ERROR) continue;
                if (prevEnd != null && p.startNs() > prevEnd) out.add(new Gap(prevEnd, p.startNs()));
                prevEnd = p.endNs();
            }
            return out;
        }

        public List<Phase> unobserved() {
            List<Phase> out = new ArrayList<>();
            for (Phase p : phases) if (p.status() == PhaseStatus.UNOBSERVED) out.add(p);
            return out;
        }

        public List<Phase> errors() {
            List<Phase> out = new ArrayList<>();
            for (Phase p : phases) if (p.status() == PhaseStatus.ERROR) out.add(p);
            return out;
        }

        /** Human-readable waterfall: phases in order with durations, gaps and unobserved markers. */
        public String waterfallText() {
            StringBuilder sb = new StringBuilder();
            sb.append("startup ").append(startKind).append(" total=")
                    .append(totalDurationNs() < 0 ? "unmeasured" : String.format("%.1f ms", totalDurationNs() / 1_000_000.0))
                    .append('\n');
            long prevEnd = -1;
            for (Phase p : phases) {
                if ((p.status() == PhaseStatus.MEASURED || p.status() == PhaseStatus.ERROR) && prevEnd >= 0
                        && p.startNs() > prevEnd) {
                    sb.append(String.format("  gap %.1f ms (unaccounted)%n", (p.startNs() - prevEnd) / 1_000_000.0));
                }
                if (p.status() == PhaseStatus.UNOBSERVED) {
                    sb.append("  ").append(p.kind()).append(": unobserved (before mod entrypoint)\n");
                } else if (p.status() == PhaseStatus.SKIPPED) {
                    sb.append("  ").append(p.kind()).append(": skipped\n");
                } else {
                    sb.append(String.format("  %8.1f ms  %-22s %s%s%n",
                            p.durationMs(), p.kind(),
                            p.modId() == null ? "" : "mod=" + p.modId() + " ",
                            p.status() == PhaseStatus.ERROR ? "ERROR: " + p.error() : ""));
                    prevEnd = p.endNs();
                }
                if (!p.warnings().isEmpty()) sb.append("    warnings: ").append(p.warnings()).append('\n');
            }
            return sb.toString();
        }

        /**
         * Compare against a baseline timeline, per phase. Cold vs warm
         * mismatch is flagged on every delta (the comparison is not
         * valid across start kinds) but the numbers are still reported.
         */
        public List<PhaseDelta> compare(Timeline baseline) {
            List<PhaseDelta> out = new ArrayList<>();
            boolean mismatch = this.startKind != baseline.startKind;
            for (Phase p : phases) {
                Double base = null, cand = null;
                for (Phase b : baseline.phases) {
                    if (b.kind() == p.kind() && (b.status() == PhaseStatus.MEASURED || b.status() == PhaseStatus.ERROR)) {
                        base = b.durationMs();
                    }
                }
                if (p.status() == PhaseStatus.MEASURED || p.status() == PhaseStatus.ERROR) cand = p.durationMs();
                Double delta = (base != null && cand != null) ? cand - base : null;
                Double ratio = (base != null && cand != null && base > 0) ? cand / base : null;
                out.add(new PhaseDelta(p.kind(), base, cand, delta, ratio, mismatch));
            }
            return out;
        }
    }
}

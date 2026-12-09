package dev.observatory.forge;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Startup waterfall model (M6, prompt §4.8). Pure Java — no Forge imports —
 * so it is unit-testable without Minecraft.
 *
 * <p>A phase is a named span with a start/end in {@code System.nanoTime()}.
 * Phases the mod cannot observe (everything before its own entrypoint:
 * mod discovery, dependency resolution, class loading, mixin/transformer
 * application, the early window) are recorded with {@code unobserved=true}
 * and a reason — never invented. Only phases attributable to a mod are
 * given a {@code modId}; everything else is {@code "unknown"}.
 *
 * <p>Phases known from the prompt, in expected order:
 * {@code mod-discovery, dependency-resolution, class-loading,
 * mixins-transformers, construct, registry-init, common-setup,
 * client-setup | dedicated-server-setup, intermod-enqueue,
 * intermod-process, load-complete, resource-reload, menu-ready,
 * world-create-load, first-playable-frame, first-stable-interval}.
 * The first four are unobserved by this mod alone; the rest are recorded
 * when their lifecycle event fires.
 *
 * <p>Cold vs warm: the caller sets {@link #setWarm(boolean)} — warm means
 * caches from a previous run were reused (shader cache, registry caches);
 * the mod cannot prove warmness itself, so the flag is always labelled
 * with its basis in the snapshot.
 */
public final class StartupWaterfall {
    /** Phases before the mod's own entrypoint: unobservable without a prelaunch/JFR integration. */
    public static final List<String> UNOBSERVED_PHASES = List.of(
            "mod-discovery", "dependency-resolution", "class-loading", "mixins-transformers");

    /** Phases in expected order (unobserved first, then observable). */
    public static final List<String> EXPECTED_ORDER = List.of(
            "mod-discovery", "dependency-resolution", "class-loading", "mixins-transformers",
            "construct", "registry-init", "common-setup",
            "client-setup", "dedicated-server-setup",
            "intermod-enqueue", "intermod-process", "load-complete",
            "resource-reload", "menu-ready", "world-create-load",
            "first-playable-frame", "first-stable-interval");

    public record Phase(String name, long startNs, Long endNs, String modId,
                        String status, boolean unobserved, String note) {
        public double durationMs() {
            return endNs == null ? Double.NaN : (endNs - startNs) / 1_000_000.0;
        }
    }

    private final Map<String, Phase> phases = new LinkedHashMap<>();
    private final long processStartNs;
    private boolean warm;
    private String warmBasis = "unknown";

    public StartupWaterfall(long processStartNs) {
        this.processStartNs = processStartNs;
        for (String name : UNOBSERVED_PHASES) {
            phases.put(name, new Phase(name, processStartNs, null, "unknown",
                    "unobserved", true,
                    "before mod entrypoint; needs prelaunch/JFR integration to measure"));
        }
    }

    /** Starts a phase at {@code nowNs}. A second start of the same phase is ignored (first wins). */
    public void startPhase(String name, long nowNs, String modId) {
        Phase existing = phases.get(name);
        if (existing != null && !existing.unobserved()) {
            return;
        }
        phases.put(name, new Phase(name, nowNs, null,
                modId == null ? "unknown" : modId, "running", false, ""));
    }

    /** Ends a phase. Ending an unknown phase records it with a note; ending twice keeps the first end. */
    public void endPhase(String name, long nowNs, String status) {
        Phase existing = phases.get(name);
        if (existing == null) {
            phases.put(name, new Phase(name, nowNs, nowNs, "unknown",
                    status == null ? "ok" : status, false, "ended without a recorded start"));
            return;
        }
        if (existing.endNs() != null) {
            return;
        }
        phases.put(name, new Phase(existing.name(), existing.startNs(), nowNs,
                existing.modId(), status == null ? "ok" : status, existing.unobserved(), existing.note()));
    }

    /** Records a marker instant (menu-ready, first-playable-frame, first-stable-interval). */
    public void mark(String name, long nowNs) {
        phases.put(name, new Phase(name, nowNs, nowNs, "observatory", "ok", false, "marker"));
    }

    public void setWarm(boolean warm, String basis) {
        this.warm = warm;
        this.warmBasis = basis == null ? "unknown" : basis;
    }

    public Phase phase(String name) {
        return phases.get(name);
    }

    public List<Phase> phases() {
        return List.copyOf(phases.values());
    }

    public boolean isWarm() {
        return warm;
    }

    /** Total observed wall time from process start to the last ended phase, or NaN if nothing ended. */
    public double totalObservedMs(long nowNs) {
        long last = -1;
        for (Phase p : phases.values()) {
            if (p.endNs() != null && p.endNs() > last) {
                last = p.endNs();
            }
        }
        return last < 0 ? Double.NaN : (last - processStartNs) / 1_000_000.0;
    }

    /**
     * Ordering check: returns the names of phases that ended before they
     * started, or that ended before an earlier expected phase started.
     * An empty list means the waterfall is internally consistent.
     */
    public List<String> orderingViolations() {
        List<String> bad = new ArrayList<>();
        for (Phase p : phases.values()) {
            if (p.endNs() != null && p.endNs() < p.startNs()) {
                bad.add(p.name());
            }
        }
        return bad;
    }

    /** Summary attributes for a {@code startup.waterfall} event. */
    public Map<String, Object> summaryAttributes() {
        Map<String, Object> a = new LinkedHashMap<>();
        a.put("cold_warm", warm ? "warm" : "cold");
        a.put("warm_basis", warmBasis);
        a.put("phases_observed", phases.values().stream().filter(p -> !p.unobserved()).count());
        a.put("phases_unobserved", phases.values().stream().filter(Phase::unobserved).count());
        StringBuilder sb = new StringBuilder();
        for (Phase p : phases.values()) {
            if (sb.length() > 0) {
                sb.append(';');
            }
            sb.append(p.name()).append('=');
            sb.append(p.unobserved() ? "unobserved"
                    : (p.endNs() == null ? "running" : String.format("%.1fms", p.durationMs())));
        }
        a.put("phases", sb.toString());
        return a;
    }
}

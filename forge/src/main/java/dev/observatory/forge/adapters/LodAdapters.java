package dev.observatory.forge.adapters;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import dev.observatory.forge.ModAttribution;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * Registry of LOD / custom-generator adapters (M4, prompt §4.6).
 *
 * <p>Probed once at common setup; each adapter fails soft — an exception
 * in one adapter's probe or poll disables that adapter and is logged,
 * never propagated to the game. Adapters can be disabled individually
 * via config ({@code lodDisabledAdapters}, comma-separated mod ids).
 */
public final class LodAdapters {
    private static final Logger LOGGER = LogManager.getLogger();

    private final List<LodAdapter> adapters = List.of(
            new DistantHorizonsAdapter(),
            new DhTurboAdapter(),
            new BranchedAdapter(),
            new SuperChunkAdapter(),
            new C2meAdapter());

    private final Map<String, LodAdapter.AdapterStatus> statuses = new LinkedHashMap<>();
    private final Map<String, Boolean> enabled = new LinkedHashMap<>();

    /** Probes every adapter against the live mod index. Never throws. */
    public void probeAll(ModAttribution modIndex, String disabledCsv) {
        List<String> disabled = new ArrayList<>();
        if (disabledCsv != null && !disabledCsv.isBlank()) {
            for (String s : disabledCsv.split(",")) {
                disabled.add(s.strip());
            }
        }
        for (LodAdapter adapter : adapters) {
            String key = adapter.modId() == null ? adapter.displayName() : adapter.modId();
            try {
                LodAdapter.AdapterStatus status = adapter.probe(modIndex);
                statuses.put(key, status);
                boolean on = adapter.modId() == null || !disabled.contains(adapter.modId());
                enabled.put(key, on);
                LOGGER.info("[observatory] LOD adapter {}: {} — {} (enabled={})",
                        key, status.support(), status.reason(), on);
            } catch (RuntimeException e) {
                statuses.put(key, new LodAdapter.AdapterStatus(
                        LodAdapter.Support.UNTESTED, "probe failed: " + e.getMessage()));
                enabled.put(key, false);
                LOGGER.warn("[observatory] LOD adapter {} probe failed; disabled", key, e);
            }
        }
    }

    /** One poll of every enabled adapter. Never throws. */
    public List<LodAdapter.LodSnapshot> pollAll() {
        List<LodAdapter.LodSnapshot> out = new ArrayList<>();
        for (LodAdapter adapter : adapters) {
            String key = adapter.modId() == null ? adapter.displayName() : adapter.modId();
            if (!enabled.getOrDefault(key, false)) {
                continue;
            }
            try {
                out.add(adapter.poll());
            } catch (RuntimeException e) {
                LOGGER.warn("[observatory] LOD adapter {} poll failed; disabling it", key, e);
                enabled.put(key, false);
            }
        }
        return out;
    }

    /** Sum of all non-null backlogs, or null when no adapter measures a backlog. */
    public Long totalBacklog() {
        Long total = null;
        for (LodAdapter.LodSnapshot s : pollAll()) {
            if (s.backlog() != null) {
                total = total == null ? s.backlog() : total + s.backlog();
            }
        }
        return total;
    }

    public Map<String, LodAdapter.AdapterStatus> statuses() {
        return Map.copyOf(statuses);
    }

    /** One-line status for the HUD / commands, e.g. "distanthorizons=partial, superchunk=unsupported". */
    public String statusLine() {
        if (statuses.isEmpty()) {
            return "not probed";
        }
        List<String> parts = new ArrayList<>();
        for (Map.Entry<String, LodAdapter.AdapterStatus> e : statuses.entrySet()) {
            parts.add(e.getKey() + "=" + e.getValue().support().name().toLowerCase());
        }
        return String.join(", ", parts);
    }
}

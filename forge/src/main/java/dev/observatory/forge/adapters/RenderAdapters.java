package dev.observatory.forge.adapters;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import dev.observatory.forge.ModAttribution;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * Registry of render-pipeline adapters (M5, prompt §4.2). Mirrors
 * {@link LodAdapters}: probed once at common setup, each adapter fails
 * soft, individually disableable via config
 * ({@code renderDisabledAdapters}, comma-separated mod ids).
 *
 * <p>Active-renderer detection: Embeddium wins over Oculus wins over
 * vanilla when several are present (a pack can run both; the chunk
 * renderer is the distinguishing fact for phase attribution). The result
 * is recorded as a capability event, never silently assumed.
 */
public final class RenderAdapters {
    private static final Logger LOGGER = LogManager.getLogger();

    private final List<RenderAdapter> adapters = List.of(
            new EmbeddiumAdapter(),
            new OculusAdapter());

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
        for (RenderAdapter adapter : adapters) {
            String key = adapter.modId();
            try {
                LodAdapter.AdapterStatus status = adapter.probe(modIndex);
                statuses.put(key, status);
                boolean on = !disabled.contains(key);
                enabled.put(key, on);
                LOGGER.info("[observatory] Render adapter {}: {} — {} (enabled={})",
                        key, status.support(), status.reason(), on);
            } catch (RuntimeException e) {
                statuses.put(key, new LodAdapter.AdapterStatus(
                        LodAdapter.Support.UNTESTED, "probe failed: " + e.getMessage()));
                enabled.put(key, false);
                LOGGER.warn("[observatory] Render adapter {} probe failed; disabled", key, e);
            }
        }
    }

    /** The active renderer: embeddium > oculus > vanilla (by detection, not assumption). */
    public String activeRenderer() {
        if (statuses.getOrDefault("embeddium", new LodAdapter.AdapterStatus(LodAdapter.Support.UNSUPPORTED, "")).support()
                == LodAdapter.Support.PARTIAL) {
            return "embeddium";
        }
        if (statuses.getOrDefault("oculus", new LodAdapter.AdapterStatus(LodAdapter.Support.UNSUPPORTED, "")).support()
                == LodAdapter.Support.PARTIAL) {
            return "oculus";
        }
        return "vanilla";
    }

    /** One poll of every enabled adapter. Never throws. */
    public List<RenderAdapter.RenderSnapshot> pollAll() {
        List<RenderAdapter.RenderSnapshot> out = new ArrayList<>();
        for (RenderAdapter adapter : adapters) {
            if (!enabled.getOrDefault(adapter.modId(), false)) {
                continue;
            }
            try {
                out.add(adapter.poll());
            } catch (RuntimeException e) {
                LOGGER.warn("[observatory] Render adapter {} poll failed; disabling it", adapter.modId(), e);
                enabled.put(adapter.modId(), false);
            }
        }
        return out;
    }

    public Map<String, LodAdapter.AdapterStatus> statuses() {
        return Map.copyOf(statuses);
    }

    /** One-line status for the HUD / commands, e.g. "embeddium=unsupported, oculus=partial". */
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

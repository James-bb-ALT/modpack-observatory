package dev.observatory.core;

import java.util.Locale;

/**
 * Measurement kinds (prompt §0.2, §5.2). Absence of data is never zero:
 * every metric in M5 carries one of these, and callers must surface the
 * label instead of substituting 0.
 *
 * <ul>
 *   <li>MEASURED — directly observed (MXBean read, timer query result).</li>
 *   <li>SAMPLED — observed at a sampling rate; the value is one sample, not a total.</li>
 *   <li>ESTIMATED — derived by a documented formula (e.g. GL estimated bytes); never "real VRAM".</li>
 *   <li>NOT_MEASURED — the collector exists but produced no value in this window.</li>
 *   <li>NOT_AVAILABLE — the underlying source does not exist on this platform/configuration.</li>
 *   <li>UNSUPPORTED — the metric cannot be collected with this adapter/version.</li>
 *   <li>DISABLED — collection was turned off by configuration.</li>
 * </ul>
 */
public enum MeasurementKind {
    MEASURED("measured"),
    SAMPLED("sampled"),
    ESTIMATED("estimated"),
    NOT_MEASURED("not measured"),
    NOT_AVAILABLE("not available"),
    UNSUPPORTED("unsupported"),
    DISABLED("disabled");

    private final String label;

    MeasurementKind(String label) { this.label = label; }

    public String label() { return label; }

    public static MeasurementKind fromLabel(String label) {
        if (label == null) return NOT_MEASURED;
        String norm = label.trim().toLowerCase(Locale.ROOT).replace(' ', '-').replace('_', '-');
        for (MeasurementKind k : values()) {
            if (k.label.equals(norm) || k.name().toLowerCase(Locale.ROOT).equals(norm)) return k;
        }
        return NOT_MEASURED;
    }
}

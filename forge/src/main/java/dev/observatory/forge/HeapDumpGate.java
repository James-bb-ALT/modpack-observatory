package dev.observatory.forge;

/**
 * Preflight gate for manual heap dumps (M5, prompt §4.4).
 *
 * <p>A heap dump is never automatic and never free: it pauses the JVM,
 * writes a file roughly the size of the live heap, and the raw
 * {@code .hprof} is <b>not reliably anonymisable</b> (it can contain
 * player names, chat, coordinates, tokens in strings). So dumping requires
 * all of: explicit opt-in config ({@code heapDumpOptIn}, default off),
 * operator permission (enforced by the command), enough free disk for the
 * dump plus a safety margin, a quota on dump size, and a cooldown since
 * the last dump. This class is the pure decision logic; the command does
 * the I/O. Every denial names its reason.
 */
public final class HeapDumpGate {
    /** Safety margin: free disk must exceed the dump estimate by this factor. */
    public static final double FREE_SPACE_FACTOR = 1.5;

    public enum Decision {
        ALLOW,
        DENY_OPT_IN_OFF,
        DENY_COOLDOWN,
        DENY_DISK_SPACE,
        DENY_QUOTA
    }

    public record Verdict(Decision decision, String reason, long estimatedBytes, long freeBytes) {
        public boolean allowed() {
            return decision == Decision.ALLOW;
        }
    }

    private HeapDumpGate() {
    }

    /**
     * @param optIn          {@code heapDumpOptIn} config value
     * @param heapMaxBytes   JVM heap max (the dump is bounded by live heap, estimated at heap max)
     * @param quotaBytes     configured max dump size (0 = no quota check beyond disk space)
     * @param freeDiskBytes  usable space on the target volume
     * @param nowMs          current wall time
     * @param lastDumpMs     wall time of the last dump, or -1 if none
     * @param cooldownMs     minimum time between dumps
     */
    public static Verdict check(boolean optIn, long heapMaxBytes, long quotaBytes,
            long freeDiskBytes, long nowMs, long lastDumpMs, long cooldownMs) {
        if (!optIn) {
            return new Verdict(Decision.DENY_OPT_IN_OFF,
                    "heap dumps are opt-in: set heapDumpOptIn=true in observatory-server.toml first",
                    heapMaxBytes, freeDiskBytes);
        }
        if (lastDumpMs >= 0 && nowMs - lastDumpMs < cooldownMs) {
            return new Verdict(Decision.DENY_COOLDOWN,
                    "heap dump cooldown: last dump was " + (nowMs - lastDumpMs) / 1000
                            + "s ago, cooldown is " + cooldownMs / 1000 + "s",
                    heapMaxBytes, freeDiskBytes);
        }
        if (quotaBytes > 0 && heapMaxBytes > quotaBytes) {
            return new Verdict(Decision.DENY_QUOTA,
                    "estimated dump " + heapMaxBytes / (1024 * 1024)
                            + " MB exceeds quota " + quotaBytes / (1024 * 1024) + " MB",
                    heapMaxBytes, freeDiskBytes);
        }
        long required = (long) (heapMaxBytes * FREE_SPACE_FACTOR);
        if (freeDiskBytes < required) {
            return new Verdict(Decision.DENY_DISK_SPACE,
                    "need " + required / (1024 * 1024) + " MB free disk (dump estimate x1.5), have "
                            + freeDiskBytes / (1024 * 1024) + " MB",
                    heapMaxBytes, freeDiskBytes);
        }
        return new Verdict(Decision.ALLOW, "preflight passed", heapMaxBytes, freeDiskBytes);
    }
}

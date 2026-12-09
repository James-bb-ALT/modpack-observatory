package dev.observatory.core;

import java.util.Objects;

/**
 * Collection profiles (prompt §6). Safe default is {@link Profile#PASSIVE}.
 * Budgets are validated; invalid values throw IllegalArgumentException.
 */
public final class Config {
    public enum Profile {
        OFF(0, 0, 0, 0, 0, 0),
        PASSIVE(64, 2048, 1, 5, 0, 1000),
        STANDARD(128, 2048, 10, 5, 1, 1000),
        INVESTIGATION(256, 2048, 50, 5, 10, 1000),
        DEEP_TRACE(512, 4096, 100, 5, 100, 300);

        public final int memoryBudgetMiB;
        public final int diskBudgetMiB;
        public final int cpuSampleRateHz;
        public final int hudRefreshHz;
        public final int heapSampleRateHz;
        public final int sessionMaxSeconds;

        Profile(int mem, int disk, int cpuHz, int hudHz, int heapHz, int maxSec) {
            this.memoryBudgetMiB = mem; this.diskBudgetMiB = disk;
            this.cpuSampleRateHz = cpuHz; this.hudRefreshHz = hudHz;
            this.heapSampleRateHz = heapHz; this.sessionMaxSeconds = maxSec;
        }
    }

    public final Profile profile;
    public final int memoryBudgetMiB;
    public final int diskBudgetMiB;
    public final int cpuSampleRateHz;
    public final int hudRefreshHz;
    public final int maxSessionSeconds;
    public final boolean redactionEnabled;
    public final int ringBufferCapacity;

    private Config(Builder b) {
        this.profile = b.profile;
        this.memoryBudgetMiB = b.memoryBudgetMiB;
        this.diskBudgetMiB = b.diskBudgetMiB;
        this.cpuSampleRateHz = b.cpuSampleRateHz;
        this.hudRefreshHz = b.hudRefreshHz;
        this.maxSessionSeconds = b.maxSessionSeconds;
        this.redactionEnabled = b.redactionEnabled;
        this.ringBufferCapacity = b.ringBufferCapacity;
        validate();
    }

    public void validate() {
        Objects.requireNonNull(profile, "profile");
        if (memoryBudgetMiB < 0) throw new IllegalArgumentException("memoryBudgetMiB must be >= 0");
        if (diskBudgetMiB < 0) throw new IllegalArgumentException("diskBudgetMiB must be >= 0");
        if (cpuSampleRateHz < 0) throw new IllegalArgumentException("cpuSampleRateHz must be >= 0");
        if (hudRefreshHz < 0 || hudRefreshHz > 60) throw new IllegalArgumentException("hudRefreshHz must be in [0,60]");
        if (hudRefreshHz == 0 && profile != Profile.OFF) throw new IllegalArgumentException("hudRefreshHz 0 is only allowed for the OFF profile");
        if (maxSessionSeconds < 0) throw new IllegalArgumentException("maxSessionSeconds must be >= 0");
        if (ringBufferCapacity <= 0) throw new IllegalArgumentException("ringBufferCapacity must be > 0");
        if (profile == Profile.OFF && (cpuSampleRateHz != 0 || memoryBudgetMiB != 0)) {
            throw new IllegalArgumentException("OFF profile must have zero collection budgets");
        }
    }

    public static Config defaults() { return forProfile(Profile.PASSIVE); }

    public static Config forProfile(Profile p) {
        return new Builder().profile(p)
                .memoryBudgetMiB(p.memoryBudgetMiB).diskBudgetMiB(p.diskBudgetMiB)
                .cpuSampleRateHz(p.cpuSampleRateHz).hudRefreshHz(p.hudRefreshHz)
                .maxSessionSeconds(p.sessionMaxSeconds).build();
    }

    public static Config parseProfile(String name) {
        if (name == null) throw new IllegalArgumentException("profile name must not be null");
        try {
            return forProfile(Profile.valueOf(name.trim().toUpperCase()));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("unknown profile: " + name + " (expected Off/Passive/Standard/Investigation/DeepTrace)");
        }
    }

    public static final class Builder {
        private Profile profile = Profile.PASSIVE;
        private int memoryBudgetMiB = Profile.PASSIVE.memoryBudgetMiB;
        private int diskBudgetMiB = Profile.PASSIVE.diskBudgetMiB;
        private int cpuSampleRateHz = Profile.PASSIVE.cpuSampleRateHz;
        private int hudRefreshHz = Profile.PASSIVE.hudRefreshHz;
        private int maxSessionSeconds = Profile.PASSIVE.sessionMaxSeconds;
        private boolean redactionEnabled = true;
        private int ringBufferCapacity = 8192;

        public Builder profile(Profile v) { profile = v; return this; }
        public Builder memoryBudgetMiB(int v) { memoryBudgetMiB = v; return this; }
        public Builder diskBudgetMiB(int v) { diskBudgetMiB = v; return this; }
        public Builder cpuSampleRateHz(int v) { cpuSampleRateHz = v; return this; }
        public Builder hudRefreshHz(int v) { hudRefreshHz = v; return this; }
        public Builder maxSessionSeconds(int v) { maxSessionSeconds = v; return this; }
        public Builder redactionEnabled(boolean v) { redactionEnabled = v; return this; }
        public Builder ringBufferCapacity(int v) { ringBufferCapacity = v; return this; }
        public Config build() { return new Config(this); }
    }
}

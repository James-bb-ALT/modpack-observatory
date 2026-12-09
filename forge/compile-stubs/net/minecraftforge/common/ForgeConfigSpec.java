// TEST-ONLY stub for offline compile-checks. This is NOT Forge.
// The real ForgeConfigSpec extends night-config's UnmodifiableConfigWrapper
// (not available on this VM); this minimal stub keeps only the Builder
// API the Observatory mod uses.
// VERIFIED (forge/README.md, M4): Builder.defineEnum, defineInRange(int),
// define(String, boolean) -> BooleanValue, define(String, String) ->
// ConfigValue<String>; there is NO ForgeConfigSpec.StringValue class.
// The real gate is ./gradlew :forge:build on Windows.
package net.minecraftforge.common;

import java.util.function.Predicate;
import net.minecraftforge.fml.config.IConfigSpec;

public class ForgeConfigSpec implements IConfigSpec<ForgeConfigSpec> {
    private ForgeConfigSpec() {
    }

    @Override
    public boolean isCorrecting() {
        return false;
    }

    @Override
    public boolean isLoaded() {
        return false;
    }

    public static class ConfigValue<T> {
        private T value;

        public ConfigValue(T defaultValue) {
            this.value = defaultValue;
        }

        public T get() {
            return value;
        }

        public void set(T value) {
            this.value = value;
        }
    }

    public static class BooleanValue extends ConfigValue<Boolean> {
        public BooleanValue(boolean defaultValue) {
            super(defaultValue);
        }
    }

    public static class IntValue extends ConfigValue<Integer> {
        public IntValue(int defaultValue) {
            super(defaultValue);
        }
    }

    public static class EnumValue<T extends Enum<T>> extends ConfigValue<T> {
        public EnumValue(T defaultValue) {
            super(defaultValue);
        }
    }

    public static class Builder {
        public Builder comment(String comment) {
            return this;
        }

        public Builder push(String path) {
            return this;
        }

        public Builder pop() {
            return this;
        }

        public BooleanValue define(String path, boolean defaultValue) {
            return new BooleanValue(defaultValue);
        }

        public ConfigValue<String> define(String path, String defaultValue) {
            return new ConfigValue<>(defaultValue);
        }

        public <T> ConfigValue<T> define(String path, T defaultValue, Predicate<Object> validator) {
            return new ConfigValue<>(defaultValue);
        }

        public IntValue defineInRange(String path, int defaultValue, int min, int max) {
            return new IntValue(defaultValue);
        }

        public <V extends Enum<V>> EnumValue<V> defineEnum(String path, V defaultValue) {
            return new EnumValue<>(defaultValue);
        }

        public ForgeConfigSpec build() {
            return new ForgeConfigSpec();
        }
    }
}

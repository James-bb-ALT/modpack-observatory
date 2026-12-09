package dev.observatory.forge;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Mixin / transformer index (M6, prompt §4.9). Pure Java.
 *
 * <p>Index-only: one record per mixin config file declared by a mod
 * (via its {@code mods.toml} {@code [[mixins]]} entries and via
 * {@code *.mixins.json} files found inside the mod jar). Each record
 * holds the config file name, package, refmap, side and the declared
 * mixin class names. No Mixin class is ever loaded, and no mixin
 * bytecode is read — there is no verified ASM API on this VM — so
 * <b>injection-level detail (target class/method, {@code @Inject} /
 * {@code @Redirect} / {@code @Overwrite} points, priorities) is
 * {@code unsupported}</b>, with the exact verification step recorded
 * in {@code forge/README.md}. Overlap is therefore detected only at
 * the levels the index can see:
 * <ul>
 *   <li>{@code DUPLICATE_MIXIN_CLASS} — the same mixin class declared
 *       in two or more configs (indicator of investigation, never a
 *       confirmed conflict).</li>
 *   <li>{@code DUPLICATE_CONFIG} — the same config file declared by
 *       two or more mods.</li>
 * </ul>
 * Two mixins targeting the same method cannot be seen from this index,
 * and this class never claims otherwise.
 */
public final class MixinIndex {
    public static final boolean TARGET_OVERLAP_SUPPORTED = false;

    public record MixinConfig(String modId, String configFile, String pkg,
                              String refmap, String side,
                              List<String> mixinClasses,
                              List<String> clientMixins,
                              List<String> serverMixins) {
    }

    public record Overlap(String kind, String subject, List<String> configs,
                          String note) {
    }

    private final Map<String, MixinConfig> byConfigFile = new LinkedHashMap<>();
    private final List<String> skipped = new ArrayList<>();

    /** Adds one config. A second config with the same file name is kept under a suffixed key. */
    public synchronized void addConfig(MixinConfig config) {
        String key = config.configFile();
        if (byConfigFile.containsKey(key)) {
            key = key + "#" + config.modId();
        }
        byConfigFile.put(key, config);
    }

    public synchronized void noteSkipped(String modId, String reason) {
        skipped.add(modId + ": " + reason);
    }

    public synchronized List<MixinConfig> configs() {
        return List.copyOf(byConfigFile.values());
    }

    public synchronized List<MixinConfig> configsForMod(String modId) {
        List<MixinConfig> out = new ArrayList<>();
        for (MixinConfig c : byConfigFile.values()) {
            if (c.modId().equals(modId)) {
                out.add(c);
            }
        }
        return out;
    }

    public synchronized int totalMixinClasses() {
        int n = 0;
        for (MixinConfig c : byConfigFile.values()) {
            n += c.mixinClasses().size() + c.clientMixins().size() + c.serverMixins().size();
        }
        return n;
    }

    public synchronized List<String> skipped() {
        return List.copyOf(skipped);
    }

    /** Overlap detection at config level only (see class header). Never confirms a conflict. */
    public synchronized List<Overlap> overlaps() {
        List<Overlap> out = new ArrayList<>();
        Map<String, List<String>> byMixinClass = new LinkedHashMap<>();
        Map<String, List<String>> byConfigFileName = new LinkedHashMap<>();
        for (MixinConfig c : byConfigFile.values()) {
            byConfigFileName.computeIfAbsent(c.configFile(), k -> new ArrayList<>()).add(c.modId());
            List<String> all = new ArrayList<>(c.mixinClasses());
            all.addAll(c.clientMixins());
            all.addAll(c.serverMixins());
            for (String m : all) {
                byMixinClass.computeIfAbsent(m, k -> new ArrayList<>())
                        .add(c.modId() + ":" + c.configFile());
            }
        }
        for (Map.Entry<String, List<String>> e : byMixinClass.entrySet()) {
            if (e.getValue().size() > 1) {
                out.add(new Overlap("DUPLICATE_MIXIN_CLASS", e.getKey(), e.getValue(),
                        "same mixin class declared in 2+ configs — investigate, not a confirmed conflict"));
            }
        }
        for (Map.Entry<String, List<String>> e : byConfigFileName.entrySet()) {
            if (e.getValue().size() > 1) {
                out.add(new Overlap("DUPLICATE_CONFIG", e.getKey(), e.getValue(),
                        "same config file declared by 2+ mods — investigate, not a confirmed conflict"));
            }
        }
        return out;
    }

    public synchronized Map<String, Object> summaryAttributes() {
        Map<String, Object> a = new LinkedHashMap<>();
        a.put("mixin.configs", byConfigFile.size());
        a.put("mixin.classes", totalMixinClasses());
        a.put("mixin.overlaps", overlaps().size());
        a.put("mixin.target_overlap_supported", TARGET_OVERLAP_SUPPORTED);
        a.put("mixin.skipped", skipped.size());
        return a;
    }
}

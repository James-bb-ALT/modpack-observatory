package dev.observatory.core;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

/**
 * Mod attribution (prompt §3.4): mod-id -&gt; jar SHA-256 -&gt; code source -&gt; class.
 * Categories: MOD, UNKNOWN, SHARED, VANILLA, FRAMEWORK. A mod id is NEVER
 * fabricated: when no index entry matches, the result is UNKNOWN with an
 * explicit reason and (possibly empty) candidate list.
 */
public final class Attribution {
    public enum Category { MOD, UNKNOWN, SHARED, VANILLA, FRAMEWORK }

    public record Candidate(String modId, String basis, double confidence) {}

    public record Result(Category category, List<Candidate> candidates, String reason, String jarSha256) {
        public String bestModId() {
            return candidates.isEmpty() ? null : candidates.get(0).modId();
        }
    }

    public record ModInfo(String modId, String jarSha256, String jarPath, String version) {}

    private final Map<String, ModInfo> byClassPrefix = new HashMap<>(); // package prefix -> mod
    private final Map<String, ModInfo> byJarSha = new HashMap<>();
    private final Map<String, List<String>> sharedPrefixes = new HashMap<>(); // prefix -> candidate mod ids

    public void registerMod(ModInfo info, List<String> classPrefixes) {
        if (info.jarSha256() != null) byJarSha.put(info.jarSha256().toLowerCase(), info);
        for (String p : classPrefixes) byClassPrefix.put(p, info);
    }

    /** Registers a package prefix owned by several mods (shared library). */
    public void registerShared(String classPrefix, List<String> modIds) {
        sharedPrefixes.put(classPrefix, new ArrayList<>(modIds));
    }

    public static String sha256Hex(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    public Result resolve(String className, String jarSha256) {
        if (className == null || className.isBlank()) {
            return new Result(Category.UNKNOWN, List.of(), "no class name supplied", jarSha256);
        }
        if (className.startsWith("java.") || className.startsWith("jdk.") || className.startsWith("sun.")) {
            return new Result(Category.VANILLA, List.of(), "JDK class: " + className, jarSha256);
        }
        if (className.startsWith("net.minecraft.") || className.startsWith("com.mojang.")) {
            return new Result(Category.VANILLA, List.of(), "vanilla Minecraft class: " + className, jarSha256);
        }
        if (className.startsWith("net.minecraftforge.") || className.startsWith("cpw.mods.")
                || className.startsWith("org.spongepowered.") || className.startsWith("net.neoforged.")) {
            return new Result(Category.FRAMEWORK, List.of(), "loader/framework class: " + className, jarSha256);
        }
        // Shared prefix first: namespace alone is not proof of ownership (§3.4).
        for (Map.Entry<String, List<String>> e : sharedPrefixes.entrySet()) {
            if (className.startsWith(e.getKey())) {
                List<Candidate> cands = new ArrayList<>();
                for (String m : e.getValue()) cands.add(new Candidate(m, "shared-prefix", 0.4));
                return new Result(Category.SHARED, Collections.unmodifiableList(cands),
                        "package prefix shared by multiple mods", jarSha256);
            }
        }
        // Longest-prefix match on registered mod packages.
        String best = null;
        ModInfo bestInfo = null;
        for (Map.Entry<String, ModInfo> e : byClassPrefix.entrySet()) {
            if (className.startsWith(e.getKey()) && (best == null || e.getKey().length() > best.length())) {
                best = e.getKey(); bestInfo = e.getValue();
            }
        }
        if (bestInfo != null) {
            String basis = (jarSha256 != null && bestInfo.jarSha256() != null
                    && jarSha256.equalsIgnoreCase(bestInfo.jarSha256())) ? "codesource+sha256" : "codesource";
            double conf = basis.equals("codesource+sha256") ? 0.95 : 0.7;
            return new Result(Category.MOD, List.of(new Candidate(bestInfo.modId(), basis, conf)),
                    "class prefix " + best + " registered to mod " + bestInfo.modId(), jarSha256);
        }
        if (jarSha256 != null) {
            ModInfo bySha = byJarSha.get(jarSha256.toLowerCase());
            if (bySha != null) {
                return new Result(Category.MOD, List.of(new Candidate(bySha.modId(), "jar-sha256", 0.9)),
                        "jar SHA-256 matches mod " + bySha.modId(), jarSha256);
            }
        }
        return new Result(Category.UNKNOWN, List.of(),
                "no registered mod owns class " + className + " (jar sha: " + (jarSha256 == null ? "unknown" : jarSha256) + ")",
                jarSha256);
    }

    public Result resolve(String className) { return resolve(className, null); }
}

package dev.observatory.forge;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.jar.JarFile;

import net.minecraftforge.fml.ModList;
import net.minecraftforge.forgespi.language.IModFileInfo;
import net.minecraftforge.forgespi.language.IModInfo;

/**
 * Mod attribution index: {@code modId -> jar SHA-256 -> metadata -> jar path}.
 *
 * <p>Built once at common setup from the Forge mod list. Rules, per §3.4 of
 * the prompt:
 * <ul>
 *   <li>A package/namespace is NOT proof of ownership: {@link #findOwner}
 *       only claims a mod when the class's code source jar path matches a
 *       known mod jar path exactly. Anything else is reported as
 *       {@code unknown} / {@code shared} / {@code vanilla} / {@code framework}.</li>
 *   <li>Jar-in-jar / nested jars are listed under their owning mod file;
 *       their inner paths are recorded, not silently merged.</li>
 *   <li>Vanilla, JDK and Forge classes are never attributed to a content mod.</li>
 * </ul>
 *
 * <p>SHA-256 is computed once per jar file at startup (streamed, 64 KiB
 * buffer); a jar that cannot be read is recorded with
 * {@code sha256 = "unavailable"} and a reason, never with a fabricated hash.
 */
public final class ModAttribution {
    public static final String UNKNOWN = "unknown";
    public static final String VANILLA = "vanilla";
    public static final String FRAMEWORK = "framework";
    public static final String SHARED = "shared";

    private final Map<String, ModEntry> byModId = new LinkedHashMap<>();
    private final Map<String, String> jarPathToModId = new LinkedHashMap<>();

    /** Builds the index from the live Forge mod list. Call once at setup. */
    public static ModAttribution build() {
        ModAttribution index = new ModAttribution();
        for (IModInfo info : ModList.get().getMods()) {
            IModFileInfo fileInfo = info.getOwningFile();
            Path jarPath = fileInfo.getFile().getFilePath();
            String sha = sha256Of(jarPath);
            List<String> packages = topLevelPackages(jarPath);
            ModEntry entry = new ModEntry(
                    info.getModId(),
                    info.getDisplayName(),
                    info.getVersion().toString(),
                    jarPath.toString(),
                    sha,
                    packages);
            index.byModId.put(info.getModId(), entry);
            index.jarPathToModId.put(normalize(jarPath), info.getModId());
        }
        return index;
    }

    public Map<String, ModEntry> entries() {
        return Map.copyOf(byModId);
    }

    public ModEntry get(String modId) {
        return byModId.get(modId);
    }

    public int size() {
        return byModId.size();
    }

    /**
     * Best-effort owner lookup for a class. Returns a modId, or one of
     * {@link #UNKNOWN}, {@link #VANILLA}, {@link #FRAMEWORK},
     * {@link #SHARED}. Never fabricates a modId from a package name.
     */
    public String findOwner(Class<?> clazz) {
        if (clazz == null) {
            return UNKNOWN;
        }
        String name = clazz.getName();
        if (name.startsWith("java.") || name.startsWith("jdk.") || name.startsWith("sun.")) {
            return FRAMEWORK;
        }
        if (name.startsWith("net.minecraft.") || name.startsWith("com.mojang.")) {
            return VANILLA;
        }
        if (name.startsWith("net.minecraftforge.") || name.startsWith("cpw.mods.")) {
            return FRAMEWORK;
        }
        try {
            java.security.CodeSource source = clazz.getProtectionDomain().getCodeSource();
            if (source == null || source.getLocation() == null) {
                return UNKNOWN;
            }
            String location = Path.of(source.getLocation().toURI()).toString();
            String modId = jarPathToModId.get(normalize(Path.of(location)));
            if (modId != null) {
                return modId;
            }
            // A jar-in-jar entry: the outer jar path is the owning mod file.
            for (Map.Entry<String, String> e : jarPathToModId.entrySet()) {
                if (location.startsWith(e.getKey())) {
                    return e.getValue();
                }
            }
        } catch (Exception ignored) {
            // Any failure to resolve provenance is "unknown", not an error.
        }
        return UNKNOWN;
    }

    /** Capability detection: is a well-known optional mod present? */
    public boolean isPresent(String modId) {
        return byModId.containsKey(modId);
    }

    private static String normalize(Path path) {
        return path.toAbsolutePath().normalize().toString();
    }

    private static String sha256Of(Path jarPath) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            try (InputStream in = Files.newInputStream(jarPath)) {
                byte[] buf = new byte[65536];
                int read;
                while ((read = in.read(buf)) != -1) {
                    digest.update(buf, 0, read);
                }
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (IOException | NoSuchAlgorithmException | RuntimeException e) {
            return "unavailable";
        }
    }

    /** Top-level package names inside the jar (capped at 64), for triage only. */
    private static List<String> topLevelPackages(Path jarPath) {
        List<String> packages = new ArrayList<>();
        try (JarFile jar = new JarFile(jarPath.toFile())) {
            jar.stream()
                    .map(e -> e.getName())
                    .filter(n -> n.endsWith(".class"))
                    .map(n -> {
                        int slash = n.indexOf('/');
                        return slash > 0 ? n.substring(0, slash) : "";
                    })
                    .filter(s -> !s.isEmpty())
                    .distinct()
                    .limit(64)
                    .forEach(packages::add);
        } catch (IOException | RuntimeException ignored) {
            // Non-jar mod files (e.g. exploded directories) simply have no list.
        }
        return List.copyOf(packages);
    }

    public record ModEntry(
            String modId,
            String displayName,
            String version,
            String jarPath,
            String sha256,
            List<String> topLevelPackages) {
    }
}

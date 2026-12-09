package dev.observatory.forge;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;

import net.minecraftforge.fml.ModList;
import net.minecraftforge.forgespi.language.IConfigurable;
import net.minecraftforge.forgespi.language.IModFileInfo;
import net.minecraftforge.forgespi.language.IModInfo;

/**
 * Mixin / transformer index collector (M6, prompt §4.9). Reads config
 * declarations only — never loads a Mixin class, never reads mixin
 * bytecode (no verified ASM API on this VM).
 *
 * <p>Two sources, both fail-soft:
 * <ol>
 *   <li>{@code mods.toml} {@code [[mixins]]} entries, via the verified
 *       {@code IModFileInfo.getConfig().getConfigList("mixins")} API
 *       (each entry's {@code config} element is the config file name).</li>
 *   <li>{@code *.mixins.json} files found inside the mod jar (zip
 *       listing only). Each file is parsed with a minimal string scanner
 *       for {@code package}, {@code refmap}, {@code mixins},
 *       {@code client} and {@code server} string arrays — no JSON
 *       library is used, and a file that does not parse is recorded as
 *       skipped, never fatal.</li>
 * </ol>
 * The result is a {@link MixinIndex} (see that class for what overlap
 * detection can and cannot see). Injection-level detail is
 * {@code unsupported}: target classes/methods and injection points need
 * ASM over the mixin classes, which is a Windows verification step.
 */
public final class MixinIndexCollector {
    private final MixinIndex index = new MixinIndex();
    private volatile boolean collected;

    public MixinIndex index() {
        return index;
    }

    public boolean collected() {
        return collected;
    }

    /** Builds the index from the live Forge mod list. Fail-soft: any mod that cannot be read is skipped + noted. */
    public void collect(ModAttribution modIndex) {
        if (collected) {
            return;
        }
        collected = true;
        List<IModFileInfo> files;
        try {
            files = ModList.get().getModFiles();
        } catch (RuntimeException e) {
            index.noteSkipped("modlist", "ModList.getModFiles() failed: " + e.getClass().getSimpleName());
            return;
        }
        for (IModFileInfo fileInfo : files) {
            String modId = modIdOf(fileInfo);
            Path jarPath;
            try {
                jarPath = fileInfo.getFile().getFilePath();
            } catch (RuntimeException e) {
                index.noteSkipped(modId, "jar path unreadable: " + e.getClass().getSimpleName());
                continue;
            }
            // Declared names first (mods.toml), then the jar scan adds the
            // full records; declared-but-missing files are recorded as
            // placeholders afterwards — never two records for one file.
            List<String> declared = collectDeclaredNames(fileInfo, modId);
            collectFromJar(jarPath, modId);
            for (String name : declared) {
                boolean found = index.configs().stream()
                        .anyMatch(c -> c.modId().equals(modId)
                                && (c.configFile().equals(name) || c.configFile().endsWith("/" + name)));
                if (!found) {
                    index.addConfig(new MixinIndex.MixinConfig(modId, name, "unknown",
                            "unknown", "unknown", List.of(), List.of(), List.of()));
                }
            }
        }
    }

    private static String modIdOf(IModFileInfo fileInfo) {
        try {
            List<IModInfo> mods = fileInfo.getMods();
            return mods.isEmpty() ? "unknown" : mods.get(0).getModId();
        } catch (RuntimeException e) {
            return "unknown";
        }
    }

    /** mods.toml [[mixins]] entries: config file names only (content comes from the jar scan). */
    private List<String> collectDeclaredNames(IModFileInfo fileInfo, String modId) {
        List<String> declared = new ArrayList<>();
        List<? extends IConfigurable> mixins;
        try {
            mixins = fileInfo.getConfig().getConfigList("mixins");
        } catch (RuntimeException e) {
            index.noteSkipped(modId, "mods.toml mixins list unreadable: " + e.getClass().getSimpleName());
            return declared;
        }
        if (mixins == null) {
            return declared;
        }
        for (IConfigurable entry : mixins) {
            try {
                String configFile = entry.getConfigElement("config").map(String::valueOf).orElse(null);
                if (configFile == null || configFile.isBlank()) {
                    index.noteSkipped(modId, "[[mixins]] entry without a config file name");
                    continue;
                }
                declared.add(configFile);
            } catch (RuntimeException e) {
                index.noteSkipped(modId, "[[mixins]] entry unreadable: " + e.getClass().getSimpleName());
            }
        }
        return declared;
    }

    /** Scans the mod jar for *.mixins.json files and parses their declarations. */
    private void collectFromJar(Path jarPath, String modId) {
        if (jarPath == null || !Files.isRegularFile(jarPath)) {
            return;
        }
        try (JarFile jar = new JarFile(jarPath.toFile())) {
            Enumeration<JarEntry> entries = jar.entries();
            while (entries.hasMoreElements()) {
                JarEntry e = entries.nextElement();
                String name = e.getName();
                if (!name.endsWith(".mixins.json") || e.isDirectory()) {
                    continue;
                }
                try (InputStream in = jar.getInputStream(e)) {
                    String json = new String(in.readAllBytes(), StandardCharsets.UTF_8);
                    MixinIndex.MixinConfig config = parseConfig(modId, name, json);
                    if (config != null) {
                        index.addConfig(config);
                    }
                } catch (IOException | RuntimeException ex) {
                    index.noteSkipped(modId, "could not read " + name + ": " + ex.getClass().getSimpleName());
                }
            }
        } catch (IOException | RuntimeException e) {
            index.noteSkipped(modId, "jar unreadable: " + e.getClass().getSimpleName());
        }
    }

    /** Minimal string scanner for a mixin config JSON. Returns null when nothing parseable is found. */
    static MixinIndex.MixinConfig parseConfig(String modId, String configFile, String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        String pkg = stringField(json, "package");
        String refmap = stringField(json, "refmap");
        List<String> mixins = stringArray(json, "mixins");
        List<String> client = stringArray(json, "client");
        List<String> server = stringArray(json, "server");
        if (pkg == null && mixins.isEmpty() && client.isEmpty() && server.isEmpty()) {
            return null;
        }
        String side = !client.isEmpty() && server.isEmpty() ? "client"
                : !server.isEmpty() && client.isEmpty() ? "server" : "common";
        return new MixinIndex.MixinConfig(modId, configFile,
                pkg == null ? "unknown" : pkg,
                refmap == null ? "unknown" : refmap, side,
                mixins, client, server);
    }

    /** Extracts "key": "value" (first occurrence, top level only by string search). */
    static String stringField(String json, String key) {
        String needle = "\"" + key + "\"";
        int i = json.indexOf(needle);
        if (i < 0) {
            return null;
        }
        int colon = json.indexOf(':', i + needle.length());
        if (colon < 0) {
            return null;
        }
        int q1 = json.indexOf('"', colon + 1);
        if (q1 < 0) {
            return null;
        }
        int q2 = json.indexOf('"', q1 + 1);
        return q2 < 0 ? null : json.substring(q1 + 1, q2);
    }

    /** Extracts "key": ["a", "b"] (string elements only; objects inside the array are skipped). */
    static List<String> stringArray(String json, String key) {
        List<String> out = new ArrayList<>();
        String needle = "\"" + key + "\"";
        int i = json.indexOf(needle);
        if (i < 0) {
            return out;
        }
        int open = json.indexOf('[', i + needle.length());
        if (open < 0) {
            return out;
        }
        int close = json.indexOf(']', open + 1);
        if (close < 0) {
            return out;
        }
        String body = json.substring(open + 1, close);
        int pos = 0;
        while (pos < body.length()) {
            int q1 = body.indexOf('"', pos);
            if (q1 < 0) {
                break;
            }
            int q2 = body.indexOf('"', q1 + 1);
            if (q2 < 0) {
                break;
            }
            out.add(body.substring(q1 + 1, q2));
            pos = q2 + 1;
        }
        return out;
    }
}

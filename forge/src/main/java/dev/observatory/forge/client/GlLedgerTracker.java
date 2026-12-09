package dev.observatory.forge.client;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.Minecraft;

/**
 * GL resource ledger (M5, prompt §4.2). Client-only.
 *
 * <p>The {@link Ledger} is pure accounting and is unit-tested: resources
 * are recorded with kind, GL id, <b>estimated</b> bytes, owner and the
 * creation epoch (an epoch starts at context creation and bumps on every
 * resource reload / context loss). Anything created in an older epoch and
 * still alive after a reload is an <b>orphan suspect</b> — a texture,
 * buffer or program the reload should have re-created or freed. Orphans
 * are suspects, not confirmed leaks: a resource can legitimately survive
 * a reload (shared atlas, persistent shader program), which is why the
 * ledger reports the owner and the epoch instead of asserting a leak.
 *
 * <p>Estimated bytes are exactly that — estimates from the format and
 * dimensions the caller supplies (mipmaps, compression and driver
 * overhead included in the formula where known). The ledger total is
 * NEVER presented as real VRAM: it excludes driver overhead, shared
 * memory and resources the ledger never saw. VRAM itself is
 * {@code not measured} (no NVML / WDDM per-process API is bundled; see
 * {@code forge/README.md} "M5 — capability gaps").
 *
 * <p>Honest limit, recorded here and in the README: <b>vanilla + Forge
 * expose no event for individual GL create/delete calls</b> — observing
 * every {@code glGenTextures}/{@code glDeleteTextures} would need a
 * mixin into {@code GlStateManager}, which this mod does not ship. So
 * the ledger is fed only by (a) explicit {@code noteCreate/noteDelete}
 * calls from render adapters that can observe creations, and (b) a
 * 1 Hz guarded reflective read of {@code TextureManager.byPath} that
 * reports the <i>count</i> of registered textures (no per-texture bytes:
 * sizes are not enumerable without the map). The reflective read is
 * read-only, fail-soft (any failure → {@code not measured}), and tries
 * both the mojmap name ({@code byPath}) and the 1.20.1 obfuscated name
 * ({@code c}, per {@code client.txt}) — it must be re-verified for any
 * other Minecraft version. Per-object GL create/delete/resize events
 * are therefore {@code not measured} in this slice; the ledger totals
 * below are the observed subset, labelled as such.
 */
public final class GlLedgerTracker {
    private static final Logger LOGGER = LogManager.getLogger();
    private static final int MAX_ORPHANS_LISTED = 10;

    public enum Kind {
        TEXTURE,
        BUFFER,
        FRAMEBUFFER,
        RENDERBUFFER,
        PROGRAM,
        VAO
    }

    public record Resource(Kind kind, int glId, long estimatedBytes, String owner, long epoch) {
    }

    public record Snapshot(
            Map<Kind, Long> counts,
            Map<Kind, Long> estimatedBytes,
            long totalEstimatedBytes,
            long peakEstimatedBytes,
            long createdTotal,
            long deletedTotal,
            int orphanCount,
            List<Resource> oldestOrphans,
            long epoch,
            Long registeredTextureCount,
            String measurementNote) {
    }

    /** Pure ledger engine: no GL calls, no Minecraft references. Fully unit-tested. */
    public static final class Ledger {
        private final Map<Integer, Resource> live = new LinkedHashMap<>();
        private long epoch = 0;
        private long createdTotal = 0;
        private long deletedTotal = 0;
        private long peakEstimatedBytes = 0;

        /** Estimated bytes for a 2D texture: w*h*bpp*mipFactor, or -1 when unknown. */
        public static long estimateTextureBytes(int width, int height, int bytesPerPixel, int mipLevels) {
            if (width <= 0 || height <= 0 || bytesPerPixel <= 0 || mipLevels < 0) {
                return -1;
            }
            double mipFactor = 0;
            for (int i = 0; i <= mipLevels; i++) {
                mipFactor += 1.0 / (1L << (2 * i));
            }
            return (long) (width * (long) height * bytesPerPixel * mipFactor);
        }

        public synchronized void noteCreate(Kind kind, int glId, long estimatedBytes, String owner) {
            if (glId < 0) {
                return;
            }
            live.put(glId, new Resource(kind, glId, estimatedBytes,
                    owner == null ? "unknown" : owner, epoch));
            createdTotal++;
            peakEstimatedBytes = Math.max(peakEstimatedBytes, totalEstimatedBytes());
        }

        public synchronized boolean noteDelete(int glId) {
            if (live.remove(glId) != null) {
                deletedTotal++;
                return true;
            }
            return false;
        }

        public synchronized void noteResize(int glId, long newEstimatedBytes) {
            Resource r = live.get(glId);
            if (r != null) {
                live.put(glId, new Resource(r.kind(), r.glId(), newEstimatedBytes, r.owner(), r.epoch()));
                peakEstimatedBytes = Math.max(peakEstimatedBytes, totalEstimatedBytes());
            }
        }

        /** A resource reload / context loss starts a new epoch; old-epoch survivors become orphans. */
        public synchronized void onEpoch() {
            epoch++;
        }

        public synchronized long totalEstimatedBytes() {
            long total = 0;
            for (Resource r : live.values()) {
                if (r.estimatedBytes() > 0) {
                    total += r.estimatedBytes();
                }
            }
            return total;
        }

        public synchronized Snapshot snapshot(Long registeredTextureCount, String note) {
            Map<Kind, Long> counts = new LinkedHashMap<>();
            Map<Kind, Long> bytes = new LinkedHashMap<>();
            List<Resource> orphans = new ArrayList<>();
            for (Resource r : live.values()) {
                counts.merge(r.kind(), 1L, Long::sum);
                if (r.estimatedBytes() > 0) {
                    bytes.merge(r.kind(), r.estimatedBytes(), Long::sum);
                }
                if (r.epoch() < epoch) {
                    orphans.add(r);
                }
            }
            List<Resource> listed = orphans.subList(0, Math.min(orphans.size(), MAX_ORPHANS_LISTED));
            return new Snapshot(counts, bytes, totalEstimatedBytes(), peakEstimatedBytes,
                    createdTotal, deletedTotal, orphans.size(), List.copyOf(listed),
                    epoch, registeredTextureCount, note);
        }
    }

    private final Ledger ledger = new Ledger();
    private volatile Long registeredTextureCount = null;
    private volatile String samplerNote = "not measured: texture count not sampled yet";
    private Field byPathField = null;
    private boolean reflectionTried = false;

    public Ledger ledger() {
        return ledger;
    }

    /** Called on resource reload / GL context loss: starts a new ledger epoch. */
    public void onReload() {
        ledger.onEpoch();
        LOGGER.info("[observatory] GL ledger epoch bumped (reload/context loss) — pre-reload survivors are orphan suspects");
    }

    /**
     * 1 Hz sampler, render thread only. Guarded reflective read of the
     * registered-texture count. Any failure leaves the previous value and
     * marks the measurement not measured — never throws, never blocks.
     */
    public void sample() {
        if (!RenderSystem.isOnRenderThread()) {
            return;
        }
        try {
            Minecraft mc = Minecraft.getInstance();
            if (mc == null) {
                return;
            }
            Object textureManager = mc.getTextureManager();
            if (textureManager == null) {
                samplerNote = "not measured: no TextureManager";
                return;
            }
            if (!reflectionTried) {
                reflectionTried = true;
                byPathField = findByPathField(textureManager.getClass());
                if (byPathField == null) {
                    samplerNote = "not measured: TextureManager.byPath field not found (needs re-verification for this build)";
                    LOGGER.warn("[observatory] GL ledger: TextureManager.byPath field not found; texture count not measured");
                    return;
                }
            }
            if (byPathField == null) {
                return;
            }
            Object map = byPathField.get(textureManager);
            if (map instanceof Map<?, ?> m) {
                registeredTextureCount = (long) m.size();
                samplerNote = "measured: registered texture count via TextureManager.byPath (count only; per-texture bytes not enumerable)";
            }
        } catch (RuntimeException | ReflectiveOperationException e) {
            samplerNote = "not measured: reflective texture count failed (" + e.getClass().getSimpleName() + ")";
            LOGGER.debug("[observatory] GL ledger texture-count sampling failed", e);
        }
    }

    private static Field findByPathField(Class<?> cls) {
        // Mojmap name first (dev), then the 1.20.1 obfuscated name from client.txt.
        for (String name : new String[]{"byPath", "c"}) {
            try {
                Field f = cls.getDeclaredField(name);
                if (Map.class.isAssignableFrom(f.getType())) {
                    f.setAccessible(true);
                    return f;
                }
            } catch (NoSuchFieldException | RuntimeException ignored) {
                // Try the next name.
            }
        }
        return null;
    }

    public Snapshot snapshot() {
        return ledger.snapshot(registeredTextureCount, samplerNote);
    }
}

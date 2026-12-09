package dev.observatory.core;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * M5 GL resource ledger (prompt §4.2): textures, buffers, framebuffers,
 * renderbuffers, programs/shaders, VAOs.
 *
 * <p>All byte figures are ESTIMATES, labelled as such everywhere:
 * <ul>
 *   <li>Textures: {@code width * height * bytesPerPixel * mipFactor * layers},
 *       where mipFactor is 4/3 for a full mipmap chain (sum 1 + 1/4 + 1/16 +
 *       ...) and 1.0 without mipmaps; array/cubemap layers multiply. Format
 *       bytes-per-pixel come from the caller's format table (compressed
 *       formats use their block-compressed size, e.g. BC7 ≈ 1 byte/px);
 *       driver overhead and sharing are NOT included and the estimate says so.</li>
 *   <li>Buffers / renderbuffers / framebuffers: the size the caller reports
 *       at creation/resize; framebuffer attachments are counted once, on the
 *       attachment, not on the FBO.</li>
 *   <li>Programs/shaders: source length * 4 bytes as a rough estimate of
 *       compiled size; documented as rough, never presented as measured.</li>
 *   <li>VAOs: 0 estimated bytes (state objects, no storage).</li>
 * </ul>
 *
 * <p>Orphan detection: a resource is an orphan when it is still live after
 * its context was destroyed, or after a resource reload + grace period
 * without being recreated. A resource recreated after a reload (same
 * logical name, new GL handle, new reload generation) is EXPECTED, not a
 * leak — that is the negative control. Orphan = suspected leak, never
 * confirmed from the ledger alone.
 */
public final class GlLedger {
    public enum ResourceType { TEXTURE, BUFFER, FRAMEBUFFER, RENDERBUFFER, PROGRAM, SHADER, VAO }

    public record Resource(int glId, ResourceType type, String ownerMod, String logicalName,
                           String contextId, long estimatedBytes, long createdNs,
                           long reloadGeneration, boolean released) {}

    public record Orphan(int glId, ResourceType type, String ownerMod, String logicalName,
                         long estimatedBytes, String reason) {}

    private final Map<Integer, Resource> live = new LinkedHashMap<>();
    private final Map<String, Long> estimatedBytesByOwner = new LinkedHashMap<>();
    private final Map<ResourceType, Integer> liveCountByType = new LinkedHashMap<>();
    private long reloadGeneration = 0;
    private long peakEstimatedBytes = 0;
    private long totalCreated = 0;
    private long totalReleased = 0;
    private long totalCreatedBytes = 0;

    public synchronized long reloadGeneration() { return reloadGeneration; }

    /** Estimated bytes for a texture. See class doc for the formula. */
    public static long estimateTextureBytes(int width, int height, double bytesPerPixel,
                                            boolean mipmaps, int layers) {
        if (width <= 0 || height <= 0 || bytesPerPixel < 0 || layers <= 0) {
            throw new IllegalArgumentException("texture dimensions must be positive");
        }
        double mipFactor = mipmaps ? 4.0 / 3.0 : 1.0;
        return Math.round(width * (double) height * bytesPerPixel * mipFactor * layers);
    }

    /** Estimated bytes for a shader/program from source length (rough — see class doc). */
    public static long estimateShaderBytes(int sourceChars) {
        if (sourceChars < 0) throw new IllegalArgumentException("sourceChars must be >= 0");
        return (long) sourceChars * 4L;
    }

    public synchronized void create(int glId, ResourceType type, String ownerMod, String logicalName,
                                    String contextId, long estimatedBytes) {
        if (glId < 0) throw new IllegalArgumentException("glId must be >= 0");
        if (estimatedBytes < 0) throw new IllegalArgumentException("estimatedBytes must be >= 0");
        Resource prev = live.get(glId);
        if (prev != null) delete(glId); // id reuse after a missed delete: count the old one as released
        live.put(glId, new Resource(glId, type, ownerMod, logicalName, contextId,
                estimatedBytes, System.nanoTime(), reloadGeneration, false));
        estimatedBytesByOwner.merge(ownerMod, estimatedBytes, Long::sum);
        liveCountByType.merge(type, 1, Integer::sum);
        totalCreated++;
        totalCreatedBytes += estimatedBytes;
        peakEstimatedBytes = Math.max(peakEstimatedBytes, liveEstimatedBytes());
    }

    /** Resize: same GL id, new estimated size (e.g. window resize, atlas rebuild). */
    public synchronized boolean resize(int glId, long newEstimatedBytes) {
        Resource r = live.get(glId);
        if (r == null || newEstimatedBytes < 0) return false;
        estimatedBytesByOwner.merge(r.ownerMod(), newEstimatedBytes - r.estimatedBytes(), Long::sum);
        live.put(glId, new Resource(r.glId(), r.type(), r.ownerMod(), r.logicalName(), r.contextId(),
                newEstimatedBytes, r.createdNs(), r.reloadGeneration(), false));
        peakEstimatedBytes = Math.max(peakEstimatedBytes, liveEstimatedBytes());
        return true;
    }

    public synchronized boolean delete(int glId) {
        Resource r = live.remove(glId);
        if (r == null) return false;
        estimatedBytesByOwner.merge(r.ownerMod(), -r.estimatedBytes(), Long::sum);
        liveCountByType.merge(r.type(), -1, Integer::sum);
        totalReleased++;
        return true;
    }

    /** A resource/shader reload happened: bump the generation. Resources not recreated afterwards are candidates. */
    public synchronized void beginReload() { reloadGeneration++; }

    /** The GL context was destroyed: everything still live in it is orphaned (ids are dead). */
    public synchronized List<Orphan> destroyContext(String contextId) {
        List<Orphan> orphans = new ArrayList<>();
        List<Integer> dead = new ArrayList<>();
        for (Resource r : live.values()) {
            if (contextId.equals(r.contextId())) {
                orphans.add(new Orphan(r.glId(), r.type(), r.ownerMod(), r.logicalName(),
                        r.estimatedBytes(), "live at context destroy"));
                dead.add(r.glId());
            }
        }
        for (int id : dead) delete(id);
        return orphans;
    }

    /**
     * Orphans after reloads: live resources created before the current
     * reload generation, unless a resource with the same logical name was
     * recreated in the current generation (it replaced the old one — the
     * reload worked as intended, not a leak).
     */
    public synchronized List<Orphan> orphansAfterReload() {
        List<String> recreated = new ArrayList<>();
        for (Resource r : live.values()) {
            if (r.reloadGeneration() >= reloadGeneration && r.logicalName() != null) recreated.add(r.logicalName());
        }
        List<Orphan> out = new ArrayList<>();
        for (Resource r : live.values()) {
            if (r.reloadGeneration() < reloadGeneration
                    && (r.logicalName() == null || !recreated.contains(r.logicalName()))) {
                out.add(new Orphan(r.glId(), r.type(), r.ownerMod(), r.logicalName(),
                        r.estimatedBytes(), "created before reload generation " + reloadGeneration
                                + ", never recreated"));
            }
        }
        return out;
    }

    public synchronized long liveEstimatedBytes() {
        long total = 0;
        for (Resource r : live.values()) total += r.estimatedBytes();
        return total;
    }

    public synchronized long peakEstimatedBytes() { return peakEstimatedBytes; }
    public synchronized int liveCount() { return live.size(); }
    public synchronized long totalCreated() { return totalCreated; }
    public synchronized long totalReleased() { return totalReleased; }
    public synchronized long totalCreatedBytes() { return totalCreatedBytes; }

    public synchronized Map<String, Long> estimatedBytesByOwner() {
        return new LinkedHashMap<>(estimatedBytesByOwner);
    }

    public synchronized Map<ResourceType, Integer> liveCountByType() {
        return new LinkedHashMap<>(liveCountByType);
    }

    /** Estimated bytes for one owner — labelled estimated, never "real VRAM per mod". */
    public synchronized long estimatedBytesForOwner(String ownerMod) {
        return estimatedBytesByOwner.getOrDefault(ownerMod, 0L);
    }
}

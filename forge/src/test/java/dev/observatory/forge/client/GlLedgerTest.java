package dev.observatory.forge.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** Unit tests for the pure {@link GlLedgerTracker.Ledger} engine (no GL context needed). */
class GlLedgerTest {

    @Test
    void textureEstimateIncludesMipmaps() {
        // 256x256 RGBA8, 4 mip levels: 256*256*4 * (1 + 1/4 + 1/16 + 1/64 + 1/256) = 349184.
        long bytes = GlLedgerTracker.Ledger.estimateTextureBytes(256, 256, 4, 4);
        assertEquals(349_184L, bytes);
    }

    @Test
    void invalidTextureEstimateIsUnknown() {
        assertEquals(-1, GlLedgerTracker.Ledger.estimateTextureBytes(0, 256, 4, 0));
        assertEquals(-1, GlLedgerTracker.Ledger.estimateTextureBytes(256, 256, 0, 0));
        assertEquals(-1, GlLedgerTracker.Ledger.estimateTextureBytes(256, 256, 4, -1));
    }

    @Test
    void createDeleteTotalsAndPeak() {
        GlLedgerTracker.Ledger ledger = new GlLedgerTracker.Ledger();
        ledger.noteCreate(GlLedgerTracker.Kind.TEXTURE, 1, 1_000, "atlas");
        ledger.noteCreate(GlLedgerTracker.Kind.BUFFER, 2, 500, "chunk-mesh");
        ledger.noteCreate(GlLedgerTracker.Kind.PROGRAM, 3, 0, "shader"); // 0 bytes: unknown size, not counted
        GlLedgerTracker.Snapshot s = ledger.snapshot(null, "test");
        assertEquals(1_500, s.totalEstimatedBytes());
        assertEquals(1_500, s.peakEstimatedBytes());
        assertEquals(3, s.createdTotal());
        assertEquals(1L, s.counts().get(GlLedgerTracker.Kind.TEXTURE).longValue());
        assertTrue(ledger.noteDelete(2));
        assertEquals(1_000, ledger.snapshot(null, "test").totalEstimatedBytes());
        assertEquals(1_500, ledger.snapshot(null, "test").peakEstimatedBytes(), "peak never goes down");
        assertFalse(ledger.noteDelete(99), "deleting an unknown id returns false");
    }

    @Test
    void resizeUpdatesTotals() {
        GlLedgerTracker.Ledger ledger = new GlLedgerTracker.Ledger();
        ledger.noteCreate(GlLedgerTracker.Kind.TEXTURE, 7, 100, "dynamic");
        ledger.noteResize(7, 400);
        assertEquals(400, ledger.snapshot(null, "test").totalEstimatedBytes());
        ledger.noteResize(99, 400); // unknown id: no-op, no crash
        assertEquals(400, ledger.snapshot(null, "test").totalEstimatedBytes());
    }

    @Test
    void preReloadSurvivorsAreOrphans() {
        GlLedgerTracker.Ledger ledger = new GlLedgerTracker.Ledger();
        ledger.noteCreate(GlLedgerTracker.Kind.TEXTURE, 1, 100, "old-atlas");
        ledger.noteCreate(GlLedgerTracker.Kind.TEXTURE, 2, 100, "old-atlas");
        ledger.onEpoch(); // reload
        ledger.noteCreate(GlLedgerTracker.Kind.TEXTURE, 3, 100, "new-atlas");
        GlLedgerTracker.Snapshot s = ledger.snapshot(null, "test");
        assertEquals(2, s.orphanCount());
        assertEquals(2, s.oldestOrphans().size());
        assertEquals(1, s.oldestOrphans().get(0).glId());
        // Deleting one orphan clears it.
        ledger.noteDelete(1);
        assertEquals(1, ledger.snapshot(null, "test").orphanCount());
    }

    @Test
    void noOrphansWithoutReload() {
        GlLedgerTracker.Ledger ledger = new GlLedgerTracker.Ledger();
        ledger.noteCreate(GlLedgerTracker.Kind.BUFFER, 5, 64, "vbo");
        assertEquals(0, ledger.snapshot(null, "test").orphanCount());
    }
}

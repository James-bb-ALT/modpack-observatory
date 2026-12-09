package dev.observatory.forge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Unit tests for {@link MixinIndex} — pure-Java M6 mixin overlap
 * classification (config-level only; an overlap is an indicator,
 * never a confirmed conflict). No Mixin classes involved.
 */
public class MixinIndexTest {

    private static MixinIndex.MixinConfig config(String modId, String file, String... classes) {
        return new MixinIndex.MixinConfig(modId, file, "com.example", null, "BOTH",
                List.of(classes), List.of(), List.of());
    }

    @Test
    void sameMixinClassInTwoConfigsIsAnOverlapIndicator() {
        MixinIndex idx = new MixinIndex();
        idx.addConfig(config("moda", "moda.mixins.json", "com.example.MixinA", "com.example.MixinB"));
        idx.addConfig(config("modb", "modb.mixins.json", "com.example.MixinA"));
        List<MixinIndex.Overlap> overlaps = idx.overlaps();
        assertEquals(1, overlaps.size());
        assertEquals("DUPLICATE_MIXIN_CLASS", overlaps.get(0).kind());
        assertEquals("com.example.MixinA", overlaps.get(0).subject());
        assertTrue(overlaps.get(0).note().contains("not a confirmed conflict"));
    }

    @Test
    void sameConfigFileDeclaredByTwoModsIsAnOverlapIndicator() {
        MixinIndex idx = new MixinIndex();
        idx.addConfig(config("moda", "shared.mixins.json", "com.example.MixinA"));
        idx.addConfig(config("modb", "shared.mixins.json", "com.example.MixinB"));
        List<MixinIndex.Overlap> overlaps = idx.overlaps();
        assertEquals(1, overlaps.size());
        assertEquals("DUPLICATE_CONFIG", overlaps.get(0).kind());
        assertEquals("shared.mixins.json", overlaps.get(0).subject());
    }

    @Test
    void noSharedClassesOrFilesMeansNoOverlap() {
        MixinIndex idx = new MixinIndex();
        idx.addConfig(config("moda", "moda.mixins.json", "com.example.MixinA"));
        idx.addConfig(config("modb", "modb.mixins.json", "com.example.MixinB"));
        assertTrue(idx.overlaps().isEmpty());
    }

    @Test
    void targetOverlapIsNotSupportedByDesign() {
        assertFalse(MixinIndex.TARGET_OVERLAP_SUPPORTED,
                "injection-level detail is unsupported; only config-level overlap is reported");
        assertEquals(false, new MixinIndex().summaryAttributes().get("mixin.target_overlap_supported"));
    }

    @Test
    void totalMixinClassesCountsAllSides() {
        MixinIndex idx = new MixinIndex();
        idx.addConfig(new MixinIndex.MixinConfig("moda", "moda.mixins.json", "com.example",
                null, "BOTH", List.of("A", "B"), List.of("C"), List.of("D")));
        assertEquals(4, idx.totalMixinClasses());
        assertEquals(1, idx.configsForMod("moda").size());
        assertTrue(idx.configsForMod("other").isEmpty());
    }

    @Test
    void skippedModsAreRecordedNotFailed() {
        MixinIndex idx = new MixinIndex();
        idx.noteSkipped("modc", "no mixins declared in mods.toml");
        assertEquals(1, idx.skipped().size());
        assertTrue(idx.skipped().get(0).contains("modc"));
    }
}

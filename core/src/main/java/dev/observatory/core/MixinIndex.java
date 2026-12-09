package dev.observatory.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Mixin / transformer index (prompt §4.9).
 *
 * Import format (defined here, versioned): JSON object
 * {@code {"format":"observatory-mixin-index-v1","mixins":[ {...} ]}} where
 * each mixin has {@code configId, mixinClass, modId, targetClass,
 * targetMethod, descriptor, injectionType, priority} and optional
 * {@code remap (bool), refmap ("OK"|"MISSING"|"MISMATCH"),
 * applyError (string|null), signatureMismatch (bool)}.
 * {@code injectionType} is one of INJECT, REDIRECT, OVERWRITE,
 * MODIFY_VARIABLE, MODIFY_ARG, MODIFY_CONSTANT, WRAP_OPERATION
 * (WRAP_OPERATION only when MixinExtras is present — the importer does
 * not assume it; an unknown type is rejected, never guessed).
 *
 * Overlap is an investigation indicator, never a confirmed conflict:
 * {@link OverlapKind} distinguishes redirect competition, overwrite,
 * compatible injections, apply failures and signature changes. Only a
 * reproduction test (removal/patch on a copy) can confirm a conflict.
 */
public final class MixinIndex {
    private MixinIndex() {}

    public enum InjectionType {
        INJECT, REDIRECT, OVERWRITE, MODIFY_VARIABLE, MODIFY_ARG, MODIFY_CONSTANT, WRAP_OPERATION
    }

    public enum RefmapStatus { OK, MISSING, MISMATCH }

    /** How an overlap at one injection site should be read. Never CONFIRMED_CONFLICT. */
    public enum OverlapKind {
        /** Two or more @Redirects on the same site: investigate, do not assume a break. */
        REDIRECT_COMPETITION,
        /** An @Overwrite shares the site: investigate first; overwrites are the riskiest kind. */
        OVERWRITE_CONFLICT,
        /** Only @Inject / @Modify* on the site: compatible in principle. */
        COMPATIBLE_INJECTIONS,
        /** At least one mixin failed to apply: a real failure, not a suspicion. */
        APPLY_FAILURE,
        /** Target signature changed vs the mixin's expectation. */
        SIGNATURE_CHANGE
    }

    public record MixinEntry(String configId, String mixinClass, String modId,
                             String targetClass, String targetMethod, String descriptor,
                             InjectionType injectionType, int priority, boolean remap,
                             RefmapStatus refmap, String applyError, boolean signatureMismatch) {
        public MixinEntry {
            if (configId == null || configId.isBlank()) throw new IllegalArgumentException("configId required");
            if (mixinClass == null || mixinClass.isBlank()) throw new IllegalArgumentException("mixinClass required");
            if (modId == null || modId.isBlank()) throw new IllegalArgumentException("modId required");
            if (targetClass == null || targetClass.isBlank()) throw new IllegalArgumentException("targetClass required");
            if (targetMethod == null || targetMethod.isBlank()) throw new IllegalArgumentException("targetMethod required");
            if (descriptor == null || descriptor.isBlank()) throw new IllegalArgumentException("descriptor required");
            if (injectionType == null) throw new IllegalArgumentException("injectionType required");
            if (refmap == null) refmap = RefmapStatus.OK;
        }

        /** Injection site identity: target class + method + descriptor. */
        public String site() { return targetClass + "#" + targetMethod + descriptor; }
    }

    public record Overlap(String site, OverlapKind kind, List<MixinEntry> entries, String verdict) {}

    /** Import a mixin index in the observatory-mixin-index-v1 JSON format. */
    public static List<MixinEntry> importJson(String json) {
        Object parsed = MiniJson.parse(json);
        Map<String, Object> root = MiniJson.asObject(parsed, "mixin index");
        String format = MiniJson.optString(root, "format", "");
        if (!"observatory-mixin-index-v1".equals(format)) {
            throw new IllegalArgumentException("unsupported mixin index format: '" + format + "'");
        }
        List<Object> arr = MiniJson.asArray(root.get("mixins"), "mixins");
        List<MixinEntry> out = new ArrayList<>();
        for (Object o : arr) {
            Map<String, Object> m = MiniJson.asObject(o, "mixin entry");
            String typeName = MiniJson.asString(m.get("injectionType"), "injectionType");
            InjectionType type;
            try {
                type = InjectionType.valueOf(typeName);
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException("unknown injectionType '" + typeName + "' (not guessed)");
            }
            String refmapName = MiniJson.optString(m, "refmap", "OK");
            RefmapStatus refmap;
            try {
                refmap = RefmapStatus.valueOf(refmapName);
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException("unknown refmap status '" + refmapName + "'");
            }
            Object applyError = m.get("applyError");
            Object sig = m.get("signatureMismatch");
            Object remap = m.get("remap");
            out.add(new MixinEntry(
                    MiniJson.asString(m.get("configId"), "configId"),
                    MiniJson.asString(m.get("mixinClass"), "mixinClass"),
                    MiniJson.asString(m.get("modId"), "modId"),
                    MiniJson.asString(m.get("targetClass"), "targetClass"),
                    MiniJson.asString(m.get("targetMethod"), "targetMethod"),
                    MiniJson.asString(m.get("descriptor"), "descriptor"),
                    type,
                    (int) MiniJson.optLong(m, "priority", 1000),
                    remap instanceof Boolean b ? b : true,
                    refmap,
                    applyError instanceof String s ? s : null,
                    sig instanceof Boolean b2 && b2));
        }
        return out;
    }

    /** Classify overlaps: every site with 2+ entries gets exactly one Overlap. */
    public static List<Overlap> findOverlaps(List<MixinEntry> entries) {
        Map<String, List<MixinEntry>> bySite = new LinkedHashMap<>();
        for (MixinEntry e : entries) bySite.computeIfAbsent(e.site(), k -> new ArrayList<>()).add(e);
        List<Overlap> out = new ArrayList<>();
        for (Map.Entry<String, List<MixinEntry>> kv : bySite.entrySet()) {
            List<MixinEntry> group = kv.getValue();
            if (group.size() < 2) continue;
            OverlapKind kind;
            String verdict;
            if (group.stream().anyMatch(e -> e.applyError() != null)) {
                kind = OverlapKind.APPLY_FAILURE;
                verdict = "FAILURE: a mixin failed to apply at this site — real error, investigate the apply log.";
            } else if (group.stream().anyMatch(e -> e.signatureMismatch())) {
                kind = OverlapKind.SIGNATURE_CHANGE;
                verdict = "INVESTIGATE: target signature changed vs mixin expectation — check version compatibility.";
            } else if (group.stream().anyMatch(e -> e.injectionType() == InjectionType.OVERWRITE)) {
                kind = OverlapKind.OVERWRITE_CONFLICT;
                verdict = "INVESTIGATE: @Overwrite shares this site — highest-risk overlap, confirm with a reproduction test.";
            } else if (group.stream().filter(e -> e.injectionType() == InjectionType.REDIRECT).count() >= 2) {
                kind = OverlapKind.REDIRECT_COMPETITION;
                verdict = "INVESTIGATE: two @Redirects compete for this site — confirm with a reproduction test.";
            } else {
                kind = OverlapKind.COMPATIBLE_INJECTIONS;
                verdict = "COMPATIBLE: only @Inject/@Modify* injections share this site — no conflict indicated.";
            }
            out.add(new Overlap(kv.getKey(), kind, List.copyOf(group), verdict));
        }
        return out;
    }

    /** mod -> mixin -> method -> site graph, as adjacency: mod -> list of sites it touches. */
    public static Map<String, List<String>> sitesByMod(List<MixinEntry> entries) {
        Map<String, List<String>> out = new LinkedHashMap<>();
        for (MixinEntry e : entries) {
            out.computeIfAbsent(e.modId(), k -> new ArrayList<>()).add(e.site());
        }
        out.replaceAll((k, v) -> List.copyOf(v));
        return Collections.unmodifiableMap(out);
    }

    /** Hottest targets: sites ordered by number of mixins touching them, descending. */
    public static List<Map.Entry<String, Integer>> hotTargets(List<MixinEntry> entries) {
        Map<String, Integer> counts = new LinkedHashMap<>();
        for (MixinEntry e : entries) counts.merge(e.site(), 1, Integer::sum);
        List<Map.Entry<String, Integer>> out = new ArrayList<>(counts.entrySet());
        out.sort((a, b) -> Integer.compare(b.getValue(), a.getValue()));
        return out;
    }

    /** Entries whose refmap is missing/mismatched, or whose mixin failed to apply. */
    public static List<MixinEntry> broken(List<MixinEntry> entries) {
        List<MixinEntry> out = new ArrayList<>();
        for (MixinEntry e : entries) {
            if (e.refmap() != RefmapStatus.OK || e.applyError() != null) out.add(e);
        }
        return out;
    }
}

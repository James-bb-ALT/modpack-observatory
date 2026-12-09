package dev.observatory.core;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Worldgen completeness verifier (prompt §4.6). Compares chunk production
 * of a baseline pipeline vs a candidate pipeline under the same seed,
 * configs, datapacks, mods, version and region.
 *
 * Policies:
 * - FULL: vanilla world — strict. Every expected feature/structure/tree
 *   and every expected stage must be present; block-level equality is
 *   NOT required, but feature/structure counts, bounding boxes, lighting
 *   and heightmap/biome signatures must match within tolerance.
 * - LOD_APPROXIMATION: an explicit approximation policy — LOD data is
 *   allowed to differ from full blocks; only the declared invariants
 *   (e.g. structure presence, biome signature) are checked.
 * - FAST_PATH: stages/features declared as skipped by the pipeline are
 *   expected to be missing and are not errors; anything else missing is.
 *
 * A throughput gain achieved by unauthorised omission of FEATURES (or any
 * stage not declared in the policy) FAILS. Deterministic inputs (seed,
 * region, configs) are recorded in the report; anything non-deterministic
 * (e.g. wall-clock timings) is excluded from invariants.
 */
public final class CompletenessVerifier {
    public enum Policy { FULL, LOD_APPROXIMATION, FAST_PATH }
    public enum Verdict { PASS, FAIL }

    /** Content signature of one produced chunk (no raw block data retained). */
    public record ChunkContent(Worldgen.ChunkId chunk, Worldgen.ChunkStage reachedStage,
                               Map<String, Integer> featurePlacements, // registry id -> placed count
                               Map<String, String> structureBoxes,     // structure id -> bounding box string
                               String heightmapSignature, String biomeSignature,
                               boolean lightingComplete) {
        public ChunkContent {
            Objects.requireNonNull(chunk, "chunk is required");
            Objects.requireNonNull(reachedStage, "reachedStage is required");
            featurePlacements = featurePlacements == null ? Map.of() : Map.copyOf(featurePlacements);
            structureBoxes = structureBoxes == null ? Map.of() : Map.copyOf(structureBoxes);
        }
    }

    public record InvariantResult(String invariant, Verdict verdict, String detail) {}
    public record Report(Verdict verdict, List<InvariantResult> invariants,
                         List<String> missingFeatures, List<String> extraFeatures,
                         String seedFingerprint, String region, Policy policy,
                         List<String> nonDeterministicInputs) {}

    private final Policy policy;
    private final Map<String, Integer> featureTolerance; // registry id -> allowed |baseline - candidate| count
    private final List<Worldgen.ChunkStage> declaredSkippedStages;

    public CompletenessVerifier(Policy policy, Map<String, Integer> featureTolerance,
                                List<Worldgen.ChunkStage> declaredSkippedStages) {
        this.policy = Objects.requireNonNull(policy, "policy is required");
        this.featureTolerance = featureTolerance == null ? Map.of() : Map.copyOf(featureTolerance);
        this.declaredSkippedStages = declaredSkippedStages == null ? List.of() : List.copyOf(declaredSkippedStages);
        if (policy != Policy.FAST_PATH && !this.declaredSkippedStages.isEmpty())
            throw new IllegalArgumentException("declared skipped stages only make sense under FAST_PATH");
    }
    public CompletenessVerifier(Policy policy) { this(policy, Map.of(), List.of()); }

    /** Compares one chunk's baseline vs candidate production. */
    public Report compare(ChunkContent baseline, ChunkContent candidate,
                          String seedFingerprint, String region) {
        List<InvariantResult> results = new ArrayList<>();
        List<String> missing = new ArrayList<>();
        List<String> extra = new ArrayList<>();
        List<String> nonDet = List.of("wall-clock stage timings (excluded from invariants)",
                "thread scheduling / worker assignment");

        // 1. Stage completeness.
        boolean stageOk = checkStage(baseline, candidate, results);
        // 2. Feature placements.
        boolean featuresOk = checkFeatures(baseline, candidate, missing, extra, results);
        // 3. Structures (presence + bounding box).
        boolean structuresOk = checkStructures(baseline, candidate, results);
        // 4. Lighting / heightmap / biome signatures (FULL and FAST_PATH only; LOD may approximate them).
        boolean sigOk = true;
        if (policy != Policy.LOD_APPROXIMATION) {
            sigOk = checkSignatures(baseline, candidate, results);
        } else {
            results.add(new InvariantResult("signatures", Verdict.PASS,
                    "LOD_APPROXIMATION: heightmap/biome/lighting signatures not compared (declared approximation)"));
        }
        Verdict v = (stageOk && featuresOk && structuresOk && sigOk) ? Verdict.PASS : Verdict.FAIL;
        return new Report(v, List.copyOf(results), List.copyOf(missing), List.copyOf(extra),
                seedFingerprint, region, policy, nonDet);
    }

    private boolean checkStage(ChunkContent b, ChunkContent c, List<InvariantResult> out) {
        if (policy == Policy.FAST_PATH && declaredSkippedStages.contains(b.reachedStage())) {
            out.add(new InvariantResult("stage", Verdict.PASS, "baseline stage " + b.reachedStage() + " declared skipped by FAST_PATH"));
            return true;
        }
        if (c.reachedStage().ordinal() < b.reachedStage().ordinal()) {
            out.add(new InvariantResult("stage", Verdict.FAIL,
                    "candidate reached " + c.reachedStage() + ", baseline reached " + b.reachedStage()));
            return false;
        }
        out.add(new InvariantResult("stage", Verdict.PASS, "candidate reached " + c.reachedStage()));
        return true;
    }

    private boolean checkFeatures(ChunkContent b, ChunkContent c,
                                  List<String> missing, List<String> extra, List<InvariantResult> out) {
        boolean ok = true;
        for (Map.Entry<String, Integer> e : b.featurePlacements().entrySet()) {
            int tol = featureTolerance.getOrDefault(e.getKey(), 0);
            int got = c.featurePlacements().getOrDefault(e.getKey(), 0);
            if (policy == Policy.FAST_PATH && declaredSkippedStages.contains(Worldgen.ChunkStage.FEATURES)) {
                continue; // FEATURES declared skipped: placements not expected
            }
            if (Math.abs(got - e.getValue()) > tol) {
                ok = false;
                if (got < e.getValue()) missing.add(e.getKey() + ": expected " + e.getValue() + ", got " + got);
                else extra.add(e.getKey() + ": expected " + e.getValue() + ", got " + got);
            }
        }
        for (String k : c.featurePlacements().keySet()) {
            if (!b.featurePlacements().containsKey(k)) { ok = false; extra.add(k + ": unexpected, count " + c.featurePlacements().get(k)); }
        }
        out.add(new InvariantResult("features", ok ? Verdict.PASS : Verdict.FAIL,
                ok ? "all feature placements within tolerance" : "missing=" + missing + " extra=" + extra));
        return ok;
    }

    private boolean checkStructures(ChunkContent b, ChunkContent c, List<InvariantResult> out) {
        boolean ok = true;
        List<String> problems = new ArrayList<>();
        for (Map.Entry<String, String> e : b.structureBoxes().entrySet()) {
            String got = c.structureBoxes().get(e.getKey());
            if (got == null) { ok = false; problems.add("missing structure " + e.getKey()); }
            else if (!got.equals(e.getValue())) { ok = false; problems.add("structure " + e.getKey() + " box differs: " + got + " vs " + e.getValue()); }
        }
        out.add(new InvariantResult("structures", ok ? Verdict.PASS : Verdict.FAIL,
                ok ? "all structures present with matching bounding boxes" : String.join("; ", problems)));
        return ok;
    }

    private boolean checkSignatures(ChunkContent b, ChunkContent c, List<InvariantResult> out) {
        boolean ok = true;
        List<String> problems = new ArrayList<>();
        if (!Objects.equals(b.heightmapSignature(), c.heightmapSignature())) { ok = false; problems.add("heightmap signature differs"); }
        if (!Objects.equals(b.biomeSignature(), c.biomeSignature())) { ok = false; problems.add("biome signature differs"); }
        if (b.lightingComplete() && !c.lightingComplete()) { ok = false; problems.add("lighting incomplete in candidate"); }
        out.add(new InvariantResult("signatures", ok ? Verdict.PASS : Verdict.FAIL,
                ok ? "heightmap/biome/lighting signatures match" : String.join("; ", problems)));
        return ok;
    }

    /** Convenience: a candidate that omits FEATURES without declaring it FAILS (the §4.6 throughput trap). */
    public static boolean omitsFeaturesUnauthorised(ChunkContent baseline, ChunkContent candidate) {
        return baseline.reachedStage().ordinal() >= Worldgen.ChunkStage.FEATURES.ordinal()
                && candidate.reachedStage().ordinal() < Worldgen.ChunkStage.FEATURES.ordinal()
                && candidate.featurePlacements().isEmpty() && !baseline.featurePlacements().isEmpty();
    }
}

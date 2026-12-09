#!/usr/bin/env python3
"""T35 — bisect convergence: synthetic modset, known culprit, minimal set.

Modset: 8 candidate mods + protected minecraft/forge/observatory.
Culprit: examplemod-c, which requires examplelib. Expected minimal
failing set: exactly ["examplelib", "examplemod-c"] (the culprit plus
its one required dependency — a set with the culprit alone is INVALID,
not a reproduction). The dry run must converge to that set, confirm it
with add-back controls, and be deterministic (same manifest + seed =
same plan and same test log).

Negative control: an oracle naming a mod that is not a culprit
(examplemod-d) must NOT converge to the same set — it converges to a
different minimal set (or reports no reproduction), proving the
reduction follows the oracle, not the manifest.

Usage: python3 fixtures/T35_bisect_convergence.py [out.json]
Writes the manifest (out-t35-manifest.json), oracle (out-t35-oracle.json)
and result (out-t35.json) to fixtures/ by default.
"""
import json
import sys
sys.path.insert(0, __file__.rsplit("/", 1)[0])
from pathlib import Path
import importlib.util

REPO_ROOT = Path(__file__).resolve().parent.parent
_spec = importlib.util.spec_from_file_location("obs_lab_bisect", REPO_ROOT / "lab" / "bisect.py")
bisect = importlib.util.module_from_spec(_spec)
_spec.loader.exec_module(bisect)

MANIFEST = {
    "manifest_kind": "mods-manifest-synthetic",
    "synthetic": True,
    "oracle": "crash on world load when examplemod-c is present with its dependency",
    "mods": [
        {"id": "minecraft", "version": "1.20.1"},
        {"id": "forge", "version": "47.4.0", "dependencies": [{"id": "minecraft"}]},
        {"id": "observatory", "version": "0.1.0", "dependencies": [{"id": "forge"}]},
        {"id": "examplelib", "version": "0.9.0", "dependencies": [{"id": "forge"}]},
        {"id": "examplemod-a", "version": "1.0.0", "dependencies": [{"id": "forge"}]},
        {"id": "examplemod-b", "version": "1.0.0",
         "dependencies": [{"id": "forge"}, {"id": "examplemod-a"}]},
        {"id": "examplemod-c", "version": "1.0.0",
         "dependencies": [{"id": "forge"}, {"id": "examplelib"}]},
        {"id": "examplemod-d", "version": "1.0.0", "dependencies": [{"id": "forge"}]},
        {"id": "examplemod-e", "version": "1.0.0", "dependencies": [{"id": "forge"}]},
        {"id": "examplemod-f", "version": "1.0.0", "dependencies": [{"id": "forge"}]},
        {"id": "examplemod-g", "version": "1.0.0", "dependencies": [{"id": "forge"}]},
    ],
}
ORACLE = {"culprit_mods": ["examplemod-c"], "seed": 47,
          "note": "synthetic dry-run oracle — no game is launched"}
EXPECTED_MINIMAL = ["examplelib", "examplemod-c"]


if __name__ == "__main__":
    out = Path(sys.argv[1]) if len(sys.argv) > 1 else Path(__file__).parent / "out-t35.json"
    d = Path(__file__).parent
    manifest_path = d / "out-t35-manifest.json"
    oracle_path = d / "out-t35-oracle.json"
    manifest_path.write_text(json.dumps(MANIFEST, indent=2), encoding="utf-8")
    oracle_path.write_text(json.dumps(ORACLE, indent=2), encoding="utf-8")
    run1 = bisect.ddmin_run(MANIFEST, ORACLE, seed=47)
    run2 = bisect.ddmin_run(MANIFEST, ORACLE, seed=47)
    converged = (run1["minimal_failing_set"] == EXPECTED_MINIMAL
                 and run1["confirmed"] is True)
    deterministic = run1["tests"] == run2["tests"] and run1["minimal_failing_set"] == run2["minimal_failing_set"]
    # Negative control: a different culprit must give a different set.
    ctrl = bisect.ddmin_run(MANIFEST, {"culprit_mods": ["examplemod-d"]}, seed=47)
    control_differs = ctrl["minimal_failing_set"] != EXPECTED_MINIMAL
    result = {"fixture": "T35", "synthetic": True,
              "minimal_failing_set": run1["minimal_failing_set"],
              "expected_minimal": EXPECTED_MINIMAL,
              "converged": converged,
              "confirmed": run1["confirmed"],
              "tests_run": run1["tests_run"],
              "invalid_skips": run1["invalid_skips"],
              "deterministic": deterministic,
              "control_different_culprit_differs": control_differs,
              "control_minimal": ctrl["minimal_failing_set"],
              "manifest": str(manifest_path), "oracle": str(oracle_path),
              "verdict": "PASS" if converged and deterministic and control_differs else "FAIL"}
    out.write_text(json.dumps(result, indent=2), encoding="utf-8")
    print(json.dumps(result, indent=2))
    raise SystemExit(0 if result["verdict"] == "PASS" else 3)

#!/usr/bin/env python3
"""T29 — mod bisect dependency/interaction fixture.

A crash reproduces only when `examplemod-b` runs WITH its mandatory
dependency `examplelib`. A ddmin subset that contains `examplemod-b`
without `examplelib` fails to launch — that run is INVALID, not a
reproduction (prompt §7.2 / §8.2 T29). A subset with both mods FAILs
(reproduces the oracle crash); a subset with neither PASSES.

Expected detection: `lab/bisect.py build_plan` lists the missing
mandatory dependency and warns that launches missing it are INVALID;
the run log classifies the three subsets PASS / INVALID / FAIL.
Negative control: the INVALID subset must never be counted as a
reproduction, and the minimal failing set must include `examplelib`
(the dependency), not `examplemod-b` alone.

Usage: python3 fixtures/T29_bisect_dependency.py [out-dir]
Writes out-t29-manifest.json, out-t29-plan.json, out-t29-runs.json.
"""
import json
import sys
from pathlib import Path

HERE = Path(__file__).parent
sys.path.insert(0, str(HERE.parent))
from lab import bisect  # noqa: E402

MANIFEST = {
    "manifest_kind": "mods-manifest-fixture",
    "synthetic": True,
    "fixture_id": "T29",
    "oracle": "crash on world load with exit code -1 and stack containing fixture:slow_tree",
    "mods": [
        {"id": "minecraft", "version": "1.20.1"},
        {"id": "forge", "version": "47.4.0",
         "dependencies": [{"id": "minecraft"}]},
        {"id": "observatory", "version": "0.1.0",
         "dependencies": [{"id": "forge"}]},
        {"id": "examplemod-a", "version": "1.0.0",
         "dependencies": [{"id": "forge"}]},
        # Culprit: crashes on world load, but only when its mandatory
        # dependency examplelib is present. examplelib is deliberately
        # ABSENT from this manifest (not installed in the fixture pack).
        {"id": "examplemod-b", "version": "2.1.0",
         "dependencies": [{"id": "forge"}, {"id": "examplemod-a"},
                          {"id": "examplelib"}]},
        {"id": "examplemod-c", "version": "3.0.0",
         "dependencies": [{"id": "forge"}]},
    ],
}

# Synthetic run outcomes for three ddmin subsets (no game is launched
# here — these are the outcomes a real bisect run would record).
RUNS = [
    {"step": 1, "mods": ["examplemod-b"],
     "outcome": "INVALID",
     "evidence": "launch failed: missing mandatory dependency examplelib — "
                 "not a reproduction"},
    {"step": 2, "mods": ["examplemod-a", "examplemod-b", "examplelib"],
     "outcome": "FAIL",
     "evidence": "oracle crash reproduced: exit -1, stack contains fixture:slow_tree"},
    {"step": 3, "mods": ["examplemod-a", "examplemod-c"],
     "outcome": "PASS",
     "evidence": "world loaded, no crash in 120 s"},
]


def main(argv=None) -> int:
    out_dir = Path(argv[1]) if argv and len(argv) > 1 else HERE
    protected = {"minecraft", "forge", "observatory"}
    plan = bisect.build_plan(MANIFEST, protected)
    missing = plan["missing_dependencies"]
    assert missing == [{"mod": "examplemod-b",
                        "missing_dependency": "examplelib"}], missing
    assert any("INVALID" in w for w in plan["warnings"])
    # The minimal failing set is the interaction pair, never the culprit alone.
    failing = bisect.minimal_failing_set(RUNS)
    assert failing["minimal_failing_set"] == ["examplelib", "examplemod-a",
                                              "examplemod-b"], failing
    assert failing["fails"] == 1 and failing["invalid"] == 1, failing
    (out_dir / "out-t29-manifest.json").write_text(
        json.dumps(MANIFEST, indent=2), encoding="utf-8")
    (out_dir / "out-t29-plan.json").write_text(
        json.dumps(plan, indent=2), encoding="utf-8")
    (out_dir / "out-t29-runs.json").write_text(
        json.dumps({"fixture_id": "T29", "synthetic": True, "runs": RUNS,
                    "minimal_failing_set": failing["minimal_failing_set"],
                    "note": "INVALID (missing dependency) is not a reproduction"},
                   indent=2), encoding="utf-8")
    print("T29: plan flags missing dependency examplelib for examplemod-b; "
          "runs PASS/INVALID/FAIL; minimal failing set "
          f"{failing['minimal_failing_set']}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main(sys.argv))

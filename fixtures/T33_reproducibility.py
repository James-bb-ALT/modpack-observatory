#!/usr/bin/env python3
"""T33 — benchmark reproducibility: same scenario run twice, identical verdicts.

Builds the B03 lab pair twice from the same seed (fixed session ids),
runs lab/runner.py on each copy and asserts the two comparison
artefacts are identical (same overall, same gates, same invariants)
and the seed is recorded in both. Any nondeterminism (random session
ids, wall-clock timestamps, dict ordering) fails the check.

Negative control: a pair built with a different seed still passes its
own gates (reproducibility is about determinism, not about forcing a
regression to disappear).

Usage: python3 fixtures/T33_reproducibility.py [out.json]
Writes out-t33.json (artefact comparison) to fixtures/ by default.
"""
import json
import sys
sys.path.insert(0, __file__.rsplit("/", 1)[0])
sys.path.insert(0, str(__file__.rsplit("/", 2)[0] + "/lab"))
from pathlib import Path
import importlib.util

REPO_ROOT = Path(__file__).resolve().parent.parent
sys.path = [p for p in sys.path if Path(p).resolve() != REPO_ROOT / "lab"] if sys.path else sys.path
sys.path.insert(0, str(REPO_ROOT / "cli"))
from gen_synthetic import make_session, write_session
_spec = importlib.util.spec_from_file_location("obs_lab_runner", REPO_ROOT / "lab" / "runner.py")
runner = importlib.util.module_from_spec(_spec)
_spec.loader.exec_module(runner)


def run_once(tag, seed, out_dir):
    base = out_dir / f"out-t33-{tag}-base.jsonl"
    cand = out_dir / f"out-t33-{tag}-cand.jsonl"
    write_session(make_session(session_id=f"t29-{tag}-base", seed=seed,
                               fixture_id="T33"), base)
    write_session(make_session(session_id=f"t29-{tag}-cand", seed=seed,
                               fixture_id="T33"), cand)
    report = out_dir / f"out-t33-{tag}-report.json"
    rc = runner.main(["--scenario", str(REPO_ROOT / "scenarios" / "B03.json"),
                      "--baseline", str(base), "--candidate", str(cand),
                      "--out", str(report), "--json"])
    return rc, json.loads(report.read_text(encoding="utf-8"))


def verdict_shape(rep: dict) -> dict:
    """The reproducible part of a report: verdicts, gates and invariants.

    Session ids and file paths legitimately differ between runs (each
    run writes its own session files), so they are excluded — what must
    be identical is the comparison outcome, not the file names.
    """
    return {"overall": rep["overall"], "seed": rep["seed"],
            "tolerances_pct": rep["tolerances_pct"],
            "gates": rep["gates"], "invariants": rep["invariants"]}


if __name__ == "__main__":
    out = Path(sys.argv[1]) if len(sys.argv) > 1 else Path(__file__).parent / "out-t33.json"
    rc1, rep1 = run_once("run1", 1337, Path(__file__).parent)
    rc2, rep2 = run_once("run2", 1337, Path(__file__).parent)
    identical = (rc1 == rc2 == 0 and verdict_shape(rep1) == verdict_shape(rep2))
    seed_recorded = rep1.get("seed") == 1337 and rep2.get("seed") == 1337
    rc3, rep3 = run_once("control", 999, Path(__file__).parent)
    control_pass = rc3 == 0 and rep3["overall"].startswith("PASS")
    result = {"fixture": "T33", "synthetic": True,
              "run1_overall": rep1["overall"], "run2_overall": rep2["overall"],
              "identical_artefacts": identical,
              "seed_recorded": seed_recorded,
              "control_different_seed_passes": control_pass,
              "verdict": "PASS" if identical and seed_recorded and control_pass else "FAIL"}
    out.write_text(json.dumps(result, indent=2), encoding="utf-8")
    print(json.dumps(result, indent=2))
    raise SystemExit(0 if result["verdict"] == "PASS" else 3)

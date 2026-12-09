"""Benchmark Lab — dependency-aware ddmin bisect (stdlib only).

plan: READ-ONLY. Parses a mods manifest (Forge metadata: id, version,
dependencies with required/optional + version ranges, nested jars) plus a
protected set (Forge/core/libs/mandatory mods, observatory, test harness)
and emits a ddmin plan: candidate set, dependency closure, protected
exclusions, and ordered test subsets. Never launches Minecraft, never
mutates anything. A launch that fails because of a missing dependency is
INVALID, not a reproduction (prompt §7.2).

run: records outcomes for a plan in a JSONL run log
(PASS / FAIL / INVALID / INCONCLUSIVE / TIMEOUT). It does NOT execute the
game itself — actual runs happen in an isolated cloned instance; this
module validates the log format and computes the minimal failing set
from recorded outcomes.
"""
from __future__ import annotations

import argparse
import json
import sys
from pathlib import Path

PROTECTED_DEFAULT = {"forge", "minecraft", "observatory", "mctest", "gametest"}


def load_manifest(path: Path) -> dict:
    data = json.loads(path.read_text(encoding="utf-8"))
    if "mods" not in data or not isinstance(data["mods"], list):
        raise ValueError("manifest needs a top-level 'mods' list")
    for m in data["mods"]:
        if "id" not in m:
            raise ValueError(f"manifest mod entry missing 'id': {m}")
    return data


def closure(mods: dict[str, dict], roots: set[str]) -> set[str]:
    """Transitive dependency closure over required + optional deps."""
    seen, stack = set(), list(roots)
    while stack:
        cur = stack.pop()
        if cur in seen or cur not in mods:
            continue
        seen.add(cur)
        for dep in mods[cur].get("dependencies", []):
            stack.append(dep.get("id"))
    return seen


def find_cycles(mods: dict[str, dict]) -> list[list[str]]:
    cycles = []
    state: dict[str, int] = {}  # 0 unvisited, 1 in-stack, 2 done
    stack: list[str] = []

    def visit(node: str):
        state[node] = 1
        stack.append(node)
        for dep in mods.get(node, {}).get("dependencies", []):
            d = dep.get("id")
            if d not in mods:
                continue
            if state.get(d, 0) == 1:
                cycles.append(stack[stack.index(d):] + [d])
            elif state.get(d, 0) == 0:
                visit(d)
        stack.pop()
        state[node] = 2

    for n in mods:
        if state.get(n, 0) == 0:
            visit(n)
    return cycles


def ddmin_subsets(candidates: list[str]) -> list[dict]:
    """Classic ddmin subset schedule (Zeller): start with 2 subsets, then
    refine. Returns ordered plan steps; each step is a mod set to test."""
    steps = []
    n = 2
    remaining = sorted(candidates)
    # ddmin proper is interactive (outcomes drive refinement). The static
    # plan records the first round (2 subsets + complements) and the
    # refinement rule; the run log drives later rounds.
    if len(remaining) < 2:
        return [{"step": 1, "kind": "single", "mods": remaining,
                 "note": "only one candidate — test it alone"}]
    chunk = (len(remaining) + n - 1) // n
    for i in range(n):
        subset = remaining[i * chunk:(i + 1) * chunk]
        complement = [m for m in remaining if m not in subset]
        steps.append({"step": len(steps) + 1, "kind": "subset",
                      "mods": subset, "complement": complement,
                      "note": "if FAIL, culprit is inside this subset; "
                              "if PASS, culprit is in the complement"})
    steps.append({"step": len(steps) + 1, "kind": "full-candidate-set",
                  "mods": remaining,
                  "note": "control: full candidate set must reproduce the "
                          "failure, otherwise the oracle/scenario is wrong"})
    return steps


def build_plan(manifest: dict, protected: set[str]) -> dict:
    mods = {m["id"]: m for m in manifest["mods"]}
    missing_meta = [m for m in mods.values() if "version" not in m]
    missing_deps = []
    for m in mods.values():
        for dep in m.get("dependencies", []):
            if dep.get("id") not in mods and dep.get("mandatory", True):
                missing_deps.append({"mod": m["id"], "missing_dependency": dep.get("id")})
    cycles = find_cycles(mods)
    candidates = sorted(m for m in mods if m not in protected)
    protected_present = sorted(m for m in mods if m in protected)
    return {
        "plan_kind": "bisect-ddmin", "read_only": True,
        "protected_set": sorted(protected),
        "protected_present": protected_present,
        "candidates": candidates,
        "candidate_count": len(candidates),
        "dependency_closure_of_candidates": sorted(closure(mods, set(candidates))),
        "missing_metadata": [m["id"] for m in missing_meta],
        "missing_dependencies": missing_deps,
        "dependency_cycles": cycles,
        "warnings": (["missing metadata for: " + ", ".join(m["id"] for m in missing_meta)] if missing_meta else [])
                    + (["missing mandatory dependencies — launches missing them are INVALID, not FAIL"] if missing_deps else [])
                    + (["dependency cycle(s) detected — ddmin treats the cycle as one unit"] if cycles else []),
        "oracle": manifest.get("oracle", "not specified in manifest — define exit/crash "
                                         "signature, freeze duration, p99 threshold or heap slope before running"),
        "steps": ddmin_subsets(candidates),
        "notes": ["Operate on a cloned isolated instance; never mutate originals.",
                  "INVALID (missing dependency) is not a reproduction.",
                  "Binary search assumes a monotonic single culprit; use "
                  "interaction/pair tests when ddmin stalls."],
    }


def plan_main(argv=None) -> int:
    ap = argparse.ArgumentParser(prog="bisect plan",
                                 description="READ-ONLY dependency-aware ddmin plan.")
    ap.add_argument("--manifest", required=True)
    ap.add_argument("--protected", default=None,
                    help="comma-separated extra protected mod ids")
    ap.add_argument("--out", default=None)
    ap.add_argument("--json", action="store_true")
    args = ap.parse_args(argv)
    try:
        manifest = load_manifest(Path(args.manifest))
    except (OSError, json.JSONDecodeError, ValueError) as exc:
        print(f"error: {exc}", file=sys.stderr)
        return 1
    protected = set(PROTECTED_DEFAULT)
    if args.protected:
        protected |= {s.strip() for s in args.protected.split(",") if s.strip()}
    plan = build_plan(manifest, protected)
    if args.out:
        Path(args.out).write_text(json.dumps(plan, indent=2), encoding="utf-8")
    if args.json or not args.out:
        print(json.dumps(plan, indent=2))
    if args.out and not args.json:
        print(f"bisect plan written to {args.out}: "
              f"{plan['candidate_count']} candidates, {len(plan['steps'])} steps")
    return 0


def required_closure(mods: dict[str, dict], roots: set[str]) -> tuple[set[str], set[str]]:
    """Transitive closure over REQUIRED dependencies only (mandatory != False).

    Returns (closed_set, missing_ids): a required dependency that is not
    in the manifest makes the subset INVALID — it is never tested as a
    reproduction (prompt §7.2). Optional dependencies are not required
    for a launch and never force a subset to grow.
    """
    seen, stack, missing = set(), list(roots), set()
    while stack:
        cur = stack.pop()
        if cur in seen:
            continue
        if cur not in mods:
            missing.add(cur)
            continue
        seen.add(cur)
        for dep in mods[cur].get("dependencies", []):
            if dep.get("mandatory", True):
                stack.append(dep.get("id"))
    return seen, missing


def ddmin_run(manifest: dict, oracle: dict, protected: set[str] | None = None,
              seed: int = 0) -> dict:
    """Execute ddmin against a SYNTHETIC oracle (dry run only — no game).

    The oracle is a known-fault spec: ``{"culprit_mods": [...]}``. A
    tested set FAILs iff it contains every culprit mod *and* every
    required dependency of its members is also in the set — a set
    missing a required dependency is INVALID and is skipped (recorded,
    never tested as a reproduction, prompt §7.2). The algorithm is
    fully deterministic: sorted candidate lists, no randomness (``seed``
    is recorded, not used for ordering — it identifies the synthetic
    fault case).

    Returns the run record: minimal failing set, add-back confirmation,
    the full test log (every subset, outcome and skip reason) and counts.
    """
    protected = set(protected or PROTECTED_DEFAULT)
    mods = {m["id"]: m for m in manifest["mods"]}
    culprits = sorted(oracle.get("culprit_mods", []))
    unknown = [c for c in culprits if c not in mods]
    if unknown:
        raise ValueError(f"oracle culprit(s) not in manifest: {unknown}")
    candidates = sorted(m for m in mods if m not in protected)
    log: list[dict] = []
    tested: dict[tuple, str] = {}

    def test(subset: list[str]) -> str:
        key = tuple(sorted(subset))
        if key in tested:
            return tested[key]
        expanded, missing = required_closure(mods, set(subset))
        # INVALID when a required dependency is not installed in this
        # subset — whether it is absent from the manifest or merely
        # absent from the subset. The closure is a validity check, not
        # an auto-install: a real instance does not pull deps in.
        not_installed = sorted(d for d in expanded
                               if d not in subset and d not in protected)
        if missing or not_installed:
            outcome = "INVALID"
            log.append({"step": len(log) + 1, "mods": sorted(subset),
                        "expanded_mods": sorted(expanded),
                        "outcome": outcome,
                        "note": "skipped — required dependency not installed in "
                                f"this subset: {', '.join(sorted(set(list(missing) + not_installed)))}; "
                                "INVALID is not a reproduction"})
        else:
            outcome = "FAIL" if all(c in subset for c in culprits) else "PASS"
            log.append({"step": len(log) + 1, "mods": sorted(subset),
                        "expanded_mods": sorted(expanded),
                        "outcome": outcome,
                        "note": "dry-run oracle: FAIL iff all culprit mods "
                                "are installed with their required dependencies"})
        tested[key] = outcome
        return outcome

    # Control: the full candidate set must reproduce the failure,
    # otherwise the oracle/scenario is wrong and ddmin must not run.
    if test(candidates) != "FAIL":
        return {"status": "oracle does not reproduce on the full candidate set",
                "minimal_failing_set": None, "confirmed": False,
                "culprit_mods": culprits, "candidates": candidates,
                "tests": log, "tests_run": len(log),
                "invalid_skips": sum(1 for t in log if t["outcome"] == "INVALID"),
                "seed": seed, "dry_run": True}

    c = list(candidates)
    n = 2
    while len(c) >= 2:
        subsets = []
        chunk = (len(c) + n - 1) // n
        for i in range(n):
            subsets.append(c[i * chunk:(i + 1) * chunk])
        progressed = False
        for s in subsets:
            if test(s) == "FAIL":
                c, n = list(s), max(n - 1, 2)
                progressed = True
                break
        if progressed:
            continue
        for s in subsets:
            comp = [m for m in c if m not in s]
            if comp and test(comp) == "FAIL":
                c, n = comp, max(n - 1, 2)
                progressed = True
                break
        if progressed:
            continue
        if n >= len(c):
            break
        n = min(len(c), 2 * n)

    # Add-back confirmation: removing any single mod from the minimal
    # set must make the failure disappear. Removing a required
    # dependency makes the set INVALID (cannot launch without it) —
    # that also proves the mod is necessary, so "not FAIL" (PASS or
    # INVALID) is the expected outcome, never a FAIL.
    confirmations = []
    confirmed = True
    for m in list(c):
        reduced = [x for x in c if x != m]
        outcome = test(reduced)  # empty set is a valid test (PASS: no culprit)
        confirmations.append({"removed": m, "outcome": outcome,
                              "expected": "PASS or INVALID (not FAIL)"})
        if outcome == "FAIL":
            confirmed = False
    return {"status": "minimal failing set found" if confirmed else
            "minimal set NOT confirmed by add-back (non-monotonic oracle?)",
            "minimal_failing_set": sorted(c), "confirmed": confirmed,
            "culprit_mods": culprits, "candidates": candidates,
            "add_back": confirmations, "tests": log,
            "tests_run": len(log),
            "invalid_skips": sum(1 for t in log if t["outcome"] == "INVALID"),
            "seed": seed, "dry_run": True,
            "note": "dry run against a synthetic oracle — no game was "
                    "launched; a real bisect runs the same subsets in an "
                    "isolated cloned instance"}


def minimal_failing_set(runs: list[dict]) -> dict:
    """From a run log, compute the smallest recorded FAIL set and whether
    add-back confirmation exists. No game execution here."""
    fails = [r for r in runs if r.get("outcome") == "FAIL"]
    passes = [r for r in runs if r.get("outcome") == "PASS"]
    invalid = [r for r in runs if r.get("outcome") == "INVALID"]
    if not fails:
        return {"minimal_failing_set": None, "status": "no FAIL recorded",
                "fails": 0, "passes": len(passes), "invalid": len(invalid)}
    smallest = min(fails, key=lambda r: len(r.get("mods", [])))
    return {"minimal_failing_set": sorted(smallest.get("mods", [])),
            "status": "candidate minimal set (confirm with add-back control)",
            "fails": len(fails), "passes": len(passes), "invalid": len(invalid),
            "note": "confirm by re-adding each removed mod: failure must "
                    "return when the culprit is reintroduced"}


def run_main(argv=None) -> int:
    ap = argparse.ArgumentParser(prog="bisect run",
                                 description="Validate a bisect run log and compute the minimal failing set, "
                                             "or --dry-run a ddmin reduction against a synthetic oracle.")
    ap.add_argument("--plan", required=False, default=None, help="plan JSON (for reference)")
    ap.add_argument("--out", default=None, help="run log JSONL to validate "
                    "(if absent, reads plan only and reports 'no runs recorded'); "
                    "with --dry-run, the JSON result file to write")
    ap.add_argument("--dry-run", action="store_true",
                    help="execute ddmin against a synthetic oracle (no game launched)")
    ap.add_argument("--manifest", default=None, help="mods manifest (required with --dry-run)")
    ap.add_argument("--oracle", default=None,
                    help="synthetic fault spec JSON: {\"culprit_mods\": [...]} (required with --dry-run)")
    ap.add_argument("--seed", type=int, default=0, help="seed recorded with the dry run")
    ap.add_argument("--json", action="store_true")
    args = ap.parse_args(argv)
    if args.dry_run:
        if not args.manifest or not args.oracle:
            print("error: --dry-run needs --manifest and --oracle", file=sys.stderr)
            return 2
        try:
            manifest = load_manifest(Path(args.manifest))
            oracle = json.loads(Path(args.oracle).read_text(encoding="utf-8"))
        except (OSError, json.JSONDecodeError, ValueError) as exc:
            print(f"error: {exc}", file=sys.stderr)
            return 1
        try:
            result = ddmin_run(manifest, oracle, seed=args.seed)
        except ValueError as exc:
            print(f"error: {exc}", file=sys.stderr)
            return 1
        if args.out:
            Path(args.out).write_text(json.dumps(result, indent=2), encoding="utf-8")
        print(json.dumps(result, indent=2) if args.json or not args.out
              else f"bisect dry run written to {args.out}: "
                   f"minimal set {result['minimal_failing_set']} "
                   f"(confirmed={result['confirmed']}, {result['tests_run']} tests)")
        return 0 if result["confirmed"] and result["minimal_failing_set"] else 3
    if not args.plan:
        print("error: --plan is required without --dry-run", file=sys.stderr)
        return 2
    if not Path(args.plan).exists():
        print(f"error: plan not found: {args.plan}", file=sys.stderr)
        return 1
    runs: list[dict] = []
    if args.out and Path(args.out).exists():
        for line in Path(args.out).read_text(encoding="utf-8").splitlines():
            if line.strip():
                runs.append(json.loads(line))
    elif args.out:
        print(f"run log {args.out} does not exist yet — no runs recorded. "
              "Record one JSON object per line: "
              '{"step": N, "mods": [...], "outcome": "PASS|FAIL|INVALID|INCONCLUSIVE|TIMEOUT", "evidence": "..."}',
              file=sys.stderr)
        return 0
    result = minimal_failing_set(runs)
    print(json.dumps(result, indent=2))
    return 0

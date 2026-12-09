# B18 — real in-game overhead run (Windows)

This is the run that produces the one number this repo cannot produce
on its own: the in-game overhead of the observatory mod (Off vs
Passive / Standard / Investigation on an identical workload). Run it
on the target machine (Windows 11, Ryzen 7 5700X, RTX 3080, 32 GB RAM,
JDK 17, internet) in a **clean Forge 1.20.1-47.2.0 client** with the
observatory mod built from this repo.

## 0. Prerequisites

- JDK 17 installed and on PATH (`java -version` → 17.x).
- A clean Forge 1.20.1-47.2.0 client instance (no other mods).
- The modpack under test cloned to a scratch copy (never the original):
  copy the instance folder, never edit the original saves/configs.

## 1. Build the mod

```powershell
cd C:\path\to\modpack-observatory
.\gradlew.bat :forge:build
# -> forge\build\libs\observatory-0.1.0.jar
```

If the build fails, see `forge/BUILD_LOG.md` (the failure modes seen
on the Linux VM do not apply here — Gradle needs internet).

## 2. Install + configure (per profile)

Copy `observatory-0.1.0.jar` into the instance's `mods\` folder.
Copy `examples\forge-config\observatory-common.toml` to
`config\observatory-common.toml` and set the profile for the run:

| Run | Profile | What it enables |
|---|---|---|
| Off | `off` | mod present but disabled (baseline cost of loading only) |
| Passive | `passive` | frame/tick/memory sampling, 1 Hz |
| Standard | `standard` | + worldgen/entity/event attribution |
| Investigation | `investigation` | + span retention, EventBus profiling |

The "Off" run with the mod **removed entirely** is also worth one
repetition: it separates mod-loading cost from runtime cost.

## 3. The workload (identical every run)

Scenario manifest: `scenarios/B18.json` (seed 1337, fixed-camera
route, day, clear, peaceful, 1 player, render distance 12,
simulation distance 12, VSync off, no FPS cap, 30 s warmup,
180 s measurement, 5 repetitions).

In-game, per repetition:
1. Launch, load the same world, wait for the warmup to finish.
2. Start the fixed-camera route (same path every time).
3. `/observatory capture start` at the start of the 180 s window,
   `/observatory capture stop` at the end.
4. Quit to title (do not close the process mid-run).

## 4. Compare

Back in this repo (or on the same machine with Python 3.12):

```powershell
python cli\observatory.py benchmark run --scenario scenarios\B18.json ^
  --baseline sessions\b18-off.jsonl --candidate sessions\b18-standard.jsonl ^
  --out examples\benchmarks\b18-off-vs-standard.json
```

Tolerances from `scenarios/B18.json`: frametime ±5%, MSPT ±5%,
memory ±10%, throughput ±10%. A run is only comparable when the
seed, route, world, render/simulation distance and profile (other
than the one under test) are identical — the runner refuses
non-comparable pairs (see `docs/TEST_PLAN.md` T30).

## 5. Bring the artefact back

Copy back into this repo under `examples/benchmarks/`:
- the session files (`b18-off.jsonl`, `b18-passive.jsonl`,
  `b18-standard.jsonl`, `b18-investigation.jsonl`)
- the comparison JSONs
- the environment capture: `dxdiag /t dxdiag.txt` output,
  `java -version`, GPU driver version, and the exact mod list
  (`/observatory` writes it into the session header).

Record the result in `docs/PERFORMANCE.md` (section "B18 — in-game
overhead") with the same table shape as the minimal-environment
bench: mean, p95, 95% CI across the 5 repetitions, per profile.
The 1% overhead target (§4.12) is judged on frametime p50/p95/p99
and MSPT — **never on mean FPS alone**.

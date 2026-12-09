# Comparison artefacts (M7)

Benchmark reports produced by `lab/runner.py` on synthetic sessions.
Re-run with the same command to reproduce; only timestamps/session UUIDs
differ — verdicts and gate values must match.

| File | Scenario | Baseline → candidate | Verdict | Why |
|---|---|---|---|---|
| B03-baseline-vs-slow.json | B03 idle camera | T30 baseline (60 fps) → T30 candidate-slow (~40 fps) | **FAIL** | frame_median +56.25% vs 5% tolerance — the known slowdown is caught with the correct sign |
| B05-baseline-vs-candidate.json | B05 new-chunks flight | T14 baseline → T14 candidate (12/64 chunks missing FEATURES) | **FAIL** | `worldgen_complete` invariant fails even though chunks/s rise — completeness beats throughput |
| B12-same-session.json | B12 memory | memory example → itself | **FAIL** | the memory example deliberately contains 3 GL orphans (T10 data), so `gl_orphans_max` (max 0) fails even against itself — the gate works, the session is the leaky one |

# Reference reports (M7)

`examples/reports/report-*.md` are `observatory report` outputs on the
three example sessions (incidents, worldgen, memory). They are reference
outputs for the CLI, not findings about any real modpack.

# Example session — memory / GPU (synthetic)

`session-synthetic-memory.jsonl` (2,990 events, 60 s, seed 77) is a
**labelled synthetic** session built by `fixtures/gen_synthetic.py`
(`make_memory_session`, `fixture_id="MEM-EXAMPLE"`). It is not a real
modpack session. Run:

```sh
python3 cli/observatory.py report examples/session-synthetic-memory.jsonl
python3 cli/observatory.py memory examples/session-synthetic-memory.jsonl
python3 cli/observatory.py gpu examples/session-synthetic-memory.jsonl
```

## What it shows

- **Allocation burst without a leak by itself:** alloc rate spikes to
  800 MB/s at t≈10 s → `ALLOCATION_CHURN` (probable). The post-GC
  live set does **not** jump with the burst — a burst alone is not a
  leak.
- **Retained sentinel:** one chunk sentinel is still weak-ref alive
  5 GC cycles after a world unload (grace period passed) →
  `HEAP_RETENTION` (probable — upgraded from "suspected" because this
  session also carries MAT-imported retained rows for
  `LevelChunk`, 8.4 MB). A second sentinel released on the same
  unload produces **no** suspect (control).
- **GL orphans:** 3 of 8 GL resources (gl-program-5, gl-texture-6,
  gl-buffer-7) are never deleted and survive a shader reload →
  3 × `GL_RESOURCE_LEAK` (suspected, estimated bytes).
- **Post-GC slope:** 2.41 MB/min — measured and shown, but **below**
  the 5.0 MB/min suspect threshold, so it is not a finding on its own.
  The slope fit excludes warmup (first max(20 s, 25% of span)).
- **GPU:** timer queries delayed 3 frames, one per 2nd frame,
  coverage 0.5, GPU p95 15.4 ms (below the 16.67 ms budget, so no
  `GPU_BOTTLENECK`); CPU submit and GPU are shown in separate lanes,
  never summed.
- **Heap histogram:** baseline vs current sets; `LevelChunk` grows by
  40 instances / 51,200 B (the retained sentinel).

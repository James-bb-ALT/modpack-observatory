# session-synthetic-spans.jsonl

Synthetic span session for the **CPU/Threads** flamegraph page
(`fixtures/gen_spans_example.py`, fixture `SPANS`, all events labelled
`synthetic: true`). Nothing here is a real modpack finding.

## Span trees (deterministic, hand-checkable)

Render thread — 3 frames, same call paths:

- `RenderFrame` inclusive 16.7 / 17.2 / 16.1 ms → **total 50.0 ms**
  - `RenderLevel` 14.0 ms × 3 (children always sum to 14.0, so no overlap)
    - `RenderTerrain` 8.0 ms × 3
      - `ChunkRebuild` 6.0 / 6.2 / 5.8 ms → **self total 18.0 ms** (hottest render leaf)
      - `CullChunks` 1.0 ms × 3
    - `RenderEntities` 4.0 ms × 3 → `EntityRender` 3.0 ms × 3
    - `UploadBuffers` 2.0 ms × 3 → `glBufferData` 1.5 ms × 3

Server thread — 2 ticks, same call paths:

- `ServerTick` inclusive 50.0 / 48.0 ms → **total 98.0 ms**
  - `TickWorld` 45.0 ms × 2
    - `TickEntities` 20.0 ms × 2 → `EntityAI` 12.0 ms × 2, `Pathfinding` 5.0 ms × 2
    - `TickBlockEntities` 10.0 ms × 2
    - `Worldgen` 15.0 ms × 2 → `FeaturePlace` 9.0 ms × 2

Also: `WaitForGpu` (3.0 ms wall, `cpu_time_ns` null — a span may have
wall time without CPU time), one `cpu.lock` event (Render thread waits
12 ms on `ChunkLock`, owned by the Server thread), and one async flow
(`correlation_id` `task-92`: `AsyncTaskSubmit` on the Server thread →
`AsyncTaskComplete` on a Worker thread).

## Expected dashboard results

- CPU/Threads flamegraph: root total **155.5 ms** unfiltered
  (50.0 render + 98.0 server + 3.0 WaitForGpu + 0.5 async submit +
  4.0 async complete). The thread filter narrows the forest: the
  total then counts only that thread's roots.
- Hottest frame: `EntityAI`, self 24.0 ms (12.0 ms × 2 ticks);
  `ChunkRebuild` is next among render leaves, self 18.0 ms.
- Thread filter "Render thread": forest total 53.0 ms (50.0 frames +
  3.0 WaitForGpu); "Server thread": 98.5 ms (98.0 ticks + 0.5 submit).
- Lock/wait graph: 1 edge, Render thread → Server thread, 12 ms.
- Async flow: 1 flow, `task-92`, 2 spans.

# Example session — startup / network / I/O / mixins / incidents (synthetic)

`session-synthetic-incidents.jsonl` (2,471 events, 60 s, seed 41) is a
**labelled synthetic** session built by `fixtures/build_incidents_example.py`
(`make_m6_session` in `fixtures/gen_synthetic.py`, `fixture_id="M6-EXAMPLE"`).
It is not a real modpack session. Run:

```sh
python3 cli/observatory.py report examples/session-synthetic-incidents.jsonl
python3 cli/observatory.py startup examples/session-synthetic-incidents.jsonl
python3 cli/observatory.py mixins examples/session-synthetic-incidents.jsonl
python3 cli/observatory.py incidents --session examples/session-synthetic-incidents.jsonl list
python3 cli/observatory.py incidents --session examples/session-synthetic-incidents.jsonl export INC-2468 --out /tmp/incident.zip
```

## What it shows

- **Startup (cold, 33,216 ms measured):** 14 phases from `mod_discovery`
  to `first_playable_frame` (offset 35.2 s). `process_start` and
  `jvm_init` are **unobserved** — they happen before the mod entrypoint
  and are never timed. `resource_reload` carries a warning (a datapack
  overrides 3 tags); `shader_compile` is skipped. Per-mod: minecraft
  30,116 ms, `fixture:worldgen_mod` 3,100 ms. Compare cold vs warm
  with `observatory startup <cold> --compare <warm>` (fixtures
  `out-b17-baseline.jsonl` / `out-b17-candidate.jsonl`).
- **Network burst, payload-free:** channel `fixture:spam`
  (`minecraft:custom_payload`, server→client, play phase) at
  200 packets/s → `NETWORK_SPAM` (probable). The login handshake
  (`forge:handshake`, 8 packets/s) is a separate window and is never
  counted as spam. No payload, chat, credential or address is stored
  anywhere in the session — assert it with
  `observatory --json report` + a grep for token/IP/e-mail patterns.
- **Slow disk I/O with a correlated wait:** region read 1,200 ms
  (`critical_path=true`) with a 1,250 ms server tick in the same
  window → `IO_STALL` (probable, confirmed). The 900 ms async
  shader-cache read is listed as **not blamed** — no blocked thread.
- **Mixin overlap (T18):** `@Inject` p1000 + `@Redirect` p1000 on
  `LevelChunk.getBlockState` → **compatible — not a confirmed
  conflict** (listed, never a finding). The two `@Redirect`s on
  `MinecraftServer.tick` in the same file → `MIXIN_OVERLAP`
  (suspected, "redirect-vs-redirect — investigate"). One `@Overwrite`
  on `Entity.tick` fails to apply (remap mismatch). EventBus:
  `fixture` on `TickEvent.ServerTickEvent` is hot (3,600 calls,
  4,200 ms total, 3,800 ms self) → `EVENT_HOT`.
- **Log spam (T22):** `NullPointerException:tick_entity` at
  240/min with a nested cause → `LOG_SPAM` (probable). The message
  is redacted (`token=[REDACTED] user=[REDACTED]`); the rare WARN
  marker (3/min) is not flagged.
- **Crash with a cause chain (INC-2468, critical, probable):**
  `RuntimeException` caused by `NullPointerException`, one suppressed
  `IllegalStateException`, crash report present, watchdog state
  "bundle written". T-minus window: 1,659 events in 60 s.
- **Freeze (INC-2470, high, probable):** 45 s heartbeat stall with
  an observed deadlock cycle (Render thread ↔ Server thread) →
  `DEADLOCK` (confirmed — the cycle was observed). Watchdog state
  "captured", UI disconnected, **no** automatic kill/restart.
- **OOM with partial evidence (INC-2469, critical, suspected):**
  heap samples stop, no heap dump, no `hs_err`, 40 log lines
  truncated from the tail. The OOM killer is **not** asserted and the
  confidence is "suspected", never "probable" — confidence never
  exceeds the evidence.
- **Lock contention:** `chunk-load-lock`, Server thread waits 320 ms
  for "Worldgen worker-1" → `LOCK_CONTENTION` (probable).

## What it does NOT show

- No real crash report, no real `.hprof` (bundles never include one
  by default), no real mixin configs, no real packet data. Every
  finding above validates a detector on synthetic data; a real
  modpack session is still needed before any of these findings can be
  trusted about a real pack.

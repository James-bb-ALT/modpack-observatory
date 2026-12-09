# Troubleshooting — Modpack Observatory

Every entry below comes from a **real failure in this repo's history**
(`forge/BUILD_LOG.md`, `scripts/SMOKE.md`, `fixtures/README.md`,
`docs/KNOWN_LIMITATIONS.md`, the M4–M7 agent runs). No invented
entries. Format: symptom → cause → fix/workaround → how to verify.

## 1. ForgeGradle cannot resolve — no Forge JAR builds on this VM

- **Symptom:** `./gradlew :forge:build` fails resolving
  `net.minecraftforge.gradle:ForgeGradle:6.0.21` —
  `ClientProtocolException` / `SocketException: Connection reset` on
  every repository (maven.minecraftforge.net, repo.maven.apache.org,
  plugins.gradle.org). Earlier attempts also hit "Could not receive a
  message from the daemon" and "Unsupported or unrecognized SSL
  message".
- **Cause:** the sandbox intercepts outbound TCP from Java processes.
  A raw Java socket returns the message *"Other TCP connections is
  turned off for this assistant"* instead of the real peer. `curl`
  works (egress proxy), Java does not. This is an environment limit,
  not a project bug — relay proxies and a custom CA truststore were
  tried and did not help.
- **Fix / workaround:** build on a real machine (Windows, JDK 17,
  normal internet): `./gradlew :forge:build`, then
  `:forge:runClient` / `:forge:runServer`. On this VM, use the
  documented substitute: compile-check the Forge sources with `javac`
  against the verified-symbol stubs in `forge/compile-stubs/` + real LWJGL
  3.3.1 jars, and run the JUnit suite (83 tests). That is a
  compile-check, not a Forge build — never claim otherwise.
- **Verify:** on Windows, the build produces the mod JAR and
  `runClient` boots; here, `javac` exits 0 and JUnit reports
  83/83. Full attempt log: `forge/BUILD_LOG.md`.

## 2. `/tmp` is a 512 MB tmpfs — downloads and extracts fail, files vanish

- **Symptom:** `No space left on device` extracting a JDK to `/tmp`;
  the runtime also wiped `/tmp` at least once, deleting scratch
  files (Gradle 8.5, stub sources, the M6 warm-session file
  `/tmp/m6-warm.jsonl` the M6 harness read).
- **Cause:** `/tmp` is a 512 MB tmpfs on this VM.
- **Fix / workaround:** never put large files in `/tmp`. Downloads go
  in `~/downloads/`, JDKs in `~/jdk17`, Gradle in `~/gradle-8.5`,
  verification artefacts in `~/workspace/.tmp/`. Anything a later
  step needs must live under `~/workspace/` — never under `/tmp`.
  (Small, disposable files such as a single smoke-test zip are fine
  in `/tmp`.)
- **Verify:** `df -h /tmp` shows the 512 MB limit; `ls ~/jdk17/bin/java`
  shows the working JDK.

## 3. `apt install openjdk-17-jdk` fails

- **Symptom:** `apt-get install openjdk-17-jdk` exits 100; `apt-get
  update` stuck for ~15 minutes.
- **Cause:** no space in `/tmp` for the package cache (see §2) plus a
  stalled package-list fetch.
- **Fix / workaround:** use the pre-installed Microsoft JDK 17.0.21.1
  at `/home/hatch/jdk17`:
  `export JAVA_HOME=/home/hatch/jdk17 PATH=$JAVA_HOME/bin:$PATH`.
  (A Temurin 17.0.21.1 also exists at `/home/hatch/jdk17-temurin`.)
- **Verify:** `java -version` prints `17.0.21.1`.

## 4. Smoke tests 404 on every API endpoint after regenerating an example

- **Symptom:** `GET /v1/sessions/{id}/startup` (and network/mixins/
  incidents) all return 404, even though the server is up and the
  session file exists.
- **Cause:** session UUIDs are regenerated each time an example
  session is rebuilt — the smoke script was using a stale UUID from
  an earlier build. Incident IDs (`INC-2468` etc.) are stable; session
  UUIDs are not.
- **Fix / workaround:** always read the session id fresh from the
  file you are testing, e.g.
  `python3 -c "import json; print(json.loads(open('examples/session-synthetic-incidents.jsonl').readline())['session_id'])"`,
  or list sessions via `GET /v1/sessions` first.
- **Verify:** the fresh UUID returns 200 on all four endpoints.

## 5. Startup phases show as `unobserved` (duration null)

- **Symptom:** the Startup page / API shows `process_start` and
  `jvm_init` as `unobserved` with `duration_ms: null`, and the totals
  only cover measured phases.
- **Cause:** this is by design, not a bug. Phases before the mod's
  own entrypoint cannot be timed by the mod; inventing a duration
  would be fake data. (An early M6 smoke run did carry a guessed
  `800.0 ms` for these phases — that was a bug and was fixed to
  `null`.)
- **Fix / workaround:** none needed in the product. If a total
  including pre-entrypoint phases is required, it must come from a
  watchdog/agent integration that timestamps process start — that
  integration does not exist yet.
- **Verify:** `startupStats` returns `unobserved: ["process_start",
  "jvm_init"]` and every unobserved phase has `duration_ms: null`
  (asserted in `scripts/m6-dashboard-harness.js` and
  `scripts/e2e-dom-harness.js`).

## 6. Login traffic flagged as network spam (false positive)

- **Symptom:** a session's login handshake (≈8 packets/s) trips the
  `NETWORK_SPAM` rule (>100 packets/s).
- **Cause:** the detector was counting all phases together. Login
  handshake traffic is a separate window by design.
- **Fix / workaround:** the rule counts play-phase traffic only; the
  login phase is a separate window and is never spam. Fixture T20
  covers this: handshake at 8/s is present in the same file and must
  never be counted.
- **Verify:** `python3 fixtures/T20_network_burst.py && python3
  cli/observatory.py report fixtures/out-t20.jsonl` — exactly one
  `NETWORK_SPAM`, on `fixture:spam` only.

## 7. Compatible mixin overlap reported as a "confirmed conflict"

- **Symptom:** two mixins on the same method (`@Inject` + `@Redirect`,
  same priority) were described as a conflict.
- **Cause:** overlap is an investigation indicator, not proof. Only
  redirect-vs-redirect competition, an `@Overwrite`, or a failed
  apply raises the severity — and even then the verdict is
  "investigate", never "confirmed conflict".
- **Fix / workaround:** the overlap classification in
  `core/MixinIndex` + the CLI/dashboard renderers always says
  "not a confirmed conflict" for compatible injections. Confirm a
  real conflict only with a reproduction test (remove one mixin,
  rerun). Fixture T18 covers both the compatible pair (no finding)
  and the redirect-vs-redirect pair (finding, investigate).
- **Verify:** `python3 fixtures/T18_mixin_overlap.py && python3
  cli/observatory.py report fixtures/out-t18.jsonl` — exactly one
  `MIXIN_OVERLAP`, and the word "confirmed conflict" never appears
  as a verdict.

## 8. Post-GC memory slope is noisy at 1 Hz sampling

- **Symptom:** the post-GC live-set slope on a 40 s window wobbles
  by ±2.4 MB/min, so a slope of 2.41 MB/min sits close to the 5.0
  MB/min leak threshold and a short run can flip the verdict.
- **Cause:** 1 Hz samples with ~3 MB sample noise give a slope
  standard error of ~2.4 MB/min over a 40 s post-warmup fit — the
  5.0 MB/min threshold is only ~2 SE. This is a measurement-precision
  limit, documented in `scripts/SMOKE.md`.
- **Fix / workaround:** do not trust a slope from a short window.
  Use longer runs (the B12 scenario runs 30–60 min), more comparable
  post-GC samples, and treat a slope near the threshold as
  inconclusive rather than a leak. The CLI reports the sample count
  and the fit window alongside the slope for exactly this reason.
- **Verify:** the memory example reports slope 2.411 MB/min over 61
  comparable samples — below threshold, correctly not a finding.

## 9. Lab runner compares non-comparable runs without complaint

- **Symptom:** `lab/runner.py --baseline A --candidate B` produces a
  verdict even when A and B used different seeds, durations or
  settings — a meaningless comparison that looks like a result.
- **Cause:** the runner has no comparability check (known gap, found
  while building T30). It compares whatever two sessions it is given.
- **Fix / workaround:** until the runner gains the check, the
  operator must refuse non-comparable comparisons: same scenario,
  same seed, same duration, same settings. Fixture T30 enforces this
  itself (a candidate with seed 999 vs baseline seed 1337 is excluded
  and recorded as excluded).
- **Verify:** `python3 fixtures/T30_baseline_candidate.py` — the
  other-seed candidate is reported as `non_comparable_excluded`.

## 10. API server token never arrives when stdout is piped

- **Symptom:** a script that starts `dashboard/api_server.py` as a
  subprocess and reads its stdout for the session token hangs
  forever — the server is up, but no line arrives.
- **Cause:** Python buffers stdout when it is piped, so the
  "Session token …" line sits in the buffer. (Hit while building
  T32.)
- **Fix / workaround:** start the server with `python3 -u`
  (unbuffered), or read the token from a file / the server log
  instead of a pipe.
- **Verify:** with `-u`, the token line arrives within a second and
  the T32 checks complete (9/9).

## 11. `incidents export` without `--out` crashes with a traceback

- **Symptom:** `observatory incidents export INC-2468 --session <f>`
  (no `--out`) raised an uncaught `TypeError` traceback instead of a
  clean error.
- **Cause:** the export path assumed `--out` was always present.
- **Fix / workaround:** fixed in M6 — missing `--out` now exits 2
  with a usage error; unknown incident id exits 1.
- **Verify:** run both cases; both exit cleanly with a message on
  stderr, no traceback.

## 12. Lab `no_crash_incident` was blind to M6 incident types

- **Symptom:** scenario B17 (crash/freeze/OOM) passed its
  `no_crash_incident` invariant even when the candidate session
  contained `incident.crash` events.
- **Cause:** the invariant only matched the legacy generic `incident`
  type, not the M6 `incident.*` types.
- **Fix / workaround:** fixed in M6 — the invariant now matches
  `incident.*` (crash) plus the legacy type.
- **Verify:** `python3 lab/runner.py --scenario scenarios/B17.json
  --baseline fixtures/out-b17-baseline.jsonl --candidate
  fixtures/out-b17-candidate.jsonl` — overall PASS with the
  invariant correctly evaluated.

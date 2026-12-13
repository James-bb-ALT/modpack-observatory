# Modpack Observatory

## Desktop 0.1.1

Run `scripts/observatory-desktop.pyw` with Python and pywebview. The desktop
checks every two seconds for new events in Modrinth profiles under
`%APPDATA%/ModrinthApp/profiles`, detected game directories and local
`sessions/` (override with `OBSERVATORY_SESSIONS_DIR`). Forge 0.1.0 starts
automatic recording on local world load. Choose an earlier recording in
the session list or click **Acompanhar** to follow the newest again.
History reads the original files in place. Deleting them removes history.

Observability, profiling, diagnostics, failure reproduction and fix
validation for Minecraft Java 1.20.1 / Forge 47.x modpacks — task manager +
frame debugger + flight recorder + profiler + crash analyzer + benchmark
runner + regression laboratory, with one common event model.

> **Status (2026-12-09, atualizado com M4, M5, M6 e M7): working vertical
> slice, M0–M2 partial, M3/M4/M5/M6/M7 partial, todas as 26 regras de
> diagnóstico implementadas, 17 páginas do dashboard a renderizar dados
> reais, lab com 18/18 cenários e MCP read-only.** Core testado (143/143
> + 85/85 + 160/160 + 133/133), Forge 83/83 testes unitários, CLI /
> watchdog / dashboard / lab testados em sessões sintéticas, o mod Forge
> 1.20.1 com os símbolos da API verificados contra binários reais — mas
> **nenhum JAR Forge foi construído nesta VM** (sandbox bloqueia a rede
> Java; ForgeGradle não resolve) e **nada foi corrido dentro do
> Minecraft nem numa GPU real**. Ver [FINAL_REPORT.md](FINAL_REPORT.md)
> e `docs/ROADMAP.md`.

## Quickstart (this machine / Linux)

```bash
# Core (needs JDK 17; on this VM: /home/hatch/jdk17)
export JAVA_HOME=/home/hatch/jdk17 PATH=$JAVA_HOME/bin:$PATH
bash scripts/test-core.sh        # builds core + runs 143 tests
bash scripts/build-core.sh       # core/build/libs/observatory-core-0.1.0.jar

# CLI (Python 3.12+, stdlib only)
python3 cli/observatory.py doctor
python3 cli/observatory.py report examples/session-synthetic-t01.jsonl
python3 cli/observatory.py --help

# Dashboard (static, offline) + local API (loopback only)
bash scripts/serve-dashboard.sh  # http://127.0.0.1:8931
python3 dashboard/api_server.py  # prints a random session token

# Watchdog (needs a live game PID; smoke-tested against sleep)
bash scripts/run-watchdog.sh --help
```

## First command on a real machine (Windows, JDK 17, internet)

```bash
./gradlew :forge:build        # Forge 1.20.1-47.2.0 mod JAR (reobfuscated)
./gradlew :forge:runClient    # clean Forge client with the mod
./gradlew :forge:runServer    # dedicated server (no client classes load)
```

## Layout

| Path | What it is |
|---|---|
| `core/` | Pure Java 17, stdlib only: events, ring buffer, percentiles, aggregation, diagnostic rules, Perfetto export, redaction, config |
| `forge/` | Forge 1.20.1 mod (`observatory`, 0.1.0): events-based frame/tick/memory tracking, `/observatory` commands, HUD, configs; zero mixins |
| `watchdog/` | External process monitor: PID+start-time, heartbeat, durable writer, crash bundles |
| `cli/` | `observatory` CLI: doctor, sessions, capture, report, inspect, compare, export, benchmark, bisect, watch |
| `dashboard/` | Static offline dashboard (15 pages) + loopback API server (`/v1/*`, token-gated writes) |
| `lab/` | Benchmark scenarios (B01–B06, B09, B18) + dependency-aware bisect (ddmin) |
| `fixtures/` | Synthetic fault fixtures T01/T02/T03/T06/T12/T13 (labelled synthetic, never production data) |
| `schemas/` | Event contract v1 (JSON Schema), example session, OpenAPI |
| `docs/` | Audit, references, architecture, ADRs, user guide (pt-BR), security, compatibility, known limitations, roadmap |

## Principles

- Observational by default: no auto-fixes, no silent autotuning, no config
  changes to other mods. Offline/local by default, loopback only.
- Absence of data is never zero: the UI/API distinguish `not available`,
  `disabled`, `unsupported`, `not measured`, `estimated`, `sampled`,
  `measured`.
- Licences respected: no third-party code copied. Upstream audit in
  `docs/REFERENCES.md`; Framewatch has no public code — no parity claimed.

## Docs

- Final report: [FINAL_REPORT.md](FINAL_REPORT.md)
- User guide (pt-BR): `docs/USER_GUIDE.md`
- Roadmap / status per milestone: `docs/ROADMAP.md`
- Known limitations: `docs/KNOWN_LIMITATIONS.md`
- Original prompt: `docs/PROMPT_ORIGINAL.md`

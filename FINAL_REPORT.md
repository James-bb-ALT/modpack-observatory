# Relatório final — Modpack Observatory (fatia 2026-12-09)

**Data:** 09/12/2026, trabalho executado na madrugada (02:46–03:30 -03).
**Repositório local:** `~/workspace/modpack-observatory/` (git init feito,
**nada commitado e nada enviado ao GitHub** — o commit/push é contigo,
depois de leres este relatório; comandos no fim).
**Prompt executado:** `docs/PROMPT_ORIGINAL.md` (o ficheiro que enviaste,
guardado no repo).

## Resumo em 30 segundos

A aplicação existe e funciona fora do Minecraft: núcleo Java testado
(143/143), CLI + watchdog + dashboard + lab a funcionar com sessões
sintéticas, e o mod Forge 1.20.1 escrito por completo com os símbolos da
API verificados contra os binários reais. **O que falta é o passo que só
uma máquina real consegue dar: compilar o mod Forge e correr dentro do
Minecraft.** Nesta VM o sandbox bloqueia a rede dos processos Java e o
ForgeGradle não consegue baixar as dependências — tentei de várias
formas, documentei tudo em `forge/BUILD_LOG.md`, e não inventei nenhum
JAR. Não é "100% completo" e este relatório não diz que é.

## O que foi entregue (verificado por mim, não só pelos agentes)

| Parte | Estado | Evidência que eu próprio confirmei |
|---|---|---|
| `core/` — Java 17, só stdlib: eventos, ring buffer, percentis (p50/p95/p99/p99.9, 1%/0.1% low), agregação self/inclusive, 11 regras de diagnóstico, export Perfetto, redacção, config (Off/Passive/Standard/Investigation/DeepTrace) | implementado + testado | `bash scripts/test-core.sh` → **CoreTests: PASS=143 FAIL=0**; `scripts/build-core.sh` gera `observatory-core-0.1.0.jar` (52.899 bytes) |
| `forge/` — mod 1.20.1/Forge 47.2.0, 8 classes comuns + 4 de cliente, `mods.toml`, lang en_us/pt_br, comandos `/observatory`, HUD, configs; **zero mixins** (só eventos Forge) | implementado, não compilado como mod | Re-corri os testes: `StatsTest` **5/5 PASS** (JUnit 1.10.1, contra stubs da API Forge em `~/workspace/.tmp/javacheck` — não é o Forge real). Símbolos Forge/Minecraft verificados com `javap` nos binários 47.2.0 |
| `watchdog/` + `cli/` — monitor externo (PID+start-time, heartbeat, crash bundles), CLI com 17 subcomandos, `report`/`compare`/`export`/`bisect plan`/`benchmark run` | implementado + testado (sintético) | `doctor` OK; `report` na sessão sintética T01 encontra **FRAME_SPIKE 80 ms** na Render thread, p99 19,65 ms, max 80 ms; T03→TICK_SLOW, T06→ALLOCATION_CHURN sem falso leak, T12→WORLDGEN_HOT, T13→DUPLICATE_WORLDGEN (ver `scripts/SMOKE.md`) |
| `dashboard/` — 17 páginas, estático e offline, + API local loopback com token | parcial, testado (DOM harness) | Servido e `curl`: index/app.js/styles.css **HTTP 200**; todas as 17 páginas renderizam dados reais de sessão (flamegraph incluído); E2E por DOM harness **110/110 PASS + 1 BLOCKED** (sem browser nesta VM) |
| `lab/` — cenários B01–B18 + bisect ddmin + MCP read-only | parcial, testado (sintético) | `benchmark run-all`: **18/18 PASS**; `bisect run --dry-run` converge para `["examplelib", "examplemod-c"]`; MCP harness **22/22 PASS** |
| `docs/` + `schemas/` — auditoria, referências, arquitectura, 6 ADRs, guia pt-BR, segurança, compatibilidade, limitações, roadmap, matriz de compatibilidade, feature status, test plan, troubleshooting | feito | Schema validado (jsonschema 4.10.3, 3/3 exemplos passam); 10 fontes prioritárias auditadas com commit/licença |
| Fixtures sintéticas T01/T02/T03/T06/T12/T13 | feito | Sessões `.jsonl` marcadas `synthetic: true`, separadas de dados reais |

**Totais (atualizado com M4, M5, M6, M7 e M8):** ~31.000 linhas de
código (Java + Python + JS + CSS + HTML), 777 ficheiros no repo
(excluindo `dist/` e build outputs). Roadmap
reconciliado em `docs/ROADMAP.md`: M0 parcial, M1 parcial, M2 parcial,
M3/M4/M5/M6/M7 parcial, M8 parcial, **todas as 26 regras de diagnóstico
implementadas**. Falta sobretudo a validação em jogo real e o bundle de
lançamento (ver M8 abaixo).

## Testes — resultado real

| Suite | Resultado |
|---|---|
| Core (JUnit-free harness) | **143/143 PASS** — re-executado por mim |
| Forge StatsTest (JUnit 5) | **5/5 PASS** — re-executado por mim (contra stubs, ver acima) |
| CLI / watchdog / dashboard / lab (smoke, `scripts/SMOKE.md`) | **PASS** em todos os comandos listados (doctor, report, inspect, compare, export zip, bisect plan, benchmark B03, watchdog `--once` e kill de `sleep`, API 200/401/404) |
| ForgeGradle `:forge:build` | **FAIL — bloqueado** (ver abaixo) |
| Qualquer teste dentro do Minecraft | **não executado** — sem Minecraft/Forge/GPU nesta VM |
| Dashboard em browser real (E2E) | **não executado** — só servir + curl + `node --check` |
| Perfetto UI com export real | **não validado** — export estruturalmente válido, nunca aberto na UI |

## Bloqueios (o que te impede de usar já, e o que fazer)

1. **Build Forge bloqueado nesta VM.** O sandbox intercepta TCP de
   processos Java (`other_tcp: Deny`); o ForgeGradle 6.0.21 não resolve
   nem o POM. Tentámos: apt JDK (falhou por `/tmp` cheio — instalei o
   Microsoft JDK 17.0.21.1 em `~/jdk17`, a funcionar), Gradle 8.5,
   relay proxy (0 conexões chegaram). Detalhe completo em
   `forge/BUILD_LOG.md`. **Primeiro comando na tua máquina Windows
   (JDK 17 + internet): `./gradlew :forge:build`**, depois
   `:forge:runClient` / `:forge:runServer`.
2. **Sem instância Forge/Minecraft/modpack nesta VM.** Não há baseline,
   nem B18 (overhead), nem validação em jogo. Precisas de inventariar o
   modpack real (modlist + versões + SHA-256) no Windows antes dos
   adapters M4 — há ambiguidade real: existem **dois** ports C2ME-Forge
   distintos e o do apêndice não foi confirmado.
3. **Sem GPU.** Tudo o que é GPU/VRAM está marcado `not measured`.
4. **Licenças por resolver antes de reutilizar código:** Crash
   Assistant, OpenGLDebug, MCTest, TaskManager (ver
   `docs/REFERENCES.md`). Nada foi copiado; Framewatch não tem código
   público — nenhuma paridade foi declarada.

## M4 — Worldgen / LOD / entidades (implementado 2026-12-09, fatia sintética)

- **Core:** `Worldgen` (12 estágios ChunkStatus verificados no mojmap
  1.20.1), `FeatureCost`/`WorldgenAggregation`, `DuplicateDetector` (só
  duplicado EXECUTED; coalesced/retry são controlos negativos),
  `TicketTracker` (grace period 5 min, spawn/forceload protegidos),
  `CompletenessVerifier` (políticas FULL / LOD_APPROXIMATION /
  FAST_PATH — ganhar chunks/s a omitir FEATURES dá FAIL),
  `LodPipeline` (fluxo genérico request→render, sem API inventada),
  `EntityStats`, `Heatmap`, `WorldgenRules` (LOD_BACKLOG, REBUILD_STORM,
  CHUNK_TICKET_LEAK, WORLDGEN_HOT). Testes: **143/143 + 85/85 PASS**,
  re-executados pelo agente principal.
- **Forge:** `WorldgenTracker`/`FeatureTracker`/`TicketTracker`/
  `EntityTracker` (eventos Forge reais, verificados com `javap`),
  adapters por reflexão para DH, SuperChunk, C2ME (`PARTIAL` se
  instalado, sem chamadas à API) e stubs `UNTESTED` para DH Turbo e
  Branched (mod id não adivinhado); comandos `/observatory worldgen
  status|heatmap|tickets|completeness`; HUD com chunks/s e backlog LOD.
  Testes unitários: **20/20 PASS** (re-executados pelo agente
  principal, contra stubs — não é compile Forge real).
- **CLI/dashboard/lab:** `report` com secções Worldgen/Entities (8
  findings na sessão sintética, incluindo WORLDGEN_HOT 120 ms e
  CHUNK_TICKET_LEAK); `worldgen --baseline` (T14 FULL FAIL exit 3,
  LOD PASS exit 0 — verificado); `heatmap`; API
  `/v1/sessions/{id}/worldgen` e `/entities` (200, paginadas —
  verificadas); páginas Worldgen e Entities do dashboard a renderizar
  dados reais (heatmap, waterfall por estágio, rankings); cenários
  B05/B07/B10/B11; fixtures T14/T15/T16/T19 com controlos negativos.
- **Por fazer no M4:** correr em jogo real; verificar APIs reais de
  DH/SuperChunk/C2ME (nenhum instalado aqui); per-feature timing em
  jogo (capability gap documentado — sem hook Forge seguro).

## M5 — Memória / GPU (implementado 2026-12-09, fatia sintética)

- **Core:** `MemoryStats` (post-GC só entre amostras comparáveis, RSS
  nunca confundido com heap), `HeapHistogram` (parsers jcmd/CSV, diff),
  `RetainedAnalysis` (import `observatory-retained-v1`, dominators e
  paths to GC roots; sem import = `not measured`), `LifecycleTracker`
  (WeakReference + ReferenceQueue, sem strong ref — testado),
  `NativeMemory` (parser NMT, reconciliação RSS/heap/nativo com resto
  explícito), `GlLedger` (estimativas com mipmaps, órfão vs reload),
  `GpuMetrics` (timer queries atrasadas, nunca bloqueantes; CPU vs GPU
  separados), `MemoryRules` (NATIVE_GROWTH, GL_RESOURCE_LEAK,
  LEAK_SUSPECT_LIFECYCLE), `HeapDump` (guarda: opt-in, preflight,
  cooldown, quota). Testes: **143/143 + 85/85 + 160/160 PASS**,
  re-executados pelo agente principal.
- **Forge:** `MemoryTracker` alargado (GC causes, RSS Linux, NMT
  status), `LifecycleWatcher`, `HeapDumpGate`, `GlLedgerTracker` e
  `GpuTimerQueries` (cliente; LWJGL 3.3.1 verificado com `javap`),
  adapters Embeddium/Oculus por deteção de mod id, comandos
  `/observatory memory status|histogram|leaks|dump` e
  `/observatory gpu status|ledger`, HUD com post-GC, RSS, GPU ms e
  ledger. Testes unitários: **48/48 PASS** (re-executados pelo agente
  principal, contra stubs + LWJGL real — não é compile Forge real).
- **CLI/dashboard/lab:** páginas Memory e GPU/Render a renderizar dados
  reais; `report` com secções Memory/GPU (5 findings na sessão
  sintética: ALLOCATION_CHURN, HEAP_RETENTION probable, 3×
  GL_RESOURCE_LEAK); `memory` (sessão como argumento posicional) e
  `gpu` (3 órfãos exatos, p95 GPU 15,4 ms, cobertura 0,5 —
  verificados); API `/memory` e `/gpu` (200); cenários B12–B15 com
  gates de memória (B12 PASS; FAIL desenhado em slope/órfãos);
  fixtures T07–T11/T28 com controlos negativos.
- **Por fazer no M5:** jogo real, GPU real (RTX 3080), heap dump real +
  MAT, sensores NVML/WDDM, import direto de `.hprof`.

## M6 — Startup / rede / I/O / mixins / incidentes (implementado 2026-12-09, fatia sintética)

- **Core:** `Startup` (18 fases, `unobserved` antes do entrypoint,
  cold-vs-warm), `NetworkIo` (payload-free por construção — o
  `recordPacket` nem sequer aceita payload), `MixinIndex` (import
  `observatory-mixin-index-v1`, 5 tipos de overlap, veredicto sempre
  INVESTIGATE), `EventBusProfile` (ranking, leak com grace period),
  `Incident` (12 tipos, timeline T-minus, black box 60–120 s,
  cause-chain com nested/suppressed/mixin, gap de kill nativo,
  OOM sem alocações), `EvidenceRef`, `M6Rules` — **as 9 regras que
  faltavam, completando as 26 da tabela §4.11** (CPU_BOTTLENECK,
  GPU_BOTTLENECK, LOCK_CONTENTION, DEADLOCK, OVERSUBSCRIPTION,
  IO_STALL, NETWORK_SPAM, MIXIN_OVERLAP, CRASH_CAUSE). Testes:
  **143/143 + 85/85 + 160/160 + 133/133 PASS**, re-executados pelo
  agente principal.
- **Forge:** `StartupTracker`/`StartupWaterfall`, `NetworkTracker`/
  `PacketStats`, `IoTracker`/`IoStats`, `EventBusProfiler`,
  `MixinIndexCollector`/`MixinIndex`, `IncidentRecorder`/
  `IncidentRing` (heartbeat de freeze, thread dumps com rate limit,
  nunca mata o jogo); comandos `/observatory startup|network|mixins
  [target]|incidents [list|show]`; HUD alargado. Testes unitários:
  **83/83 PASS** (re-executados pelo agente principal, contra stubs +
  LWJGL real — não é compile Forge real).
- **CLI/dashboard/lab:** páginas Startup (waterfall), Network/I/O,
  Mixins/Events e Incidents a renderizar dados reais; `report` com 12
  findings na sessão sintética (DEADLOCK confirmed, CRASH_CAUSE
  probable ×2 + suspected ×1, MIXIN_OVERLAP suspected — nunca
  "confirmed conflict"); `incidents list/show/export` — export zip
  verificado (manifest, findings, timeline 1.864 eventos, logs,
  session, summary; sem .hprof); API `/startup`, `/network`,
  `/mixins`, `/incidents` (200); cenário B17; fixtures T18/T20–T25
  com controlos negativos (T20 sem payload, T24 sem CRASH_CAUSE).
- **Por fazer no M6:** jogo real, configs de mixin reais, tráfego de
  pacotes real, crash reports reais.

## M7 — Benchmark Lab / bisect / UI / MCP (implementado 2026-12-09, fatia sintética)

- **Lab:** os 18 cenários B01–B18 completos (B08 e B16 criados);
  `lab/run_all.py` + `observatory benchmark run-all` — **18/18 PASS**
  em pares sintéticos determinísticos (re-executado pelo agente
  principal); artefactos de comparação em `examples/lab-runs/`.
- **Bisect:** ddmin dependency-aware (`required_closure`, subsets sem
  dependência = INVALID, nunca uma reprodução); `bisect run --dry-run`
  converge para exatamente `["examplelib", "examplemod-c"]` (13
  testes, 6 INVALID skips — re-executado pelo agente principal).
- **MCP read-only:** `lab/mcp_server.py` (stdio JSON-RPC 2.0, 5 tools
  só de leitura, recursos `observatory://…`); harness **22/22 PASS**
  (re-executado pelo agente principal); nenhum cliente MCP real se
  ligou ainda.
- **Dashboard:** **17 páginas, todas a renderizar dados reais** —
  flamegraph (SVG, click-to-zoom, thread lanes, lock/wait, async
  flows), Timeline com time range partilhado, Comparison com 5 gates,
  Benchmark Lab e Bisect com carregamento de artefactos, Settings com
  5 perfis; harness M7 **76/76** + M6 **65/65 PASS** (re-executados).
- **Evidência:** fixtures T29–T32 segundo a tabela §8.2 do prompt
  (bisect-dependency, baseline/candidate, clock offset, API safety)
  e T33–T36 (reproducibilidade, comparação, convergência do bisect,
  MCP); `docs/TEST_PLAN.md` (matriz T01–T36) e
  `docs/TROUBLESHOOTING.md` (12 entradas de falhas reais); E2E por
  DOM harness **110/110 PASS + 1 BLOCKED** — não há browser nesta VM,
  por isso o E2E real com Playwright continua pendente.
- **Por fazer no M7:** E2E real no browser, runs reais no jogo,
  fixtures T04/T05/T17/T26/T27, integração MCMark/MCTest.

## M8 — Endurecimento / lançamento (2026-12-09, atualizado pelo agente
principal com os números medidos)

- **Matriz de compatibilidade:** `docs/COMPATIBILITY.md` reescrita
  como matriz real — versões medidas nesta VM (Linux kernel
  7.0.0-56-generic, Microsoft JDK 17.0.21.1, Python 3.12.3, Node
  v24.22.1), cada célula `verified` / `untested` / `blocked` /
  `unsupported` com a evidência ou o comando exato que a verificaria;
  tabela de adapters (DH/SuperChunk/C2ME/Embeddium/Oculus: deteção
  apenas, nenhuma API real chamada).
- **Feature status completo:** `docs/FEATURE_STATUS.md` — todas as
  features M0–M8 com estado e ponteiro de evidência, incluindo a
  secção "Claims downgraded in M8" (7 itens corrigidos: header do
  USER_GUIDE, JDK no COMPATIBILITY.md, ADR 0005, "Next steps" 5–6,
  números desatualizados deste relatório, referência stale no SMOKE.md
  ao `out-t31-manifest.json`, overhead continua a ser meta e não
  medição).
- **ADRs:** 0005 atualizado (17 páginas, flamegraph feito em JS
  estático); **0006-release-scope** — a 0.1.0 é uma fatia de código
  (source-only, evidência sintética), não um mod distribuível.
- **Guia do utilizador:** secção 13 ("Correr a partir do release
  bundle" — comandos exatos e testados) e secção 14 ("O que fazer no
  Windows primeiro"); header corrigido (já não diz que nada está
  implementado).
- **Overhead / soak (ambiente mínimo, NÃO em jogo):** medidos nesta VM
  (Linux, 4 vCPU partilhados, 7.997 MB RAM, JDK 17.0.21.1) e registados
  em `docs/PERFORMANCE.md` + `examples/benchmarks/overhead-2026-12-09.json`:
  suite de testes core 29,3 s média; ingestão de agregação 4,75 M
  spans/s média (mínimo conservador ~0,67 M/s — 3 ordens acima de
  qualquer taxa plausível em jogo); CLI `report` 0,62 s / 32,4 MB RSS
  na sessão de incidentes (2.471 eventos) e 21,6 s / 599 MB RSS numa
  sessão sintética de 60 min (295.323 eventos — o report guarda a
  sessão toda em memória, ~2 KB/evento); API 107 ms média (p95 189 ms)
  — dominada por re-parse da sessão a cada pedido (gargalo real,
  correção não implementada); watchdog 16,4 MB RSS / ~0,08 CPU-s em
  60 s vs 2,0 MB do `sleep` sozinho. **Soak offline 600 s: PASS**
  (61.801 eventos, 0 dropped, 0 corruptos, slope de RSS na segunda
  metade 0,0 MB/min). Isto **não** é overhead em jogo: o B18 real
  (Off vs Passive/Standard/Investigation, meta 1% em frametime
  p50/p95/p99 + MSPT) e o soak 30–60 min em jogo continuam por fazer
  no Windows — passos exatos em `scripts/run-b18-windows.md`.
- **Release bundle / SHA-256:** **existe** — `scripts/package-release.sh`
  constrói `dist/modpack-observatory-0.1.0-source.tar.gz` (271 ficheiros)
  e `-bundle.tar.gz` (273 ficheiros), cada um com `SHA256SUMS` +
  `manifest.json` (git status registado honestamente como
  uncommitted); source byte-reprodutível com `SOURCE_DATE_EPOCH`
  (verificado); o bundle não é (o jar core embute timestamps de
  compilação — documentado em `docs/RELEASE.md`). **Release smoke:
  PASS 9/9**, re-executado pelo agente principal a partir do repo
  (core, Forge 83/83, CLI, API, dashboard, E2E DOM, MCP, lab, schemas)
  — incluindo os testes Forge, que voltaram a correr porque a árvore
  de stubs foi reconstruída em `forge/compile-stubs/` (120 ficheiros,
  51 com símbolos verificados via javap, 70 UNVERIFIED) depois de se
  perder no `/tmp`. Sem JAR Forge no bundle (build bloqueado), sem
  release no GitHub (ver ADR 0006). O CI existe mas **nunca correu**.
- **Por fazer no M8:** overhead e soak no Windows, matriz runtime no
  Windows, E2E real no browser, release no GitHub.

## O que NÃO foi feito (para não haver surpresa)

A validação em jogo real de todos os milestones continua pendente.
Falta ainda: E2E real no browser; adapters Spark/JFR; MCMark/MCTest;
soak 30–60 min em jogo; medição de overhead real em jogo (B18);
release no GitHub. Tudo isto está marcado `not implemented`
no roadmap e em `docs/FEATURE_STATUS.md`, com o próximo passo indicado.

## Para subires ao GitHub (depois de reveres)

O repo está em `~/workspace/modpack-observatory/`, com `.gitignore`
(builds, caches, sessões, dumps). Não há remote configurado — cria o
repo no GitHub (nome provisório `modpack-observatory`, verifica colisões)
e corre:

```bash
cd ~/workspace/modpack-observatory
git add -A
git status            # revê a lista; não deve haver .gradle/, build/ nem segredos
git commit -m "feat: Modpack Observatory 0.1.0 — working slice (core tested, Forge source, CLI/watchdog/dashboard/lab)"
git remote add origin https://github.com/James-bb-ALT/modpack-observatory.git
git push -u origin main
```

Se preferires, eu faço o commit local e preparo o push quando disseres —
mas não envio nada sem a tua ordem explícita.

## Próximos passos sugeridos (por ordem)

1. `./gradlew :forge:build` + `runClient`/`runServer` no Windows.
2. Instância limpa Forge 1.20.1 + baseline (B01–B03, B18).
3. Inventário do modpack real (resolve a ambiguidade C2ME e verifica as
   APIs reais dos adapters M4).
4. Abrir um export Perfetto real na UI do Perfetto.
5. M8 restante: overhead/soak no Windows (B18), bundle de lançamento
   + SHA-256, E2E real no browser (Playwright) + runs reais dos
   cenários B01–B18.

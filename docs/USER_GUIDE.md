# GUIA DO USUÁRIO — Modpack Observatory

> **Status: 2026-12-09 (M8) — fatia 0.1.0.** O núcleo Java, a CLI, o
> watchdog, o lab, o servidor MCP e o dashboard estão implementados e
> testados com sessões sintéticas (ver `docs/FEATURE_STATUS.md`). O
> **mod Forge está escrito por completo mas nunca foi compilado nem
> corrido dentro do Minecraft** — não há JAR para baixar ou instalar
> ainda. As secções marcadas "(planejado — sem JAR ainda)" dependem
> desse primeiro build no Windows (§14). Comandos e caminhos sem essa
> marca foram testados nesta VM e funcionam hoje.

## 1. O que é o Modpack Observatory

Uma plataforma de observabilidade para modpacks Minecraft Java 1.20.1
(Forge 47.x, Java 17): um "gerenciador de tarefas + depurador de frames +
gravador de voo + profiler + analisador de crashes + laboratório de
benchmarks". Ela responde qual mod/método/thread está associado a um
problema, quanto custa, o que aconteceu antes/durante/depois de um frame
lento, travamento ou crash, e como reproduzir e exportar a evidência.

Ela é **observacional por padrão**: não aplica correções automáticas, não
altera configs de outros mods e não faz upload de nada sem a sua
autorização. Funciona offline, em modo local.

## 2. Requisitos

| Item | Requisito |
|---|---|
| Minecraft | Java Edition 1.20.1 |
| Loader | Forge 47.x (recomendado 47.4.0; ver `docs/COMPATIBILITY.md`) |
| Java | 17 |
| Sistema | Windows (prioritário) ou Linux; servidor dedicado também suportado |
| Hardware de referência | Ryzen 7 5700X, RTX 3080 10 GB, 32 GB RAM (o projeto também roda em máquinas menores, com coleta reduzida) |
| Disco | 2 GiB livres para traces rotativos (dumps separados, opcionais) |

## 3. Instalação (planejado — sem JAR ainda)

1. Baixe o JAR do Observatory para a versão do Forge 1.20.1 (distribuição
   ainda não publicada — ver `docs/ROADMAP.md`, M8).
2. Coloque o JAR na pasta `mods/` da instância. **Use uma cópia da
   instância, nunca a original**, até validar o comportamento.
3. Inicie o jogo normalmente. O Observatory inicia em modo **Passive**
   (coleta leve: contadores de frame/tick, GC, memória, heartbeat).
4. Para o servidor dedicado, o mesmo JAR funciona sem as classes de
   cliente (elas nunca são carregadas no servidor).

Não é necessário instalar Spark, Observable ou qualquer outro profiler
para o modo básico funcionar. Eles são opcionais e complementares.

## 4. Modos de coleta

| Modo | O que coleta | Custo esperado (meta, a medir) |
|---|---|---|
| `off` | Nada (hooks desligados) | ~baseline |
| `passive` (padrão) | Frame/tick, GC, memória, heartbeat, caixa-preta compacta | <1% |
| `standard` | + amostragem de CPU, agregados por subsistema/mod, filas | <3% |
| `investigation` | + amostragem fina, traces selecionados, queries GL, hooks direcionados | <10% |
| `deep-trace` | Instrumentação estreita, com duração limitada | variável; o custo é informado |

Os percentuais são **metas de projeto, não medições**. A medição real
será feita no benchmark B18 e publicada no relatório de overhead.

## 5. Comandos in-game (planejado — sem JAR ainda)

Comandos com namespace `/observatory` (permissão de operador para
operações no servidor):

| Comando | O que faz |
|---|---|
| `/observatory status` | Estado atual, modo, sessão, coletores ativos e limitações |
| `/observatory start` | Inicia uma sessão de captura |
| `/observatory stop` | Para a sessão |
| `/observatory mark <texto>` | Marca um ponto na timeline |
| `/observatory snapshot` | Captura os últimos N segundos |
| `/observatory export` | Exporta o pacote de evidências (`session.zip`) |
| `/observatory profile` | Inicia/parar profiling (modo investigation, com aviso de custo) |
| `/observatory incident` | Mostra o último incidente registrado |
| `/observatory open` | Abre o painel local no navegador |
| `/observatory help` | Lista os comandos |

## 6. Overlay in-game (planejado — sem JAR ainda)

Tecla configurável (sem colisão obrigatória) abre o HUD compacto: FPS,
frametime (sparkline + marcadores de GC), 1%/0.1% low, MSPT/TPS, CPU do
processo, GPU/VRAM quando disponíveis, heap/RSS, taxa de alocação, filas
de worldgen/DH, eventos descartados e status da gravação. Atualização a
2–5 Hz. Ações caras (heap dump, Deep Trace) exigem confirmação explícita.

## 7. Dashboard local

O dashboard é estático e offline (ver ADR 0005): 17 páginas, todas a
renderizar dados reais de sessão (M7). Sem o jogo, abre-se uma sessão
sintética ou gravada com o file picker; com o jogo rodando,
`/observatory open` abre o painel local no navegador (somente
`127.0.0.1`, com token de sessão) — **esta segunda parte é planejada,
sem JAR ainda**. Páginas: Overview, Frame Inspector, Timeline,
CPU/Threads, Mods, Memory, Worldgen, Entities/Ticks, GPU/Render,
Network/I/O, Startup, Mixins/Events, Incidents, Performance/Comparison,
Benchmark Lab, Bisect, Settings. Traces detalhados podem ser exportados
para o Perfetto (`ui.perfetto.dev`, local, sem upload).

## 8. CLI

Todos estes comandos foram testados nesta VM (ver `scripts/SMOKE.md`):

```text
observatory doctor            # verifica ambiente, Java, Forge, coletores
observatory sessions list     # lista sessões gravadas
observatory capture           # inicia captura a partir da CLI
observatory report <sessão>   # relatório legível (texto/JSON)
observatory inspect <sessão>  # inspeciona frames, stacks, chunks
observatory compare <a> <b>   # compara baseline vs candidato
observatory export <sessão>   # exporta session.zip / incident.zip
observatory benchmark run     # executa cenário B01–B18
observatory bisect plan/run   # planeja/executa isolamento de mods
observatory watch             # acompanha um processo autorizado
```

Todos os comandos têm `--help`, saída JSON legível por máquina e códigos
de saída documentados. Logs vão para stderr.

## 9. Benchmark Lab e isolamento de mods

Cenários reproduzíveis B01–B18 (boot, criação de mundo, idle, voo em
chunks existentes/novos, floresta densa, vilas/NPCs, estruturas, shaders,
DH on/off, sessões longas, troca de dimensão, reloads, multiplayer,
crash sintético, overhead do profiler). Os 18 cenários passam em pares
sintéticos (`lab/run_all.py` — 18/18 PASS); **runs reais no jogo ainda
não existem**. O isolamento (`bisect`) trabalha sempre numa **cópia**
da instância, nunca na original, e preserva o manifesto exato (mods +
SHA-256, configs, seed, JVM args). Resultados: PASS / FAIL / INVALID /
INCONCLUSIVE / TIMEOUT.

## 10. Privacidade e segurança

- Nada é enviado para lugar nenhum sem a sua autorização. O Observatory
  opera offline por padrão.
- A API local só escuta em `127.0.0.1`, com token aleatório por sessão.
- Exports redigem dados sensíveis por padrão; o relatório de redação
  acompanha o pacote.
- Heap dumps **não** entram no pacote padrão (só com opt-in explícito),
  porque dumps brutos não são anonimizáveis de forma confiável.
- Nunca use credenciais de launcher, tokens OAuth ou senhas nos logs.
- Veja `docs/SECURITY.md` para o detalhe.

## 11. Solução de problemas (planejado)

| Sintoma | O que verificar |
|---|---|
| O jogo não inicia com o mod | Remova o JAR e teste a instância limpa; verifique Java 17 e Forge 47.x; veja `latest.log` |
| Nenhum dado de GPU | Esperado em servidor dedicado (sem contexto GL) ou sem suporte a timer queries; o painel mostra `not measured`, não zero |
| Atribuição mostra `unknown` | Normal para código compartilhado/vanilla/JDK/Forge; veja a cobertura % antes de concluir algo |
| Frames com picos no warmup de shaders | Separe warmup de gameplay; o detector de spikes trata warmup/menu separadamente |
| Sessão sem dados após crash | Veja o relatório do incidente: os últimos segundos podem ter se perdido; o manifesto registra a lacuna |

## 12. Desinstalação

Remova o JAR da pasta `mods/` e apague `config/observatory-*` se quiser
remover as configurações. As sessões gravadas ficam em
`<instância>/observatory/sessions/` (caminho planejado) e podem ser
apagadas manualmente. O Observatory nunca apaga saves, configs ou mods
de outros projetos.

## 13. Correr a partir do release bundle (0.1.0 — sem JAR Forge)

A fatia 0.1.0 é o repo tal como está (`docs/adr/0006-release-scope.md`):
núcleo Java, CLI, watchdog, lab, MCP e dashboard — tudo a funcionar
fora do jogo, com sessões sintéticas. Todos os comandos correm a partir
da raiz do repo. Pré-requisitos: Java 17 (só para o núcleo), Python 3.12
e Node 24 (só para os harnesses do dashboard).

```bash
# Núcleo Java — testes e JAR
export JAVA_HOME=/home/hatch/jdk17 PATH=/home/hatch/jdk17/bin:$PATH
bash scripts/test-core.sh          # 143/143 + 85/85 + 160/160 + 133/133 PASS
bash scripts/build-core.sh         # gera observatory-core-0.1.0.jar

# CLI — relatório de uma sessão (sintética, marcada como tal)
python3 cli/observatory.py doctor
python3 cli/observatory.py report examples/session-synthetic-incidents.jsonl
python3 cli/observatory.py compare <baseline.jsonl> <candidate.jsonl>
python3 cli/observatory.py incidents list --session examples/session-synthetic-incidents.jsonl
python3 cli/observatory.py startup examples/session-synthetic-incidents.jsonl
python3 cli/observatory.py mixins examples/session-synthetic-incidents.jsonl
python3 cli/observatory.py memory fixtures/out-t07.jsonl
python3 cli/observatory.py gpu fixtures/out-t10.jsonl

# Lab — os 18 cenários em pares sintéticos + bisect dry-run
python3 lab/run_all.py
python3 cli/observatory.py bisect run --dry-run \
  --manifest fixtures/out-t35-manifest.json --oracle fixtures/out-t35-oracle.json

# Dashboard — só loopback, sem build
./scripts/serve-dashboard.sh 8080   # http://127.0.0.1:8080/ (file picker p/ sessões)

# API local — loopback 127.0.0.1, porta 8765 por omissão; GETs não
# precisam de token; POSTs (capture/mark/export) exigem o token
# aleatório impresso pelo servidor no arranque, no header
# X-Observatory-Token. Nunca exponha esta API fora de 127.0.0.1.
OBSERVATORY_SESSIONS_DIR=./examples python3 dashboard/api_server.py --port 8765

# MCP read-only — stdio JSON-RPC, só leitura (5 tools)
python3 cli/observatory.py mcp --sessions-dir ./examples

# Watchdog — monitor externo de um processo autorizado
python3 watchdog/observatory_watchdog.py --pid <PID> --once
```

O token da API é aleatório por processo e impresso no arranque do
servidor; não fica guardado em ficheiro nenhum. Exports redigem dados
sensíveis por padrão; heap dumps nunca entram no pacote padrão (só com
opt-in explícito, ver §10).

## 14. O que fazer no Windows primeiro

Nada disto foi testado ainda — é a lista exata do que desbloqueia o
resto do projeto, na ordem do `docs/ROADMAP.md`:

1. **Build do mod** (JDK 17 + internet, na raiz do repo):
   ```bash
   ./gradlew :forge:build
   ```
   Se falhar, ver o diagnóstico completo em `forge/BUILD_LOG.md`
   (nesta VM o sandbox bloqueia a rede Java; no Windows com internet
   deve resolver o ForgeGradle 6.0.21).
2. **Instância limpa** Forge 1.20.1-47.2.0 (vanilla + Forge, sem o
   modpack): `./gradlew :forge:runClient` e `:forge:runServer`.
   Confirma que o HUD aparece, que `/observatory status` responde e
   que o servidor dedicado não carrega classes de cliente.
3. **Baseline** (B01–B03, B18): corre os cenários de boot/idle na
   instância limpa e guarda as sessões — são a baseline de tudo o
   resto, incluindo a primeira medição real de overhead (B18).
4. **Inventário do modpack real**: modlist + versões + SHA-256 de
   cada JAR, antes de qualquer trabalho de adapter (há dois ports
   C2ME-Forge distintos; o do apêndice não foi confirmado).
5. **Verificar as APIs reais** dos adapters com `javap` contra os
   JARs instalados (DH, SuperChunk, C2ME, Embeddium, Oculus) e só
   depois ligar os polls — ver `forge/README.md`, secção M4.
6. **Abrir um export Perfetto real** na UI do Perfetto e validar o
   trace; correr o E2E real do dashboard com Playwright.

# PROMPT MESTRE PARA MUSE — MODPACK OBSERVATORY

**Target:** Minecraft Java Edition 1.20.1, Forge 47.x, Java 17.  
**Tipo:** plataforma de observabilidade, profiling, diagnóstico, reprodução de falhas e validação de correções para modpacks.  
**Nome provisório:** Modpack Observatory (`modpack_observatory`; verificar colisões antes de fixar).  
**Data da pesquisa:** 09/12/2026.  
**Idioma:** código e identificadores em inglês; documentação de uso em português brasileiro; UI com `en_us` e `pt_br`.  
**Ambiente prioritário:** Windows, Ryzen 7 5700X (8C/16T), RTX 3080 10 GB, 32 GB RAM; também Linux e servidor dedicado quando aplicável. Não presumir que todo mod mencionado esteja instalado nem que suas versões atuais correspondam a uma release pública.

---

## 0. INSTRUÇÕES PARA O AGENTE

Você é o agente principal de engenharia responsável por **implementar, integrar, testar e entregar** esta suíte. Trabalhe no repositório de desenvolvimento existente, se houver; caso contrário, inicialize um projeto próprio. Não entregue apenas um plano, mockup, scaffold vazio ou lista de TODOs. Implemente incrementalmente um produto funcional, com testes e evidências. O objetivo é uma ferramenta real para descobrir **causas de consumo elevado de CPU/RAM/VRAM, stutters, worldgen lento, travamentos, crashes e conflitos de mods**.

Inspire-se no conceito apresentado pelo Modpack Engineer (Lucas Willuweit) de uma ferramenta chamada Framewatch, mas não dependa de acesso ao seu código: não foi localizado código público verificável. Não declare paridade funcional com uma ferramenta cujo funcionamento não foi inspecionado.

### 0.1 Fluxo obrigatório de trabalho

1. Inspecione o ambiente, repositórios, branches, status do Git, ferramentas disponíveis, JDK, Gradle, espaço em disco, instância alvo e modlist. Não altere o ambiente original para descobrir essas informações.
2. Registre em `docs/AUDIT.md` o inventário real, caminhos descobertos, versões, hashes, mod IDs, dependências, mappings, pontos de extensão e riscos. Não inclua segredos nem dados pessoais desnecessários.
3. Audite as referências do apêndice. Clone apenas repositórios úteis em diretório externo ao projeto, com commit fixado. Para cada fonte, registre URL, commit/tag, licença, loader, versão Minecraft, arquivos/classes estudados, ideia aproveitável, custo de port e decisão `integrate`, `port`, `reference-only`, `reject` ou `unavailable`.
4. Escolha o conjunto mínimo de tecnologias que satisfaça os requisitos; documente decisões arquiteturais (ADRs). Evite reinventar Spark/JFR, Perfetto, MAT ou ferramentas de captura gráfica.
5. Implemente na sequência dos milestones deste prompt; cada fase precisa compilar, executar e passar nos testes aplicáveis antes de avançar. Se houver impedimento externo, registre-o e prossiga com as demais partes independentes.
6. Use testes sintéticos conhecidos e baseline de uma instância Forge limpa antes de ativar o modpack pesado. Faça testes reais em uma cópia descartável do modpack, se disponível.
7. Execute benchmarks com e sem a ferramenta, com configuração idêntica. Preserve artefatos brutos, não apenas screenshots ou resumos.
8. Entregue JAR distribuível, aplicações/scripts auxiliares, UI funcional, documentação, suites de testes, relatórios de compatibilidade e uma trilha de evidências. O dashboard deve refletir dados reais, não mocks de produção.

Se houver subagentes disponíveis, delegue auditoria de upstream, instrumentação JVM, render/GPU, worldgen, UI e testes em frentes isoladas. O agente principal mantém contrato de eventos, integração, revisão e responsabilidade pelas evidências. Evite alterações concorrentes nas mesmas classes. Não presuma que outros agentes concluíram trabalho sem verificar resultados.

### 0.2 Segurança operacional e escopo

- Não modifique nem remova mods do diretório original do usuário; não altere saves originais, configs, shaders, caches ou argumentos JVM sem autorização. Use cópias independentes, nunca hardlinks graváveis para saves/configs.
- Não desative validações de registries, integridade de mundo, checksums, segurança de rede ou mecanismos de sincronização para obter métricas melhores.
- A ferramenta deve ser observacional por padrão. Não aplique fixes automáticos, não altere configs de outros mods, não faça autotuning silencioso. Em uma etapa de correção futura, apresente patch separado e benchmark de validação.
- Nenhum upload de logs, dumps, traces, configurações ou telemetria sem autorização. Operação offline/local por padrão. Não exponha endpoint em `0.0.0.0` por padrão.
- Respeite licenças e atribuições. Repositório público não equivale a permissão de copiar. Se a licença não permitir reutilização, use APIs autorizadas ou implemente de forma independente. Não redistribua Minecraft, assets, jars proprietários ou código de terceiros sem autorização.
- Não use credenciais de lançamento, tokens OAuth, senhas ou dados de sessão em logs. Redija informações sensíveis em exports; avise que heap dumps brutos não são anonimizáveis de maneira confiável.
- A UI deve diferenciar `not available`, `disabled`, `unsupported`, `not measured`, `estimated`, `sampled` e `measured`. Nunca converter ausência de dados em zero.
- Não invente benchmarks, funcionalidades upstream, cobertura de testes, versão de mod, evidência ou diagnóstico. Relate limitações por adapter e plataforma. Não alegue que a suíte foi testada no hardware real se não estiver acessível.

## 1. OBJETIVO DO PRODUTO

Construir uma plataforma modular que responda:

- Qual mod, método, listener, mixin, recurso, entidade, chunk, shader ou thread está associado a um problema?
- Qual é o custo absoluto e relativo? Trata-se de tempo de CPU, espera, I/O, alocação, memória retida, GPU ou contenção?
- O que ocorreu imediatamente antes, durante e depois de um frame/tick lento, freeze, deadlock ou crash?
- O gargalo é causado por uma tarefa ou pela concorrência de vários subsistemas? Quem enfileirou a tarefa e quem a executou?
- O que cresceu em memória, por que continua referenciado e quais evidências existem de leak?
- A geração vanilla, customizada e LOD executaram os estágios e features que deveriam executar?
- Qual patch ou configuração melhora o resultado sem causar regressão funcional, visual, de completude de geração ou estabilidade?
- Como reproduzir o problema, testar um candidato e exportar evidências para outro agente corrigir o código?

A suíte deve funcionar como **task manager + frame debugger + flight recorder + profiler + crash analyzer + benchmark runner + regression laboratory**, com um modelo comum de eventos. Não tente atribuir 100% do consumo de recursos a mods se os dados não permitem isso.

## 2. CONTEXTO ESPECÍFICO E PRIORIDADES

A instância alvo é Forge 1.20.1 com sistemas pesados de geração de mundo, vegetação procedural, LODs, shaders/PBR, iluminação dinâmica, NPCs e estruturas. Os nomes a seguir são candidatos a integração, não um inventário confirmado: Distant Horizons (DH), DH Turbo, Branched, SuperChunk, C2ME/port Forge, Seedgen Vox/DH/Volcanite, Voxe CDGen, DH CDGen, Terra/Hydrogen, Opticore Living Horizons Lux GPU Generator, Terralith, Tectonic, Regions Unexplored, Embeddium/Rubidium/Sodium ports, Oculus/Iris, Mellow, dynamic lights, Cultural Ships, Tribes of MCA, MineColonies, Guard Villagers, Enhanced Hordes e outros mods de simulação. Inspecione os IDs reais, repos locais e versões; não assuma APIs com base em nomes comerciais.

**Hipóteses prioritárias — não diagnósticos confirmados:**

- P0: saturação/oversubscription dos pools de worldgen, DH e construção de meshes; render/server thread bloqueada esperando tarefas; RAM retida por chunks/LOD, filas, caches e buffers; allocation churn e GC.
- P1: duplicação de geração entre pipelines; custo de trees/features/structures; etapas omitidas por caminhos rápidos; custo de uploads/rebuilds, pressão VRAM por PBR, sombras, atlas e LOD; longas operações de I/O.
- P2: IA/pathfinding e NPCs, block entities, render de objetos invisíveis, event listeners e mixins sobrepostos, startup, datapacks, rede, resource reloads.

A suíte precisa continuar útil sem esses mods, em vanilla+Forge, e também diagnosticar qualquer outro mod que siga os mecanismos usuais de execução da JVM e Minecraft.

## 3. ARQUITETURA DE REFERÊNCIA

### 3.1 Componentes

- `observatory-core`: Java 17, sem dependência de Minecraft onde possível; clocks, schemas, buffers, agregações, detecção de anomalias e contratos de adapters.
- `observatory-forge`: mod Forge 1.20.1; entrypoints, comandos, configs, eventos e mixins; hooks separados por lado físico/lógico; client-only classes nunca carregadas em servidor dedicado.
- `observatory-agent`: módulo opcional Java Instrumentation/ASM ou integração com JFR para instrumentação seletiva e provenance. Não exigir agente ou attach para executar o modo básico. Se attach indisponível, documentar opção de `-javaagent` validada, sem forçar alteração no launcher.
- `observatory-watchdog`: processo externo, Windows/Linux, rastreio de PID, heartbeat, persistência incremental, crash bundles e métricas OS/GPU. Preferir Python para MVP se isso reduzir complexidade; considerar Rust apenas se medições justificarem. Não exigir outro runtime pesado para o mod funcionar.
- `observatory-dashboard`: interface web local, TypeScript + React/Svelte (escolher uma), assets empacotados offline. Perfetto para trace detalhado, sem reinventar um visualizador completo de tracing. Overlay nativo leve in-game.
- `observatory-cli`: inspeção de sessões, import/export, relatórios, controle local, benchmarks, bisect, comparação, análise de logs. Pode compartilhar o runtime do watchdog.
- `observatory-lab`: executor de cenários reproduzíveis e isolamento de mods; MCTest, Forge GameTest, MCMark, HeadlessMC ou alternativa compatível, mediante auditoria.
- `observatory-fixtures`: mod de teste com problemas artificiais controlados e desligados por padrão; nunca distribuir como parte ativa da build de produção.
- `observatory-integrations`: adapters opcionais versionados, detecção de capacidades, compatibilidade e fallback. Spark, JFR, renderers, DH e mods customizados.

A topologia sugerida é:

```mermaid
flowchart TD
    M[Minecraft Forge: client / integrated server / dedicated server] --> C[Collectors + optional adapters]
    C --> B[Bounded queues and ring buffers]
    B --> E[Aggregation / correlation / anomaly engine]
    B --> W[External watchdog / durable writer]
    W --> S[(Trace files + SQLite index)]
    E --> U[In-game overlay + local API]
    S --> D[Local dashboard + Perfetto + CLI]
    E --> D
    L[Benchmark and isolation lab] --> M
    L --> S
    D --> R[Evidence packages for developers]
```

O coletor não deve depender de UI, rede externa ou aplicação auxiliar para o jogo funcionar. Modo passivo disponível independentemente de outros mods. Se a UI cair, o coletor continua; se um adapter falhar, desabilite-o isoladamente e registre a limitação. O diagnóstico não pode derrubar o Minecraft por uma falha não crítica do próprio observatório.

### 3.2 Estrutura sugerida de repositório

```text
modpack-observatory/
  gradlew / gradlew.bat / settings.gradle[.kts]
  core/src/{main,test}/
  forge/src/{main,test}/
  agent/src/{main,test}/
  integrations/
    spark/ jfr/ forge-eventbus/ rendering/
    distant-horizons/ dh-turbo/ branched/ superchunk/ c2me/
    generic-worldgen/ networking/
  watchdog/ cli/ dashboard/ lab/ fixtures/
  schemas/                        # contratos versionados, exemplos e validação
  scenarios/                      # seed, rota, workload, assertions
  scripts/                        # build, start, capture, benchmark, package
  docs/
    AUDIT.md REFERENCES.md THIRD_PARTY.md COMPATIBILITY.md
    ARCHITECTURE.md EVENT_SCHEMA.md HOOKS.md DIAGNOSTIC_RULES.md
    PERFORMANCE.md TEST_PLAN.md USER_GUIDE.md TROUBLESHOOTING.md
    ROADMAP.md SECURITY.md RELEASE_CHECKLIST.md adr/
  .github/workflows/
```

Não crie 20 subprojetos Gradle vazios só para replicar a estrutura. Adapte ao volume real, preserve separação de responsabilidades. Build com ForgeGradle/MDK compatível, Gradle Wrapper fixado, Java toolchain 17, mappings oficiais ou Parchment 1.20.1 fixados. Documente reobfuscation, refmap e distribuição em ambiente não-dev. Teste `runClient`, `runServer` e JAR reobfuscado. Evite dependências de loader incorreto e APIs de versões posteriores.

### 3.3 Relógio e modelo de eventos

Use `System.nanoTime()` para duração/ordenação local; não use wall clock para calcular latências. Cada processo terá origem monotônica própria. Faça sincronização/estimativa de offset por handshake com watchdog e, opcionalmente, entre cliente e servidor, com erro de sincronização documentado. Não finja ordenação exata quando eventos caem dentro da incerteza.

Contrato mínimo (campos são exemplos de schema, não uma obrigação de alocar JSON em cada frame):

```json
{
  "schema_version": 1,
  "session_id": "uuid",
  "process_id": 1234,
  "process_role": "client",
  "logical_side": "client",
  "sequence": 42,
  "ts_ns": 192000000,
  "duration_ns": 8200000,
  "clock_domain": "process-monotonic",
  "thread_id": 17,
  "thread_name_id": 4,
  "event_type": "render.phase",
  "category": "render",
  "name_id": 81,
  "span_id": "s42",
  "parent_span_id": "s40",
  "correlation_id": "task-92",
  "frame_id": 100,
  "tick_id": null,
  "mod_id": "example",
  "owner_candidates": [],
  "attribution_basis": "hook",
  "measurement_kind": "measured",
  "confidence": "high",
  "status": "ok",
  "attributes": {"phase":"terrain_upload"}
}
```

Eventos incluem spans, samples, counter, gauge, instant, link async, log marker, incident, capability e dropped-events. Use dicionários de IDs, formatos compactos, escrita em lotes e sem alocar strings no hot path. Exporte JSON/JSONL ou binário versionado; SQLite para índice de sessões, metadados, anomalias e agregados, não um INSERT síncrono por frame. Use compressão/chunks duráveis, journaling e recuperação parcial. Export Perfetto/Chrome Trace JSON com `pid`, `tid`, timestamps/durações em microssegundos corretamente convertidos, counter events e flows de tasks; valide abertura em Perfetto.

Preserve hierarquia, links assíncronos e unidades. Não some intervalos concorrentes como tempo sequencial, nem conte duas vezes inclusive time. Registre CPU time e wall time separadamente. Use histograma/reservoir limitado ou agregação streaming para percentis. Defina cardinalidade e limites para entity IDs, chunks, stacks, resource IDs e classes. Conte perda de eventos por coletor, tipo e intervalo; explique lacunas na timeline.

### 3.4 Mod attribution / provenance

Construa índice `mod ID -> JAR SHA-256 -> mod metadata -> code source -> package/class -> transformed method -> mixin/transformer`.

- Extraia metadata Forge e manifests; trate jar-in-jar, libraries compartilhadas, classes vanilla, JDK, Forge e código gerado. Um namespace não é prova de propriedade. Associe recursos por resource location e pack de origem quando possível.
- Combine stack sampling, code-source, metadata de transformação, event listeners e instrumentação de submissão/execução assíncrona. Distinguir `executing owner`, `initiating owner`, `resource owner`, `transformed by` e `candidate owners`.
- Capture `submit -> queue -> start -> complete/cancel/exception` com IDs; não retenha tasks ou stack traces completas indefinidamente. Adapters para pools próprios devem preceder hooks globais mais arriscados. Não altere semântica de executor, prioridade ou propagação de exceções.
- Meça self/inclusive time, quantidade de chamadas, origem e cobertura. Frame/tick ID somente se realmente relacionado; associe workers por flows e janelas, não por mera proximidade.
- Exiba categoria `unknown/shared/vanilla/framework` e razão da incerteza. Atribuição por mod deve mostrar percentuais de cobertura e critérios de agregação. Não declarar um mod culpado exclusivamente por estar no topo de uma stack.

## 4. COLETORES E FEATURES OBRIGATÓRIAS

### 4.1 Frame-by-frame / render

Capture todos os frames observados com ID monotônico, início/fim, frame interval/present, trabalho CPU, GPU quando medido, espera, tick(s) relacionados, estado da câmera, dimensão, resolução, render distance, shaders, VSync, FPS cap, estado de foco/menu e eventos de GC sobrepostos.

Métricas: FPS médio calculado por frames/tempo; frametime p50/p95/p99/p99.9, max, histogramas; 1% low e 0,1% low com definição documentada (por exemplo média dos frametimes da cauda e inversão), não confundir com `1000/p99`; jank count e duração acima de 4,17/6,94/8,33/11,11/16,67/33,33/50/100/250 ms. Orçamentos configuráveis para 30/60/90/120/144/240 FPS. Capturar pior frame e frames vizinhos, com árvore de chamadas, spans e threads correlatas.

Instrumente pontos reais (inspecione bytecode/mappings antes de criar mixins) em `Minecraft`, `GameRenderer`, `LevelRenderer`, `EntityRenderDispatcher`, `BlockEntityRenderDispatcher`, `ParticleEngine`, `RenderSystem`, `TextureManager`, pipeline de chunks e adapters de renderers substitutos. Divida em terrain, culling, chunk rebuild, batching, upload, opaque/cutout/translucent, sky/clouds, entities, block entities, animations, particles, dynamic lights, shadows, post-processing, shader compilation, textures/atlas, GUI/HUD/JEI, swap/present, FPS limiter e waits. Capture contadores de renderizados/candidatos/descartados, draw calls quando suportado, triangles/vertices quando medidos, bytes de upload, meshes e rebuild reasons.

Nunca suponha que um mixin em `LevelRenderer` cobre Embeddium/Oculus/DH. Detecte pipeline ativo e exiba cobertura por fase. Hooks devem ser opcionais, específicos por versão, com smoke tests e fail-soft para integrações não essenciais.

### 4.2 GPU / VRAM

- OpenGL timer queries (`GL_TIMESTAMP` pares ou `GL_TIME_ELAPSED` sem nesting inválido), alocadas/consultadas na thread/contexto corretos; leia resultados após alguns frames com disponibilidade verificada. Pool limitado, descarte e métricas de query backlog; suporte a context teardown e limpeza.
- Nunca use `glFinish()` ou leitura bloqueante em todo frame para medir GPU. Não use chamadas CPU como proxy de GPU. GPU e CPU operam em paralelo; não some ambos como decomposição de wall-clock.
- Trace `glDebug` groups/labels (KHR_debug se suportado), fase, renderer e resource owners para RenderDoc/Nsight. Permita ativação seletiva. Não injete captura gráfica invasiva sem solicitação.
- Métricas hardware: uso GPU, clocks, temperatura, potência, VRAM usada/total, memória do processo quando API realmente suportar, utilização/PCIe quando confiável. NVML opcional; no Windows WDDM nem toda métrica por processo está disponível. Não confundir VRAM global com consumo exclusivo de Minecraft. Fallback OSHI/OS APIs apropriadas; reporte ausências.
- Ledger de recursos GL: textures, buffers, framebuffers, renderbuffers, programs/shaders, VAOs quando viável; create/resize/delete, estimated bytes, owner, lifecycle/context, peak e growth. Considere mipmaps, formatos, compressão, compartilhamento e driver overhead; não chame isso de VRAM real por mod. Detecte objetos órfãos/recargas, sem interceptação indiscriminada no modo passivo.
- Integrações render: DH, shader packs, Oculus/Iris/Embeddium e eventuais renderers custom. Valide compatibilidade antes de prometer integração. Testar com shader ligado/desligado e fallback sem GL em servidor.

### 4.3 CPU, threads, tasks e sincronização

Use Spark como backend opcional de profiling ou importação de perfis; JFR/JMX/ThreadMXBean para CPU time, thread state, locks, alocações e I/O; async-profiler apenas em plataformas/builds suportadas. No Windows, prefira JFR e sampling Java quando backend nativo indisponível. Não executar múltiplos samplers pesados automaticamente.

- Métricas por processo, thread, executor, mod, pacote/classe/método, stack e subsistema. CPU process normalizada com denominador explícito (total de cores vs um core). Mostrar runnable/blocked/waiting/timed waiting, CPU time delta, wall time, self/inclusive time, chamadas/s, percentual, samples e janela.
- Flamegraph top-down e bottom-up; hot paths, caller/callee, filtros por thread/mod/intervalo, comparação entre sessões. Importar Spark sem depender de upload web; definir método de integração suportado após auditoria. Export offline para JFR/Perfetto e formatos de stack compatíveis.
- Thread creation/destruction, número de pools, active/max workers, queue depth, wait/execute time, cancellation/failure, throughput, starvation, backpressure, task provenance e crítica de oversubscription. Context switches quando o SO disponibilizar dados úteis; não inventar por thread Java.
- Locks/monitors, parks, blocking I/O, `Future.get/join`, deadlock detection (`ThreadMXBean.findDeadlockedThreads` quando apropriado), owner e wait-for graph; distinguir contenção real de idle normal. Thread dump manual e por trigger, com rate limit.
- Identifique espera cruzada entre render thread, server thread, worldgen, DH, IO workers e GL uploads. Calcule critical path somente com dependências conhecidas e intervalos sem double counting; caso contrário, exiba correlação e incerteza.
- Instrumentação avançada seletiva: pacote/classe/método/listener específico, duração limitada, allowlist e filtros; `try/finally` para fechar span inclusive em exceções; reentrancy guard. Nunca trace todas as chamadas de todos os mods permanentemente.

### 4.4 RAM, heap, native memory e leaks

Capture heap used/committed/max, live set pós-GC comparável, metaspace/code cache, class loading, buffers diretos/mapeados quando disponíveis, JVM native memory (NMT opcional), RSS/working set/private bytes/commit do processo com semântica por SO, sistema total/disponível, swap/pagefile, allocation rate, GC counts/duration/causes, safepoints, overhead GC. Não confundir heap committed com RSS, ou somar categorias sobrepostas. Marque diferenças de amostragem e recursos não atribuídos.

- Heap histogram (classes/instances/shallow bytes), allocation profiling por stack/mod, tendências de retained objects. Retained size, dominator tree e paths to GC roots via MAT/Jifa ou importação de resultados; não inventar retained size via simples contagem de objetos.
- Export/import `.hprof`, `.jfr`, logs GC/NMT, baseline/diff de histogramas. Heap dump manual ou opt-in por incident, com preflight de espaço em disco, aviso de pausa, cooldown e quota. Não dispare full GC continuamente; não trate memória crescente durante warmup como leak confirmado.
- Detector de objetos que deveriam se tornar coletáveis com `WeakReference` + `ReferenceQueue`, sem manter referência forte acidental. Monitore world/level/server unload, chunk unload, entity removal, troca de dimensão, resource/shader reload, fechamento do mundo, listener registration, pools e caches. Respeite lifecycles legítimos, período de carência e coletas suficientes. Referência viva isoladamente é suspeita, não confirmação.
- Categorias: chunk/world/entity leaks, block entities, cache sem eviction, listener leak, thread/executor leak, classloader leak, pending future/task leak, direct/native buffer leak, texture/buffer/program leak, LOD data leak, recursos obsoletos após reload.
- Para suspeita de leak, mostre taxa de crescimento pós-GC, comparáveis, pontos de retenção, `shallow size` vs `retained size` vs `allocation rate`, links a heap dumps e grau de confiança. Teste entrar/sair repetidamente, voltar ao mesmo ponto, carregar/descarregar chunks e repetir reload.
- Não retenha no próprio profiler o objeto que está sendo analisado, nem stacks/labels ilimitados. Teste leak do observatório em sessão longa e após unload.

### 4.5 Server tick, client tick, entidades e block entities

- Registrar tick IDs independentes, duração, MSPT p50/p95/p99/max, TPS efetivo por janela, ticks acima de 50 ms e atrasos de scheduling. Client tick separado do render frame e do tick do servidor integrado/dedicado.
- Instrumentação hierárquica de tick: levels/dimensions, entity AI, pathfinding, block entities, random/scheduled ticks, fluids/redstone, commands/functions/datapacks, events, chunk management, lighting, network, save. Diferencie total da dimensão e por entidade; amostragem por entidade para reduzir overhead.
- Agrupar por registry ID/tipo, mod, posição, chunk, dimensão, quantidade, média, p99, total, worst offender. Identificar entidades/block entities caras e visualizar localização/heatmap. Posição exportada é opcional/redigível. Drill-down por exemplar e método, sem manter referências vivas.
- Calcular concentração espacial e custo por instância vs custo agregado. Evite culpar uma entidade por tempo gasto em funções chamadas por outros mods sem evidência.
- Exibir tempo e contagem de AI goals/path recalculation, scans de entidades, colisões, farms e simulações de NPC/vilas quando possível.
- Use Observable como referência, não como dependência rígida. Para mods de NPC/vilas, adapters devem ser específicos e opcionais.

### 4.6 Worldgen, chunks, structures, features e LOD — prioridade P0

Instrumente o pipeline real da 1.20.1, incluindo `ChunkStatus` stages, `ChunkGenerator`, noise/biomes, structures, carvers, surface, features, iluminação, spawn/full, I/O, promote/load/unload, chunk tasks e tickets. Confirme os nomes e ordem no código/mappings real (não copie enum de versões posteriores). Capture coord/ dimensão, requested status, actual start/end status, generation source, seed fingerprint, requester, executor, cache hits/misses, dependências de vizinhos, erros e cancelamentos.

Métricas específicas:

- Chunks solicitados, gerados por estágio, carregados, descarregados e renderizados por segundo; throughput e latência end-to-end separadamente; queue depth/wait/process, active workers, retries, cancellation, backlog, I/O bytes/latência e locks.
- Tempo por `PlacedFeature`, `ConfiguredFeature`, biome, structure/structure set e resource key; count, p95/p99, self/inclusive, placement attempts/success, erros, custo de árvores procedurais (quando hook disponível), estruturas/vilas, vegetação, minérios e decoração. Não registrar cada bloco em Passive. Amostragem/limites para deep trace de placements.
- Heatmap de custo por chunk/região/bioma/dimensão e filtros por estágio, zoom e viewport; dados agregados por tiles para milhões de chunks. UI deve diferenciar loaded/generated/pending/ticketed/error/incomplete; indicar coordenadas e reasons quando disponíveis.
- Ticket tracking: criação, owner, type/level, refresh, expiração/release, forceload, player, spawn, modded loaders. Grafo de dependência e motivo de chunk ainda carregado; integrar ideias de Why Loaded e ChunkDebug. Detectar ticket leak somente após grace period e política esperada; spawn/forceload intencional não é leak.
- Deduplicação diagnóstica: identidades `(dimension, chunk, generation epoch, stage, pipeline)` e comparação de requests. Distinguir coalescing/retry/reload/regeneration legítimos de trabalho realmente duplicado. Exibir carga concorrente entre geradores. Não eliminar trabalho automaticamente.
- Compare geração nova, leitura de chunks existentes, geração paralela, pré-geração, LOD-only e navegação normal. Não misture denominadores de throughput.

**Distant Horizons e pipelines customizados:** mapear `request -> queue -> generation (vanilla/custom) -> LOD data -> serialization/database -> mesh build -> GPU upload -> render`, com task/flow IDs. Medir throughput, wait, CPU, RAM, VRAM estimada, DB read/write/size/latency, pending/cancelled/retry tasks, priorities e worker usage. Adapters para DH Turbo, Branched, SuperChunk, C2ME e demais geradores quando os repositórios/versões reais estiverem disponíveis. Capture erros e filas específicas, sem hard dependency e sem chamar API que não existe na build instalada.

**Worldgen completeness verifier:** comparar chunks produzidos por pipeline baseline e otimizado sob mesma seed, configs, datapacks, mods, versão e região, com status registrado e amostras/assinaturas de conteúdo. Verificar features esperadas, árvores, placement counts quando disponíveis, estruturas e suas bounding boxes, iluminação, blocos/heightmaps/biomes e continuidade em bordas. Separe full vanilla world, approximation LOD e paths que deliberadamente pulam estágios. LOD aproximado não exige igualdade bloco a bloco; explicite a política de qualidade esperada. Use invariantes, tolerâncias, registros e comparações determinísticas onde possível; não confunda diferença esperada de representação com regressão. Aumento de chunks/s por omissão não autorizada de `FEATURES` não passa no benchmark de completude. Testar geração em chunks adjacentes, diferentes biomas, árvores cruzando bordas e estruturas.

### 4.7 Network / I/O / storage

- Métricas por packet type/direction/channel/payload namespace, count/s, bytes/s, size distribution, custom payload, encode/decode time, queue/backlog, handling main thread, erro e latência observada. Identificar packet spam, especialmente quando parado. Não armazenar payload raw, chat, credenciais, endereços ou conteúdo privado por padrão.
- Separar tráfego do servidor integrado vs remoto; latência de rede vs tempo de processamento local. Não interpretar atraso de handler como RTT.
- Disk I/O por operação e subsistema: region files, chunks, save, config/log spam, asset/resource loading, shader cache, DH database, read/write/flush, bytes, queue, duration, erros. Use JFR, instrumentação seletiva e métricas OS; atribuição de I/O externo só quando evidência permite. Evite instrumentar JDBC/Netty globalmente sem filtros.

### 4.8 Startup / loading / resources

Registrar fases desde o início do processo quando watchdog/agent disponível; mod discovery, dependency resolution, class loading, mixins/transformers, registry init, common/client/server setup, resource packs/datapacks, recipes/tags/models/textures, shader compile, menu ready, world create/load, first playable frame e first stable interval. Diferenciar cold/warm start, caches e IO. O mod sozinho não captura etapas anteriores ao seu próprio entrypoint; marcar `unobserved` ou usar integração prelaunch/JFR apropriada. Relatório por fase/mod quando atribuível; erro, warnings e tempo; visualizar startup waterfall e comparações.

### 4.9 Forge EventBus / mixins / conflict analysis

- Indexe mixin configs, target classes/methods/descriptors, injection points, `@Inject`, `@Redirect`, `@Overwrite`, `@ModifyVariable`, `@ModifyArg`, `@ModifyConstant`, `@WrapOperation` (quando MixinExtras presente), prioridade, ordens observadas, remap/refmap, erros e coremods/transformers. Capture metadata runtime e, em modo investigação, transformed bytecode somente quando permitido; análise ASM com mappings verificados.
- Grafo mod -> mixin -> method -> injection site, lista de transforms e hot targets. Sobreposição é indicador de investigação, não conflito confirmado; diferenciar competição por redirect, overwrite, injections compatíveis, falhas de apply, mudanças de assinatura e incompatibilidades de versões.
- EventBus: listeners registrados, owner, event type, side, priority, frequência, execution time, exceptions e stacks. Instrumente dispatcher real da versão ou callbacks seletivos; não altere cancelamento, ordem, retorno, thread ou semantics de lifecycle. Evite strong references para listeners removidos.
- Registro de eventos pesados por frame/tick, callbacks redundantes, logs repetidos, registration leak e relação com mixins ativos. Compare com teste de remoção/patch em cópia.

### 4.10 Crash / freeze / OOM / incident recorder

Caixa-preta contínua com 60–120 s configuráveis de histórico, orçamento fixo em bytes, post-trigger window opcional e flush incremental para processo externo. Triggers: frame/tick outlier, heartbeat stall, exception uncaught, crash report, deadlock, OOM, watchdog timeout, GPU error, native crash, process exit/signal, init failure, repeated error/log spam. Distinguir pause/menu/loading/suspend esperado de freeze. Health heartbeat de render/server/process, sem fazer `join` em thread travada.

Coletar `latest.log`, `debug.log` (quando existente), crash reports, `hs_err_pid*.log`, JVM args redigidos, modlist/versions/hashes, config hashes, últimos frames/ticks, JFR ring recording quando ativada, heap summaries, GC, thread dumps e dados externos. Tail incremental e limites de tamanho; log parsing multiline, nested causes, suppressed exceptions e stacktrace de mixins. Atribuir origem com evidência e candidatos. Usar Crash Assistant/CrashSleuth como referências, importar/exportar quando suportado. Não depender de UI in-game para incidentes.

Watchdog deve detectar PID + process start time (evitar PID reuse), distinguir normal exit/abrupt exit/unknown, preservar última janela de dados durável, gerar manifest com truncation/dropped counts e mostrar incident report mesmo sem JVM viva. Não afirmar causa de OOM killer/driver reset sem evidência do SO. OOM handler não deve exigir novas grandes alocações; preparar buffers mínimos. Rate limit de thread dumps e capturas; never restart game/kill process automaticamente por padrão. Em freeze, ofereça captura externa se attach funcionar. Em crash nativo/kill, último trecho pode se perder: indique explicitamente a lacuna.

### 4.11 Catálogo de diagnóstico determinístico

Implemente regras configuráveis, testáveis e versionadas. Cada finding deve ter:

- `finding_id`, `rule_id`, `rule_version`, session, scope, severity, confidence/status, timestamp/window, impacted metric(s), magnitude, evidence references (event IDs, stack, chunk, thread, heap path, logs), suspect mods/classes/methods, attribution basis, missing evidence, competing hypotheses, reproducible scenario, suggested investigation/fix, validation criteria.
- Estados `confirmed`, `probable`, `suspected`, `inconclusive`; confirmado somente com evidência direta suficiente ou intervenção reproduzível. Severidade e confiança separadas. Recomendações não executadas automaticamente. Evidência contraditória visível.
- Deduplicação/agrupamento de incidentes, hysteresis, cooldown, baseline por workload, classificação de expected phases e thresholds ajustáveis.

Regras mínimas e testes positivos/negativos para cada uma:

| ID | Regra | Evidências e falsos positivos a tratar |
|---|---|---|
| FRAME_SPIKE | Frame/tick outlier | p99/target, fase, neighbors; shader warmup/menu separado |
| CPU_HOT | CPU self-time excessivo | samples, coverage, CPU time; trabalho necessário vs redundante |
| CPU_BOTTLENECK | Limitação por CPU | render thread/caminho crítico, GPU baixa, excluir cap/VSync |
| GPU_BOTTLENECK | Limitação por GPU | timer query + contexto; GPU utilization isolada insuficiente |
| LOCK_CONTENTION | Espera por monitor/lock | owner/waiter, duração, stack e relação causal |
| DEADLOCK | Ciclo de waits | ciclo observado; não confundir workers idle |
| POOL_SATURATION | Backlog/starvation | active workers, queue age/growth, throughput, wait |
| OVERSUBSCRIPTION | Pools concorrentes | CPU, runnable workers, scheduler/latência; muitos threads idle não bastam |
| ALLOCATION_CHURN | Alocações + GC | rate, stacks, GC, baseline; warmup distinto |
| HEAP_RETENTION | Crescimento live set | pós-GC comparável, weak refs, heap path; cache bounded é controle negativo |
| NATIVE_GROWTH | RAM nativa crescendo | RSS/heap/native data, não inferir owner sem prova |
| GL_RESOURCE_LEAK | Ledger sem liberações | reload/lifecycle, ids, context, bytes estimados |
| CHUNK_TICKET_LEAK | Chunks indevidamente retidos | ticket owner/reason/age, política legítima |
| DUPLICATE_WORLDGEN | Trabalho repetido | same stage/epoch, compare coalesced/retries/reloads |
| WORLDGEN_INCOMPLETE | Estágio/feature faltando | baseline policy e invariantes; aproximação explícita não é erro |
| WORLDGEN_HOT | Feature/structure/stage caro | registry ID, biome, per-stage duration, quantidades |
| LOD_BACKLOG | Etapa DH saturada | flow IDs, queue, database/mesh/upload latency |
| REBUILD_STORM | Rebuilds redundantes | reasons, invalidation/change, count, bytes |
| ENTITY_HOT | IA/pathfinding/block entity cara | per instance vs agregado, tipo, posição, stack |
| IO_STALL | I/O no caminho crítico | bloqueio thread + evento I/O, bytes/latency |
| NETWORK_SPAM | Pacotes excessivos | channel/direction/rate + baseline; login separado |
| EVENT_HOT | Listener pesado | event type, owner, calls, total/self |
| MIXIN_OVERLAP | Transforms sobrepostos | site e metadata; não confirmar conflito sem teste |
| LOG_SPAM | Logging repetitivo | fingerprint, frequency, cost; redigir dados privados |
| CRASH_CAUSE | Crash/OOM/init failure | chain, lifecycle, last timeline; evidência parcial |
| OBSERVER_OVERHEAD | Profiler interfere no workload | baseline vs enabled, drops, queue, memory budget |

Exemplo do que exportar (não são medições reais): `DIAG-0042: probable retention of chunk results in example.Cache; 18,420 objects; retained size 1.84 GB only if MAT result exists; evidence path to GC root; reproduce same route/unload; compare post-GC plateau after fix`. Não invente classe/bytes quando dados não sustentam.

## 5. UI / UX — IMPLEMENTAR INTERFACE REAL

Objetivo visual: ferramenta de engenharia, similar a DevTools Performance, Perfetto, Task Manager e um IDE profiler. Alta densidade de informação sem sobrecarregar a tela. Tema escuro padrão e claro opcional, layout responsivo desktop, contraste acessível, fontes monoespaçadas para métricas/código, unidades explícitas. Cores semânticas: normal/attention/critical/unknown; não depender apenas de cor. Sem imagens decorativas ou widgets que não funcionam.

### 5.1 Overlay in-game

- Keybind configurável sem colisão obrigatória; abertura/fechamento rápido e modo compacto. HUD com FPS, frametime sparkline e GC markers, 1%/0.1% low, MSPT/TPS, process CPU, GPU/VRAM disponíveis, heap/RSS, allocation rate, queues DH/worldgen, drops/overhead e status de gravação.
- Botões/atalhos: abrir painel local, marcar evento, iniciar/parar sessão, capturar próximos/últimos N segundos, pausar visualização (não necessariamente o coletor), selecionar modo. Ações caras (heap dump, Deep Trace) exigem aviso e ação explícita.
- Top offenders CPU/tick/render com nome do mod/classe, métrica e confidence. Não renderizar tabelas enormes dentro de cada frame. Atualizar dados do HUD a 2–5 Hz; grafismo leve e buffer pré-alocado. Toggle individual dos overlays.
- Comandos namespaced sugeridos `/observatory status`, `start`, `stop`, `mark`, `snapshot`, `export`, `profile`, `incident`, `open`, `help`; use permissões de operador para operações server-side, registre cliente separadamente se necessário. Teste autocomplete, erros de parâmetros, permissions e ausência de UI em dedicated server. Não prometer comandos antes de implementá-los.

### 5.2 Dashboard local — layout base

```text
┌─────────────────────────────────────────────────────────────────────┐
│ Session ▼ | Live / Offline | Passive ▼ | Recording ● | Export      │
│ FPS  | p99 frame | MSPT | CPU | GPU | Heap | RSS | VRAM | Dropped   │
├───────────────┬─────────────────────────────────────┬───────────────┤
│ Overview      │ Linked time range / graph + markers  │ Inspector     │
│ Frames        │ Frame / tick / GC / GPU / CPU        │ Selection     │
│ CPU/Threads   │ Zoom / scrub / freeze / compare       │ Owner/evidence│
│ Mods          ├─────────────────────────────────────┤ Stack / source│
│ Memory        │ Table / flamegraph / heatmap          │ Related spans │
│ Worldgen      │ Search / filter / sort / group        │ Findings      │
│ GPU/Render    │ Virtualized list and charts           │ Actions       │
│ Network/I/O   │                                       │               │
│ Startup       │                                       │               │
│ Mixins/Events │                                       │               │
│ Incidents     │                                       │               │
│ Lab/Compare   │                                       │               │
│ Settings      │                                       │               │
└───────────────┴─────────────────────────────────────┴───────────────┘
```

UX transversal: time-range selection compartilhada; filtros por mod/thread/side/dimensão/phase/metric; search textual por ID/método/classe/feature; tabelas ordenáveis, colunas configuráveis, unidades, tooltips de measurement kind/coverage; zoom/brush e seleção de intervalo sincronizados; breadcrumbs e links internos para incident/event/stack; pin/annotate, copy evidence, export selection, comparar baseline/candidate. Importação de sessões offline, sem iniciar Minecraft. Paginação/virtualização/downsampling preservando min/max e spikes. Pause live tail sem perder dados capturados; mostrar atraso, dropped events e disconnected state. A UI não deve reconstruir toda a timeline a cada frame.

### 5.3 Páginas obrigatórias

| Página | Conteúdo e interações |
|---|---|
| Overview | KPIs, trends, top mods, health/coverage, findings ordenados por impacto; clicar navega ao intervalo/categoria |
| Frame Inspector | Série de frametimes, percentis/histograma, budget lines, GC/compile markers, frame list, worst frames, zoom ±N frames, phase breakdown CPU/GPU em lanes distintas, critical path, related tasks, stack e export |
| CPU / Threads | Flamegraph/call tree, self/inclusive, samples, thread lanes/state, pool queue, lock/wait graph, async flow e top functions; seleção de período e diff |
| Mods | Ranking por CPU, allocations, retained memory quando disponível, GPU estimate, tick, startup, I/O, network; coverage e shared/unknown, details por mod/arquivo/recurso/mixin |
| Memory | Heap/RSS/native/VRAM charts, GC markers, post-GC live set, allocation rates, class histogram diff, leak suspects, reference lifecycle, resource ledger; links MAT/Jifa/dumps |
| Worldgen | Chunk heatmap, stage waterfall/latency distribution, features/structures ranking, queue/tickets/reasons, duplicate work, LOD pipeline, completeness compare; coordenadas e filtros |
| Entities / Ticks | Tick flamegraph, MSPT/TPS, entity/block entity rankings, custo por instância, dimension/chunk/position heatmaps, AI/pathfinding |
| GPU / Render | CPU submit vs GPU duration, timer query coverage, pass breakdown, draw/rebuild/upload counters, textures/buffers ledger, renderer active, hardware sensors; launch/export capture instructions |
| Network / I/O | Packet channels, counts/bytes/directions, encode/handler latency, chunk/DB/storage stalls, errors; payload-free |
| Startup | Startup waterfall, mod/phase timings, classloading/resource reload, dependency and error markers, compare cold/warm |
| Mixins / Events | Target graph, overlap/filter by injection type and priority, EventBus rankings, source provenance, links to findings and test candidates |
| Incidents | Crash/freeze/OOM list, confidence/severity, T-minus timeline, stack/cause tree, attachments, external watchdog state, bundle export |
| Benchmark Lab | Scenario presets, queue/start/abort, instance clone path, progress, repetitions, environment, data quality, charts and regression gate, functional completeness |
| Bisect | Candidate/dependency graph, protected mods, safe instance, test oracle, runs/outcomes, minimal failing set/interaction hypotheses, retry/skip invalid outcomes |
| Settings | Mode, budgets, collectors/adapters/capabilities, sampling, thresholds, retention, local API auth, paths, export privacy, reset only own config |

If an analyzer uses an external tool, show a genuine link/import workflow and required prerequisites, not a fake internal analysis. Mark feature as partial until validated. Use mock data only in tests/storybook clearly labeled, never silently in real session UI.

### 5.4 Data API / CLI / agents

Local API versionada (HTTP + WebSocket/SSE opcional), bind loopback only, token de sessão aleatório protegido e CORS/origin restritos; proteger mutações contra CSRF e conexões locais de terceiros. Preferir IPC quando prático. Sem remote by default, sem path traversal, arbitrary command execution ou arbitrary filesystem read. Limits para range, payload, clients e streams. Export paths controlados e confirmação para dump/bench; tokens não aparecem em URLs/logs compartilhados.

Contrato sugerido: `GET /v1/capabilities`, `/sessions`, `/sessions/{id}/overview`, `/frames`, `/events`, `/threads`, `/mods`, `/memory`, `/worldgen`, `/findings`, `/incidents`; filtros `from_ns`, `to_ns`, `mod_id`, `thread_id`, `cursor`, `limit`. `POST` para `capture`, `mark`, `export`, `benchmark/start`, `benchmark/abort` somente com escopo/autorização e validação. API paginada, schema OpenAPI, status/errors consistentes. MCP opcional e read-only por padrão após CLI/API estáveis; não vincular coletor ao Muse. Ferramentas MCP de leitura sugeridas: list_sessions, query_findings, inspect_frame, inspect_stack, inspect_chunk, compare_runs, export_evidence. Ações caras/mutáveis separadas.

CLI desejada: `observatory doctor`, `sessions list`, `capture`, `report`, `inspect`, `compare`, `export`, `benchmark run`, `bisect plan/run`, `watch` (somente processo autorizado). Inclua `--help`, JSON machine-readable, exit codes e logs para stderr. Documente launch scripts `.ps1`/`.sh` e GUI start opcional. Não declare CLI funcional sem rodar comandos de smoke.

## 6. PERSISTÊNCIA, RECURSOS E OVERHEAD

Perfis:

| Modo | Coleta padrão | Meta de overhead, a medir |
|---|---|---|
| Off | hooks desabilitados, sem sampler persistente | praticamente baseline |
| Passive | frame/tick counters, GC, memória, heartbeat, caixa-preta compacta | <1% |
| Standard | sampling CPU, agregados por subsistema/mod, queues selecionadas | <3% |
| Investigation | sampling mais fino, traces selecionados, GL queries, targeted hooks | <10% |
| Deep Trace | instrumentação estreita, duração limitada, dados detalhados | variável; informar custo |

Metas iniciais de projeto, não benchmarks comprovados. Defina budget de memória configurável (sugestão 32–64 MiB para passive buffers, 128–256 MiB para investigação, medindo custo total além de buffers), limite de disco e sessões (sugestão 2 GiB rotativos para traces leves, dumps separados com quota/opt-in), sample rates (hardware/heap 1 Hz default, HUD 2–5 Hz, CPU sampling configurável conforme engine), quotas por collector e cardinality limits. Nunca bloquear render/server thread para persistir. Bounded queues, buffer prealloc, batch drain, backpressure que reduz amostragem/descarta baixa prioridade, contadores de perda; preservar incident/control metadata quando possível. Traces limitados por tempo e bytes. Não compactar/escrever pesado na thread crítica. Testar stop/shutdown, disk full, slow writer, disconnected UI, invalid schema e process kill.

Meça profiler overhead em CPU total, frametime p50/p95/p99, MSPT, heap/RSS, allocation rate, I/O, dropped events e startup. Compare mod ausente, instalado Off e cada modo, com benchmark pareado e intervalos de confiança/variabilidade. O alvo de 1% não se valida só pelo FPS médio. Se não atingir metas, reduza coleta, explique tradeoffs e reporte limitações; não maquie dados.

## 7. BENCHMARK LAB E ISOLAMENTO DE MODS

### 7.1 Cenários reproduzíveis

Executor com manifesto versionado, seed, route/camera, initial save snapshot, worldgen settings, dimension/coords, time/weather, difficulty, player count, modlist + SHA-256, configs/datapacks/resources/shader hash, JVM/JDK args, memory limits, Forge/build, OS/hardware/driver, resolution, render/simulation/LOD distance, VSync/cap, caches state, warmup, duration, repetitions, timeout, expected invariants. Salve fingerprint e declare diferenças. Freeze de tempo não deve ser confundido com congelar todos os ticks de simulação; teste separadamente conforme cenário. Automatize com MCTest onde APIs suportadas, GameTest para lógica, MCMark para workload padrão, MC Runtime Test para boot e HeadlessMC para CI. GPU/FPS exigem cliente real em hardware apropriado; headless não valida performance gráfica.

| ID | Cenário | Medições e asserts |
|---|---|---|
| B01 | Cold/warm boot/menu | startup phases, heap, threads, no uncaught errors |
| B02 | Create/load world | first playable, registry/worldgen, complete spawn |
| B03 | Idle camera no shader | baseline FPS/MSPT/CPU/RAM; fixed cap explicit |
| B04 | Existing chunks walk/fly | frame tails, load/rebuild/I/O, no unintended generation |
| B05 | New chunks flight | chunks/s, per-stage/feature, backlog, completeness |
| B06 | Forest dense / procedural trees | generation and rendering, tree counts/borders |
| B07 | Village/NPC/pathfinding | entity AI, MSPT, count, simulation invariants |
| B08 | Complex structure / machines | block entities, render, scheduled ticks |
| B09 | Shader/PBR off/on | GPU/CPU phases, resource use, visual checks |
| B10 | DH off/on, same workload | LOD throughput/backlog, quality policy, CPU contention |
| B11 | DH Turbo/other generator variants | stage completeness, duplicate work, same-world invariants |
| B12 | Sustained exploration 30–60min | heap post-GC slope, native/GL growth, queues, crashes |
| B13 | Repeated enter/exit worlds | world/level/thread/resource leaks |
| B14 | Repeated dimension swaps | entity/chunk/resource release and correctness |
| B15 | Resource/shader reload cycles | GL ledger, heap/native, error-free reload |
| B16 | Multiplayer/dedicated | sides, packet handling, tick, optional client integration |
| B17 | Crash/freeze/OOM synthetic | incident capture, durability, correct confidence |
| B18 | Profiler overhead | Off vs Passive/Standard/Investigation on identical workload |

Use warmup exclusion, no background benchmark overlap, same process reset conditions, at least 3 repetitions for ordinary runs (prefer 5+ for noisy/small changes), randomized/alternated baseline-candidate order, report median/range and sample count, raw distributions and variability. Long runs may be fewer if cost justified; mark insufficient statistical power. No claim of improvement from non-comparable environment. Use practical regression tolerances (configurable, e.g. 5% frametime/MSPT and 10% memory/throughput initially; derive from measurement noise before gate); define sign of metric, confidence and absolute change. Functional invariants are hard gates: no world corruption, feature omission not allowed by policy, new crashes, missing structures or gameplay regressions. Screenshots for visual sanity with deterministic camera and tolerance; don't require exact pixel identity when shaders nondeterministic.

### 7.2 Dependency-aware mod isolation

Implement `plan` (read-only) first; parse Forge metadata, version ranges, required/optional dependencies, nested jars and protected set (Forge/core/libs/mandatory mods, observatory, test harness). Detect missing metadata, ambiguous providers, constraints and cyclic dependency groups. Preserve exact original manifest, operate in cloned isolated instance with separate config/saves/logs/cache as appropriate. Never mutate originals. Invalid launch caused by missing dependency is `INVALID`, not reproduction.

Test oracle must be explicit: exit/crash signature, error matcher, freeze duration, frame/tick p99 threshold, heap slope or functional failure. Same scenario, seed and timeout, retry flaky outcomes, capture trace. States PASS / FAIL / INVALID / INCONCLUSIVE / TIMEOUT. Binary search only for monotonic single-culprit behavior; use dependency closure, delta debugging (`ddmin`), interaction/pair tests where indicated, cache outcomes by modset + config fingerprint, test complement, and confirm minimal failure set with add-back/reintroduce controls. May not find unique culprit. Report combinations, reproducibility and limitations. Queue runs sequential by default; don't exhaust machine or license sessions. Abort safely; resume from checkpoints; explicit permission before any cleanup of isolated data; never delete originals.

### 7.3 Developer handoff / fix validation

Export `incident.zip` or `session.zip` with manifest, machine-readable findings, timeline subset, stacks, relevant log slices/redaction report, version/commit/hash, comparison metrics, reproduction scenario and Markdown summary. No `.hprof` in default bundle; include only explicit opt-in. A finding should generate a work item with suspected code location, evidence, missing data, reproduction, proposed investigative approach, regression tests and success criteria. Link repo/commit if verified; no fabricated line numbers.

For actual mod fixes (separate phase/repo, only on disposable branch): inspect source and license, reproduce baseline, implement one narrowly scoped fix, add unit/GameTest/runtime test, run baseline/candidate on same scenario, validate correctness/visual/worldgen, provide diff and metrics, keep rollback. Never auto-remove mod or silently patch jar. If source unavailable, suggest config/compatibility alternative with evidence and caveats.

## 8. TEST STRATEGY — OBRIGATÓRIA, NÃO OPCIONAL

### 8.1 Unit / contract / integration

JUnit 5 for pure Java core (or equivalent documented), test clock/duration conversion, wrap/overflow, parent/child/nesting, async links, self vs inclusive time, parallel spans (no double count), sampling error and coverage, percentiles and 1% lows, schema validation, bounded ring buffer wrap/drop, concurrent producers, aggregation/cardinality, writer/recovery, attribution ambiguity, rule positives/negatives, redaction, file paths, authorization and config validation.

Concurrency stress: multiple producer threads, queue full, writer slow, stop/start while events pending, world unload, exception thrown within traced call, GL context change, no retained references after teardown. Check no deadlock, ordering guarantees, lost events counted and no unbounded allocations. Fuzz corrupt/incomplete traces/logs, huge line, schema versions, invalid timestamps and malicious ZIP paths; fail safely.

Integration: Forge 47.x exact target + at least one other compatible patch version if feasible, Java 17, client and dedicated server. Optional integrations absent/present/version mismatch; no hard dependencies on unavailable classes, no classloading crash in dedicated server. Check mixin application, `require`/expected hooks for mandatory targets and fail-soft for optional adapters, verify refmap/reobf jar outside dev. Keep per-adapter `supported / partial / unsupported / untested` matrix.

### 8.2 Synthetic fault fixtures

Create dev-only fixtures toggled by command/config, bounded, reproducible, with known owners and exact fault duration/size. Do NOT create uncontrolled memory exhaustion in production; run crash/OOM tests in isolated JVM with explicit memory/time/disk limits.

| Test | Injected problem | Expected detection and negative control |
|---|---|---|
| T01 | 80 ms render-thread delay | correct frame outlier and thread; sleep not CPU busy |
| T02 | 80 ms CPU busy-work vs 80 ms sleep | similar wall but distinct CPU time; attribution correct |
| T03 | Slow server tick >50 ms | tick ID and stage; client frame separate |
| T04 | Worker lock held, waiter blocked | waiter/owner links and wait duration; idle executor not flagged |
| T05 | Controlled two-thread deadlock | watchdog report and graph, only isolated test process |
| T06 | Bounded allocation burst | allocation churn/GC, no persistent leak finding |
| T07 | Retain released world/chunk sentinel | weak ref remains, optional heap path; released object control |
| T08 | Bounded cache with eviction | plateau/no leak after warmup; compare unbounded-like fixture with hard cap |
| T09 | Direct buffer allocation/release | native or direct pool metrics if available; avoid false owner attribution |
| T10 | GL texture/buffer create/delete and intentionally retained fixture | ledger counts/context and estimates; release cleanup; skip headless |
| T11 | Known GPU workload / timer queries | actual GPU duration nonblocking and delayed; unavailable shown correctly |
| T12 | Slow worldgen feature registry ID | phase + feature attribution, baseline stage invariant |
| T13 | Duplicate task/feature request | detect executed duplication; coalesced/cancelled requests not false positive |
| T14 | Skipped expected generation stage | completeness failure; declared LOD approximation control |
| T15 | Intentional ticket retention | owner/reason, expiry vs protected spawn ticket |
| T16 | Worker pool backlog | queue age and execution wait, overflow handled |
| T17 | Event listener invoked excessively | event owner, count, timing and preserved semantics |
| T18 | Two mixins on same method | overlap observed; compatible overlap not called confirmed conflict |
| T19 | Heavy entity/block entity | aggregate/per-instance distinction, spatial lookup |
| T20 | Known network packet burst | correct channel/rate, no payload logged |
| T21 | Slow disk read/write fixture | I/O event and correlated wait; async unrelated not blamed |
| T22 | Repeated log/exception | dedupe, rate, nested cause, redaction |
| T23 | Deliberate Java exception/isolated OOM/native-log fixture | incident artifacts, partial evidence, no false claims |
| T24 | External forced termination of disposable JVM | durable trace recovered, reason unknown unless evidence |
| T25 | Heartbeat freeze with UI disconnected | watchdog capture, no automatic kill/restart |
| T26 | Disk full / slow consumer / ring overflow | gameplay continues where safe, drops visible, no silent corruption |
| T27 | Unknown/shared JAR ownership | candidates + unknown, no fabricated mod ID |
| T28 | Repeated world/resource unloads with observatory only | profiler memory stabilizes, no listener/thread/resource leak |
| T29 | Mod bisect dependency/interaction fixture | INVALID not FAIL; isolate combination and reproduce |
| T30 | Baseline/candidate known speed difference | regression gate sign, non-comparable runs excluded |
| T31 | Cross-process clock offset / process restart | clock uncertainty shown and PID reuse safe |
| T32 | API unauthorized/CORS/path traversal/export zip safety | denial; normal local authorized workflow works |

For each test store setup, expected result, actual, evidence file, platform, commit, PASS/FAIL/SKIP with reason. A skip is not a pass. Synthetic IDs must never be confused with real modpack findings.

### 8.3 Real game / compatibility / UI tests

- Forge GameTest for tick/worldgen invariants and adapters suitable for server-side. MCTest or verified equivalent for client input, camera route, GUI opening, reload and screenshots. MC Runtime Test/HeadlessMC for boot; real client/GPU for render tests. Test baseline vanilla+Forge, minimal profiler mod set, actual pack copy and selected combinations of renderers/DH/worldgen. Use installed mods/version hashes; explicitly mark unavailable hardware/pack as not tested.
- JDK Windows PowerShell and Linux shell smoke, client/dedicated build/start/stop, commands permissions, optional native backend absence, disabled collectors, reconnect, export/import and offline session open.
- Dashboard: unit tests (Vitest or equivalent), browser E2E with Playwright (use stable data-test IDs), offline sample fixture, live data from real smoke session, filter/sort/search, zoom linked panels, worst frame drilldown, incident export, compare run, bisect validation, empty/loading/error/partial states, keyboard navigation/contrast, responsive and performance with large sessions (e.g. 1M events query/paginate, no full browser materialization). Test API contract and denied mutations. Build production UI and serve locally without external assets. Save screenshots and traces as evidence.
- Soak: at least 30–60 min on representative scenario, stress test longer if resources available. Check CPU/heap/VRAM, pending queries, writer backlog, GC, drops, storage quota, repeated unload/close. Test with shaders and LOD; verify instrumentation doesn't alter visuals or worldgen under same deterministic configuration.
- Benchmark overhead as defined earlier. Include baseline raw artifacts, environment manifest, runs, statistical caveats and actual result. If no actual pack/hardware, deliver measured minimal environment results plus exact scripts for user-side execution and list blocked real scenarios.

### 8.4 CI / quality gates

GitHub Actions (or existing CI) with Java 17, Gradle Wrapper, pinned dependencies, lint/format, core unit, schema/contract, Forge build/reobf, server GameTest, runtime boot test with compatible versions; frontend build/unit/E2E fixtures, CLI/watchdog unit tests; artifact upload logs/test summaries and JAR. On Windows runner and Linux runner where feasible. GPU benchmarking on explicit local/self-hosted runner, not fake headless substitute. Pin tool versions/action refs, review licenses and dependencies, avoid secrets in outputs. Separate fast PR checks from long optional suites. Never require external services for basic tests. Release checklist includes fresh installation and clean instance verification.

## 9. IMPLEMENTATION MILESTONES AND ACCEPTANCE CRITERIA

M0 — Audit & baseline: inventory, source audit with commits/licenses, architecture/schema ADR, Forge build, vanilla test instance and baseline. No unsupported upstream claim. Evidence: build logs, audit docs and benchmark manifest.

M1 — Core + basic in-game telemetry: frame/tick counters, CPU/heap/GC basic metrics, modlist, capabilities, configurable modes, bounded event queues, command/HUD. Evidence: JAR boots client and dedicated, captures real session, T01–T03/basic contract pass.

M2 — Timeline + persistence + watchdog: durable captures, session import/export, Perfetto trace, crash recorder and recovery, external heartbeat, first working dashboard overview/frame/incident. Evidence: trace opens, kill/freeze tests, disk pressure and buffer tests.

M3 — CPU/thread/mod attribution: JFR/Spark adapter, flamegraph, thread CPU/locks, async provenance, Forge EventBus selective profiling, mod rankings. Evidence: T02/T04/T05/T16/T17/T27, known attribution and coverage.

M4 — Worldgen/LOD + ticks/entities: per-stage, per-feature, chunks/tickets, heatmaps, entity rankings, DH/Branched/SuperChunk/C2ME adapters when accessible, completeness checker. Evidence: T12–T16/T19, B05–B11 with policy. Baseline and adapters absent both boot.

M5 — Memory/GPU: heap/native/GC, weak reference lifecycle, dump/MAT import, resource ledger, GPU queries and GL labels, render adapters. Evidence: T06–T11/T28, B09/B12–B15 on appropriate environment. Unsupported GPU data clearly marked.

M6 — Startup/network/I/O/mixin/crash rules: detailed phase instrumentation, packets and I/O, conflict index, deterministic findings and evidence navigation. Evidence: T18/T20–T25 and negative controls; no false certainty, no payload leakage.

M7 — Benchmark Lab/bisect + UI finish: scenario executor, reproducible routes, comparisons/gates, dependency-aware ddmin, all dashboard pages, CLI/API and optional MCP read-only. Evidence: T29–T32, browser E2E, actual run and comparison artifacts.

M8 — Hardening/release: overhead/soak, compatibility matrix, full pack evaluation if accessible, documentation, distributions, complete feature status. Evidence: B18 and actual measurements, release smoke, SHA-256, reproducible build instructions. Fix collector bottlenecks before optimizing other mods.

Keep `docs/ROADMAP.md` as checklist with status `implemented + tested`, `implemented + untested`, `partial`, `blocked`, `not implemented`. Each phase includes commit, tests, evidence and limitations. No milestone marked complete merely because files/classes exist. You may reorder independent tasks if justified in ADR; preserve dependency gates. Prioritize working vertical slices before broad UI scaffolding. If execution environment constrains completion, deliver the maximum working slice and precise remaining tasks, not claims of future work.

## 10. TOOLS AND COMMANDS TO USE / VERIFY

Use standard tooling rather than reinventing proven analysis. Confirm all syntax against installed version; commands below are starting points, not claims that all flags are supported by every build.

### Spark (client/server side)

```text
/sparkc profiler start --timeout 120
/sparkc profiler start --thread * --timeout 120
/spark profiler start --only-ticks-over 50 --timeout 120
/spark gcmonitor
/spark heapsummary
/spark heapdump
/spark profiler start --alloc --timeout 60
```

Validate backend and version flags; allocation profiling and native sampling availability platform-dependent. Avoid accidental upload of profiles. Systrace `/ste`, `/ste jfr start`, `/ste jfr stop` and Chunk Loading Profiler `/profilechunk 1200` are candidates to verify against actual docs/command registration. Vanilla profiler `F3+L`, `Shift+F3` and `/jfr start`/`/jfr stop` where supported. See Forge debug profiler docs. Capture output files, map timeline and import if format permits.

### JDK 17 (external, Windows/Linux)

```powershell
jcmd -l
jcmd 12345 help
jcmd 12345 JFR.start name=modpack settings=profile duration=120s filename=modpack.jfr
jcmd 12345 Thread.print -l
jcmd 12345 GC.class_histogram
jcmd 12345 GC.heap_dump heap.hprof
jcmd 12345 VM.native_memory summary
```

Replace PID with actual process. JFR duration/ring settings and file locations verified in environment. Use `GC.class_histogram`/heap dump only explicit/manual or guarded opt-in due pauses/disk cost. NMT requires startup flag and may not capture all external native allocations. Suggested JVM args only for diagnostic clone, with pre-created `diagnostics` directory, sufficient space and correct launcher quoting:

```text
-XX:NativeMemoryTracking=summary
-XX:+HeapDumpOnOutOfMemoryError
-XX:HeapDumpPath=./diagnostics
-XX:ErrorFile=./diagnostics/hs_err_pid%p.log
-Xlog:gc*,safepoint:file=./diagnostics/gc.log:time,uptime,level,tags:filecount=5,filesize=20M
```

Use JDK Mission Control/VisualVM for independent confirmation; Eclipse MAT/Jifa for retained size and paths to GC roots; RenderDoc/Nsight for selected frame capture with debug labels; Perfetto for traces. Verify availability/licensing of tools; no requirement for paid YourKit/JProfiler. See apêndice de links.

## 11. ENTREGÁVEIS FINAIS E DEFINITION OF DONE

- Repositório com código fonte versionado, build reprodutível, licenses/NOTICE, Gradle Wrapper e dependências fixadas; sem jars proprietários de Minecraft ou dados privados.
- JAR Forge 1.20.1 Java 17, opcional agent JAR, dashboard assets, watchdog/CLI, scripts PowerShell e shell, instruções instalação e desinstalação. Optional dependencies não bloqueiam modo básico.
- Arquivos de exemplo e configs com defaults seguros, profiles passive/standard/investigation/deep, schema docs, API docs e integração Muse opcional documentada.
- UI funcional com todas as páginas implementadas ou explicitamente reportadas como incompletas; screenshots das páginas reais, no mock as evidence. Import/export local, standalone incident view após crash.
- Testes unitários, sintéticos, integração, GameTest, browser e runtime; resultados reais e motivos para skips. Relatórios de overhead e compatibilidade, benchmark dataset e reproduções. Evidência de startup/real gameplay onde ambiente permitir.
- `docs/REFERENCES.md` preservando todos os links úteis do apêndice + anotações de auditoria por repo, licenças e commits. `docs/KNOWN_LIMITATIONS.md`, troubleshooting e roadmap atualizado.
- Export `diagnostics` com evidências legíveis por humano e máquina. Incluir sample de uma falha sintética validada (labels claros) e, se possível, uma sessão real do modpack com findings, sem confundir ambas.
- Resumo final com funcionalidades realmente implementadas, comandos executados, builds, testes PASS/FAIL/SKIP, artefatos/paths, commits, overhead medido, bloqueios, riscos e próximos itens. Indique claramente o que não foi possível testar. Não diga “100% completo” se houver features pendentes.

**Critério principal:** ao abrir uma sessão real, o usuário deve conseguir selecionar um frame ou tick lento, ver o que ocorreu nas threads e subsistemas, localizar evidências e candidatos de mod/método/mixin, investigar heap/chunk/LOD quando pertinente, exportar uma reprodução, e comparar baseline vs correção sem depender de adivinhação. O sistema deve sobreviver a falhas e não se tornar o principal gargalo do próprio modpack.

---

## APÊNDICE — REFERÊNCIAS E RECURSOS PARA AUDITORIA

# Catálogo de referências — Modpack Observatory

Pesquisa de 09/12/2026. URLs para auditoria e reaproveitamento técnico. Este catálogo preserva as referências relevantes da pesquisa anterior e acrescenta documentação de implementação/testes. Não é uma lista de dependências que devem ser instaladas simultaneamente.

**Legenda:** V = página/documentação localizada na revalidação de 09/12/2026; R = referência conhecida ou preservada da pesquisa anterior, mas não revalidada individualmente nesta etapa; I = referência conceitual sem código/compatibilidade confirmados. V não significa licença auditada, build testada, compatibilidade completa ou versão mais recente garantida. O agente deve abrir cada URL antes de usar, verificar link canônico, licença/SPDX, commit/tag, versão Minecraft/loader/Java, APIs, releases e dependências. Se inválido, localizar a fonte oficial e registrar substituição; não usar mirrors desconhecidos. Não instalar ferramentas conflitantes no mesmo benchmark. Não copiar código sem autorização da licença.

## A. Referências prioritárias — estudar primeiro

| Projeto | Links | Status e uso recomendado |
|---|---|---|
| Lucas Willuweit / Modpack Engineer | [Site](https://modpackengineer.com/) · [Autor](https://modpackengineer.com/about/lucas-willuweit) · [Redes](https://linktr.ee/modpackengineer) | V para autor, I para Framewatch. Não foi confirmado repositório público do Framewatch; inspiração, não dependência. |
| TaskManager | [GitHub](https://github.com/Wueffi/TaskManager) · [Modrinth](https://modrinth.com/mod/taskmanager/) · [CurseForge](https://www.curseforge.com/minecraft/mc-mods/taskmanager) · [Vídeo](https://www.youtube.com/watch?v=YeJJnLdL9i0) | V; profiler de cliente Fabric, versões modernas. Auditar atribuição, data model, UI e render buckets; port seletivo se licenciado, não instalar diretamente em Forge. |
| What's Laggin? | [CurseForge](https://www.curseforge.com/minecraft/mc-mods/whats-laggin) · [Arquivos 1.20.1](https://www.curseforge.com/minecraft/mc-mods/whats-laggin/files/all?page=1&pageSize=20&showAlphaFiles=hide&version=1.20.1) | V; build Forge 1.20.1 localizada. Inspecionar relatórios/hooks e licença; usar como profiler independente. Versão específica deve ser confirmada, pois resultados da pesquisa divergem entre releases. |
| GradleMC | [GitHub](https://github.com/SoumyajitXD/GradleMC) · [CurseForge](https://www.curseforge.com/minecraft/mc-mods/gradlemc) · [Build Forge 1.20.1](https://www.curseforge.com/minecraft/mc-mods/gradlemc/files/8608438) | V; documentação informa v1.1.0 Forge 1.20.1 e Kotlin for Forge; avaliar UI, relatórios e diagnóstico integrado. |
| Spark | [GitHub](https://github.com/lucko/spark) · [Documentação](https://spark.lucko.me/docs/) · [CurseForge](https://www.curseforge.com/minecraft/mc-mods/spark) · [Exemplo build Forge](https://www.curseforge.com/minecraft/mc-mods/spark/files/4738952) | V para build Forge; motor de profiling, comandos, formatos/integração offline, amostragem e saúde de ticks. |
| Systrace | [GitHub](https://github.com/AweiMC/Systrace) · [Modrinth](https://modrinth.com/mod/systrace) · [CurseForge](https://www.curseforge.com/minecraft/mc-mods/systrace) | V; builds Forge 1.20.1; estudar export de mixin/thread/JFR. |
| Observable | [CurseForge](https://www.curseforge.com/minecraft/mc-mods/observable) · [Modrinth](https://modrinth.com/mod/observable) | V para CurseForge/build Forge 1.20.1; seguir link de código do projeto. Entity/block entity profiling e localização. |
| MangoHudMC | [GitLab](https://gitlab.com/AltRossell/mangohudmc) · [CurseForge](https://www.curseforge.com/minecraft/mc-mods/mangohudmc) | V; builds Forge 1.20.1; HUD, frametime, 1%/0.1% lows, GC markers, CSV benchmarks. |
| FrameGuard | [CurseForge](https://www.curseforge.com/minecraft/mc-mods/frameguard) | V; Forge 1.20.1; stutters/monitoring. Otimizações podem confundir o baseline; desabilitar quando possível ou testar separadamente. |
| Crash Assistant | [GitHub](https://github.com/KostromDan/Crash-Assistant) · [CurseForge](https://www.curseforge.com/minecraft/mc-mods/crash-assistant) · [Modrinth](https://modrinth.com/mod/crash-assistant) | V para repo e CurseForge; GUI pós-crash, logs/hs_err/modlist, classificação; confirmar branch 1.20.1. |
| CrashSleuth | [GitHub](https://github.com/Holo795/CrashSleuth) · [Docs](https://holo795.github.io/CrashSleuth/) | V; regras de análise, prelaunch, bisect, MCP de leitura e casos reais. Verificar suporte específico ao Forge alvo; referência mesmo sem port direto. |
| MCMark | [GitHub](https://github.com/Camawama/MCMark) · [README](https://github.com/Camawama/MCMark/blob/main/README.md) | V; Forge 1.20.1, Forge 47.4+ documentado. Benchmark workload, ambiente, comparabilidade e hashes. |
| MCTest | [Site](https://mctest.coolerpromc.com/) · [Getting Started](https://mctest.coolerpromc.com/guide/getting-started) · [Tips](https://mctest.coolerpromc.com/guide/tips) · [Maven](https://maven.coolerpromc.com/releases/) | V; artefato Forge 1.20.1 documentado; testar automação de cliente, câmera, freeze/step e GameTests. Usar instruções/versões do projeto. |
| Why Loaded | [CurseForge](https://www.curseforge.com/minecraft/mc-mods/why-loaded) · [Build Forge 1.20.1](https://www.curseforge.com/minecraft/mc-mods/why-loaded/files/9640445) | V; motivo de chunks carregados/tickets; referência para diagnóstico de retenção. |
| OpenGLDebug | [GitHub](https://github.com/Drullkus/OpenGLDebug) · [Branch 1.20.1](https://github.com/Drullkus/OpenGLDebug/tree/1.20.1) | V; debug labels/annotations para RenderDoc; confirmar loader e integração real. |
| Perfetto | [Site](https://perfetto.dev/) · [GitHub](https://github.com/google/perfetto) · [Docs](https://perfetto.dev/docs/) · [Chrome JSON trace](https://perfetto.dev/docs/getting-started/other-formats) · [UI](https://ui.perfetto.dev/) | R; formato e visualização temporal, análise offline/local. Evitar enviar traces sensíveis; preferir UI local. |
| Modpack Dev Wiki | [Lista de profiling/debug Forge 1.20.1](https://modpack-dev-knowledgebase.github.io/modpack-dev-wiki/wiki/useful-mods/profiling/1.20.1/forge/) | V; catálogo adicional de mods e fontes canônicas. |

## B. CPU / JVM / memória / GC

| Projeto / recurso | Link | Status / uso |
|---|---|---|
| async-profiler | https://github.com/async-profiler/async-profiler | R; native sampling CPU, alloc e lock conforme suporte do SO; não presumir Windows. |
| Oracle JDK 17 Troubleshooting | https://docs.oracle.com/en/java/javase/17/troubleshoot/diagnostic-tools.html | R; JVM diagnostics. |
| jcmd JDK 17 | https://docs.oracle.com/en/java/javase/17/docs/specs/man/jcmd.html | R; comandos, impacto e syntax. |
| JFR Java 17 API | https://docs.oracle.com/en/java/javase/17/docs/api/jdk.jfr/module-summary.html | R; custom events, recording e consumers. |
| JMX / management | https://docs.oracle.com/en/java/javase/17/docs/api/java.management/module-summary.html | R; ThreadMXBean, MemoryMXBean, BufferPoolMXBean, GC. |
| Java Instrumentation | https://docs.oracle.com/en/java/javase/17/docs/api/java.instrument/module-summary.html | R; agent opcional e transformer. |
| Java attach | https://docs.oracle.com/en/java/javase/17/docs/api/jdk.attach/module-summary.html | R; disponibilidade e limitações. |
| VisualVM | https://visualvm.github.io/ | R; validação independente. |
| JDK Mission Control | https://github.com/openjdk/jmc | R; análise JFR. |
| Eclipse MAT | https://eclipse.dev/mat/ | R; dominator tree/retained size/GC roots. |
| Eclipse Jifa | https://eclipse-jifa.github.io/jifa/ | R; análises JVM e heap. |
| AllTheLeaks | https://github.com/pietro-lopes/AllTheLeaks | R; padrões de leaks reais e correções; auditar compatibilidade/licença. |
| ModernFix | https://github.com/embeddedt/ModernFix | R; padrões de inicialização, memória, deadlocks e otimizações. |
| Memory Leak Fix Modern Port | https://www.curseforge.com/minecraft/mc-mods/memory-leak-fix-modern-port | R; validar página/build; padrões de leak. |
| YourKit | https://www.yourkit.com/ | R; profiler comercial opcional. |
| JProfiler | https://www.ej-technologies.com/jprofiler | R; profiler comercial opcional. |
| OSHI | https://github.com/oshi/oshi | R; telemetria multiplataforma; conferir métricas/process APIs. |
| Forge Profiler | https://modrinth.com/mod/forgeprofiler | R; verificar existência, versão e cobertura antes de recomendar. |
| More Profiling | https://modrinth.com/mod/more-profiling | R; startup profiling, verificar loader/versão. |
| Loading Profiler | https://www.curseforge.com/minecraft/mc-mods/loading-profiler-forge-neoforge | V; build 1.20.1 localizada; startup timings. |
| Performance Analyzer | https://www.curseforge.com/minecraft/mc-mods/performance-analyzer | V; diagnóstico de fenômenos/carga, verificar arquivo alvo e limitações. |

## C. Renderização / GPU / frame

| Projeto / recurso | Link | Status / uso |
|---|---|---|
| RenderDoc | https://github.com/baldurk/renderdoc | R; captura de frame e draw calls. |
| RenderDoc docs | https://renderdoc.org/docs/ | R; debug/capture. |
| NVIDIA Nsight Graphics | https://developer.nvidia.com/nsight-graphics | R; análise de GPU, verificar suporte a OpenGL/driver atual. |
| NVML | https://developer.nvidia.com/management-library-nvml | R; telemetria NVIDIA, limitações WDDM/process. |
| NVML API | https://docs.nvidia.com/deploy/nvml-api/ | R; métricas e availability. |
| LWJGL | https://www.lwjgl.org/ | R; APIs Java/OpenGL disponíveis na versão do jogo. |
| OpenGL Timer Query | https://www.khronos.org/registry/OpenGL/extensions/ARB/ARB_timer_query.txt | R; consultas temporais, não bloqueantes. |
| KHR_debug | https://registry.khronos.org/OpenGL/extensions/KHR/KHR_debug.txt | R; debug labels/groups. |
| Frame Profiler | https://www.curseforge.com/minecraft/mc-mods/frame-profiler | V; Fabric 26.3 segundo página localizada; apenas inspiração para render buckets/API. |
| BenchBurner | https://modrinth.com/project/benchburner | R; overlay/bench export, verificar versão. |
| Embeddium | https://github.com/embeddedt/embeddium | R; adapter renderer; inspecionar branch/build instalada. |
| Oculus | https://github.com/Asek3/Oculus | R; shader adapter, verificar branch. |
| Iris | https://github.com/IrisShaders/Iris | R; shader reference; não assumir compatibilidade Forge. |
| Sodium | https://github.com/CaffeineMC/sodium | R; renderer reference; usar versão/port efetivamente instalado. |

## D. Worldgen / chunks / LOD / rede

| Projeto / recurso | Link | Status / uso |
|---|---|---|
| Chunk Loading Profiler | https://www.curseforge.com/minecraft/mc-mods/chunk-loading-profiler | V para referência 1.20.1 encontrada; verificar artefato oficial/loader e comando. |
| Cyanide | https://modrinth.com/mod/cyanide · https://github.com/alcatrazEscapee/cyanide | R; erros features/codec/datapack. |
| ChunkDebug | https://github.com/senseiwells/ChunkDebug | R; referência Fabric/tickets e visualization, não instalar diretamente sem build adequada. |
| LagMap | https://modrinth.com/mod/lagmap | R; heatmaps de chunks, validar versão. |
| ChunkSense | https://modrinth.com/mod/chunksense | V; smart chunk loading/watchdog; não misturar otimizações com baseline. |
| Distant Horizons | https://modrinth.com/mod/distanthorizons/ · https://gitlab.com/distant-horizons-team/distant-horizons | V para páginas/repo, confirmar commit exato da versão instalada. LOD, queue, DB, rendering. |
| C2ME upstream | https://github.com/RelativityMC/C2ME-fabric | R; arquitetura de concorrência, não instalar no Forge. |
| C2ME Forge candidate | https://github.com/SebastianDanielFrenz/c2me-forge/tree/forge/1.20.1 | V; port candidato documentado, não presumir que seja o do usuário. |
| Packet Profiler | https://www.curseforge.com/minecraft/mc-mods/packet-profiler | V; Forge 1.20.1 localizado, validar recursos. |
| PacketProbe | https://www.curseforge.com/minecraft/mc-mods/packetprobe | V; Forge 1.20.1 client-side. |
| Network Analyzer | https://www.curseforge.com/minecraft/mc-mods/network-analyzer | R; confirmar build/funcionalidades. |
| Forge ChunkEvent.Load docs | https://lexxie.dev/forge/1.20.1/net/minecraftforge/event/level/ChunkEvent.Load.html | V; referência de API 1.20.1, confirmar no source/mappings. |
| Forge ChunkDataEvent.Load docs | https://mcstreetguy.github.io/ForgeJavaDocs/1.20.1-latest/net/minecraftforge/event/level/ChunkDataEvent.Load.html | V; evento assíncrono durante deserialização; não tocar mundo/thread indevidamente. |

**Mods customizados e forks locais:** DH Turbo, Branched, SuperChunk, Voxe CDGen, DH CDGen, Seedgen Vox/Volcanite, Terra/Hydrogen e Opticore Living Horizons Lux GPU Generator. Não há URLs/commits confirmados neste catálogo para as versões específicas do usuário; o Muse deve descobrir os repos/pastas reais no workspace e registrá-los no audit. Não substituir por projeto homônimo sem validação.

## E. Crash / mixin / isolamento

| Projeto / recurso | Link | Status / uso |
|---|---|---|
| Not Enough Crashes Forge | https://www.curseforge.com/minecraft/mc-mods/not-enough-crashes-forge | R; verificar branch e versão. |
| Mixin Conflict Helper | https://github.com/isXander/MixinConflictHelper | R; explicação de falhas e apresentação. |
| Too Many Crashes | https://www.curseforge.com/minecraft/mc-mods/too-many-crashes | R; validar existência/loader e funções. |
| MC Crash Doctor | https://github.com/pop1022/mc-crash-doctor | R; regras, validar fonte/licença. |
| Mod Bisect Tool | https://github.com/Qendolin/mod-bisect-tool | R; técnicas de isolamento. |
| Binary Search Mod Manager | https://github.com/RoarkCats/binary-search-mod-manager | R; dependency-aware bisect, verificar código. |
| Minecraft Binary Search Tool | https://github.com/Redwood4413/MinecraftBinarySearchTool | R; isolamento. |
| SpongePowered Mixin | https://github.com/SpongePowered/Mixin | R; transforms/configs, usar versão embutida pelo Forge. |
| Mixin wiki | https://github.com/SpongePowered/Mixin/wiki | R; injection, debugging, refmaps. |
| MixinExtras | https://github.com/LlamaLad7/MixinExtras | R; optional dependency, verificar compatibilidade. |
| ASM | https://asm.ow2.io/ | R; bytecode inspection e instrumentação seletiva. |
| ModLauncher | https://github.com/McModLauncher/modlauncher | R; transforms e lifecycle. |
| Forge EventBus | https://github.com/MinecraftForge/EventBus | R; dispatch/listener instrumentation, estudar versão exata. |
| Delta Debugging | https://www.st.cs.uni-saarland.de/dd/ | R; ddmin e isolamento de combinações. |

## F. Build, testes e benchmarking

| Projeto / recurso | Link | Status / uso |
|---|---|---|
| Forge 1.20.1 docs | https://docs.minecraftforge.net/en/1.20.1/ | R; documentação alvo. |
| Forge source | https://github.com/MinecraftForge/MinecraftForge | R; selecionar branch/tag 1.20.1/47.x. |
| Forge MDK | https://files.minecraftforge.net/net/minecraftforge/forge/index_1.20.1.html | R; MDK/build exato. |
| ForgeGradle | https://github.com/MinecraftForge/ForgeGradle | R; toolchain, mappings, reobf. |
| Forge GameTest | https://docs.minecraftforge.net/en/1.20.x/misc/gametest/ | R; verificar docs exatas 1.20.1. |
| Forge Debug Profiler | https://docs.minecraftforge.net/en/latest/misc/debugprofiler/ | V para docs atuais; confirmar diferenças 1.20.1. |
| Parchment | https://parchmentmc.org/ | R; mappings opcionais, fixar versão. |
| MC Runtime Test | https://github.com/headlesshq/mc-runtime-test | V; CI de boot, selecionar versão compatível com Java 17. |
| MC Runtime Test Mod | https://github.com/headlesshq/mc-runtime-test-mod | V; runtime test across loaders. |
| HeadlessMC | https://github.com/headlesshq/headlessmc · https://headlesshq.github.io/headlessmc/launch/ | V; launcher CI/headless, não usar para medir performance GPU. |
| Benchmark Mod | https://github.com/youyiMC/Benchmark-Mod | R; referência NeoForge, verificar existência/versão. |
| JUnit 5 | https://junit.org/junit5/ | R; unit tests Java. |
| Playwright | https://playwright.dev/ | R; dashboard E2E. |
| Vitest | https://vitest.dev/ | R; testes frontend. |
| SQLite | https://sqlite.org/ | R; índice local, não writer síncrono no hot path. |
| React | https://react.dev/ | R; opção frontend. |
| Svelte | https://svelte.dev/ | R; alternativa frontend, escolher uma. |
| OpenAPI | https://spec.openapis.org/ | R; contrato API. |
| MCP | https://modelcontextprotocol.io/ | R; API opcional para agentes, read-only default. |
| Gradle Wrapper | https://docs.gradle.org/current/userguide/gradle_wrapper.html | R; reproducible build. |
| GitHub Actions | https://docs.github.com/en/actions | R; CI. |

## G. Registro obrigatório de auditoria para cada fonte

```text
Project:
Canonical URL:
Checked at:
Commit/tag/release:
License + file/link:
Minecraft / loader / Java:
Relevant modules/classes:
Verified capabilities:
Unverified assumptions:
Decision: integrate / port / reference-only / reject / unavailable
Compatibility evidence:
Tests required:
Attribution / NOTICE requirements:
```

Nenhum link deste catálogo garante funcionamento, direito de reutilização ou compatibilidade entre mods. A pesquisa não realizou execução real dos JARs nem auditoria completa do código. A validação faz parte do primeiro milestone do Muse.

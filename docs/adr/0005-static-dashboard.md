# ADR 0005 — Dashboard estático offline (sem React/Svelte)

- **Status:** accepted (2026-12-09)
- **Contexto:** o prompt sugeria TypeScript + React/Svelte para o dashboard.
- **Decisão:** dashboard como HTML/CSS/JS estático, sem build, sem CDN,
  servido por `python3 -m http.server` ou pelo `api_server.py`.
- **Motivo:** funciona offline imediatamente, sem `npm install`, sem
  dependência de rede ou toolchain de frontend; o volume de UI desta
  fatia (17 páginas, tabelas, gráficos simples, flamegraph em SVG)
  não justifica um framework. A API local continua versionada
  (`/v1/*`) e pode servir qualquer frontend futuro.
- **Consequência:** o flamegraph interativo (M7) foi implementado em
  JS estático sem precisar de framework, o que confirma a decisão
  para esta fatia. Se o dashboard crescer (heatmaps de milhões de
  chunks, E2E com Playwright, edição complexa de estado), reavaliar
  React ou Svelte e registrar aqui. Nada no coletor ou na API depende
  desta escolha.

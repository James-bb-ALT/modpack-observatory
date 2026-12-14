/* Modpack Observatory dashboard — static, offline, no external assets.
   Loads a real session JSONL (file picker or local API), computes all
   statistics in JS from the loaded data, and never invents data:
   anything not present in the session is labelled "not measured" /
   "not implemented in this slice". */
"use strict";

// Large recordings exceed the engine's function argument limit with spread.
const maximum = values => values.reduce((a, b) => Math.max(a, b), -Infinity);
const minimum = values => values.reduce((a, b) => Math.min(a, b), Infinity);

const PAGES = ["Overview", "Frame Inspector", "Timeline", "CPU/Threads", "Mods", "Memory",
  "Worldgen", "Entities/Ticks", "GPU/Render", "Network/I/O", "Startup",
  "Mixins/Events", "Incidents", "Benchmark Lab", "Performance/Comparison",
  "Bisect", "Settings"];
const PARTIAL_PAGES = new Set([]);

const NAV_GROUPS = [
  { id: "overview", title: "Visão Geral", items: ["Overview", "Timeline", "Incidents"] },
  { id: "cpu", title: "Frames & CPU", items: ["Frame Inspector", "CPU/Threads", "Startup"] },
  { id: "memgpu", title: "Memória & GPU", items: ["Memory", "GPU/Render"] },
  { id: "world", title: "Mundo & Mods", items: ["Mods", "Worldgen", "Entities/Ticks", "Mixins/Events", "Network/I/O"] },
  { id: "lab", title: "Lab & Config", items: ["Benchmark Lab", "Performance/Comparison", "Bisect", "Settings"] },
];

const PAGE_META = {
  "Overview": { icon: "📊", label: "Overview", tip: "Resumo da sessão e detecção do Minecraft: KPIs de FPS/MSPT/memória, cobertura do que foi medido, mods mais ativos e piores frames." },
  "Frame Inspector": { icon: "🎞️", label: "Frame Inspector", tip: "Análise de quadros individuais: gráfico de frametime, histograma de engasgos (>33 ms / >50 ms) e lista dos piores frames." },
  "Timeline": { icon: "⏱️", label: "Timeline", tip: "Linha do tempo unificada de frames, ticks, GC, worldgen e incidentes para dar zoom e aplicar o intervalo global." },
  "CPU/Threads": { icon: "🔥", label: "CPU / Threads", tip: "Flamegraph top-down e bottom-up por thread, contenção de locks e fluxos assíncronos (requer eventos span)." },
  "Startup": { icon: "🚀", label: "Startup", tip: "Waterfall do boot do modpack (fases medidas vs não observadas antes do mod) e comparação cold vs warm start." },
  "Memory": { icon: "🧠", label: "Memory", tip: "Uso de Heap, RSS, memória nativa e VRAM ao longo do tempo, pausas de GC, taxa de alocação e suspeitos de memory leak." },
  "GPU/Render": { icon: "🎮", label: "GPU / Render", tip: "Timer queries OpenGL da GPU, recursos gráficos abertos/órfãos e diagnóstico de gargalo CPU-bound vs GPU-bound." },
  "Mods": { icon: "🧩", label: "Mods", tip: "Ranking dos mods por atividade registrada, impacto no startup, quantidade de mixins e tempo gasto com entidades." },
  "Worldgen": { icon: "🗺️", label: "Worldgen", tip: "Custo de geração de chunks e features por dimensão/estágio, mapa de calor espacial, LOD e duplicidade." },
  "Entities/Ticks": { icon: "👾", label: "Entities / Ticks", tip: "Entidades e block entities mais pesadas, tempo gasto com IA/pathfinding e ticks acima de 50 ms." },
  "Mixins/Events": { icon: "🧬", label: "Mixins / Events", tip: "Índice de transformações Mixin, sobreposições de mods (Redirect/Overwrite), falhas e listeners pesados no EventBus." },
  "Network/I/O": { icon: "🌐", label: "Network / I/O", tip: "Tráfego por canal de rede, detecção de spam de pacotes, travamentos de leitura de região em disco e spam no log." },
  "Incidents": { icon: "🚨", label: "Incidents", tip: "Crashes, OOMs, freezes e deadlocks com janela T-minus de 60s, árvore de causa raiz e exportação de bundle." },
  "Benchmark Lab": { icon: "🧪", label: "Benchmark Lab", tip: "Cenários reproduzíveis B01–B18 e carregamento de relatórios JSON gerados pelo executor de benchmark." },
  "Performance/Comparison": { icon: "⚖️", label: "Comparison", tip: "Comparação lado a lado entre duas sessões (baseline vs candidata) com deltas percentuais e gates PASS/FAIL." },
  "Bisect": { icon: "🔍", label: "Bisect", tip: "Isolamento automático (ddmin) para identificar o menor conjunto de mods responsável por falha ou regressão." },
  "Settings": { icon: "⚙️", label: "Settings", tip: "Perfis de coleta (Off, Passive, Balanced, DeepTrace), limites de diagnóstico, retenção e política de privacidade." },
};

function safeStorageGet(k, fallback) {
  try { return (typeof localStorage !== "undefined" && localStorage.getItem(k)) || fallback; }
  catch { return fallback; }
}
function safeStorageSet(k, v) {
  try { if (typeof localStorage !== "undefined") localStorage.setItem(k, v); }
  catch {}
}

let state = { events: [], sessionId: null, synthetic: false, page: "Overview",
  rangeFrom: 0, rangeTo: 30, modFilter: "", threadFilter: "", selected: null,
  sortKey: "duration_ms", sortDir: -1, wgStage: "", wgDim: "", wgTile: 2,
  wgSort: "total_ms", entSort: "total_ms", entSortDir: -1,
  mxInj: "", mxPri: "", compareEvents: null, compareId: null,
  selectedIncident: null, selectedStartupSeq: null,
  cpuThread: "", cpuView: "topdown", cpuZoom: null,
  tlFrom: null, tlTo: null,
  labReport: null, labReportName: null,
  bisectPlan: null, bisectPlanName: null, bisectRuns: null, bisectRunsName: null,
  settingsProfile: "Passive", settingsRetentionDays: 30, settingsRedact: true,
  mcInstances: [], mcLaunchers: [], mcLastScan: null, mcScanning: false,
  collapsedGroups: new Set(JSON.parse(safeStorageGet("obs_collapsed_groups", "[]"))) };

const $ = (id) => document.getElementById(id);
const fmt = (n, d = 2) => (n === null || n === undefined || Number.isNaN(n)) ? "—" : Number(n).toFixed(d);
const esc = (s) => String(s ?? "").replace(/[&<>"]/g, (c) => ({"&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;"}[c]));
/* Measurement-kind badge — the same four kinds everywhere; absence of
   data is never rendered as zero. */
function kindBadge(kind) {
  const k = ["measured", "estimated", "sampled", "not measured"].includes(kind) ? kind : "not measured";
  return `<span class="badge kind-${k.replace(" ", "-")}">${esc(k)}</span>`;
}

function percentile(vals, p) {
  if (!vals.length) return null;
  const s = [...vals].sort((a, b) => a - b);
  const k = (s.length - 1) * p / 100, f = Math.floor(k), c = Math.ceil(k);
  return f === c ? s[k] : s[f] * (c - k) + s[c] * (k - f);
}
function durMs(e) { return typeof e.duration_ns === "number" ? e.duration_ns / 1e6 : null; }
function tSec(e) { return e.ts_ns ? (e.ts_ns - (state.t0 || e.ts_ns)) / 1e9 : 0; }

function filteredEvents() {
  return state.events.filter((e) => {
    const t = tSec(e);
    if (t < state.rangeFrom || t > state.rangeTo) return false;
    if (state.modFilter && (e.mod_id || "") !== state.modFilter) return false;
    if (state.threadFilter && !(e.thread_name || "").includes(state.threadFilter)) return false;
    return true;
  });
}

function stats() {
  const evs = filteredEvents();
  const frames = evs.filter((e) => e.event_type === "frame").map(durMs).filter((x) => x !== null);
  const ticks = evs.filter((e) => e.event_type === "tick").map(durMs).filter((x) => x !== null);
  const mem = evs.filter((e) => e.event_type === "memory.sample" || e.event_type === "memory.heap" || e.event_type === "memory.native");
  const heap = mem.map((e) => e.attributes && (e.attributes.heap_used_mb ?? e.attributes["heap.used_mb"])).filter((x) => typeof x === "number");
  const rss = mem.map((e) => e.attributes && (e.attributes.rss_mb ?? e.attributes["rss.mb"] ?? e.attributes.rss_used_mb)).filter((x) => typeof x === "number");
  const vram = mem.map((e) => e.attributes && (e.attributes.vram_used_mb ?? e.attributes["vram.used_mb"])).filter((x) => typeof x === "number");
  const gpuQ = evs.filter((e) => e.event_type === "gpu.query").map((e) => e.attributes && (e.attributes.duration_ms ?? e.attributes.gpu_ms ?? e.attributes.gpu_duration_ms)).filter((x) => typeof x === "number");
  const mods = {};
  evs.forEach((e) => {
    const mid = e.mod_id || (e.attributes && e.attributes.mod_id);
    if (mid) mods[mid] = (mods[mid] || 0) + 1;
  });
  return { evs, frames, ticks, heap,
    fps: frames.length && state.rangeTo > state.rangeFrom
      ? frames.length / (state.rangeTo - state.rangeFrom) : null,
    p50: percentile(frames, 50), p95: percentile(frames, 95),
    p99: percentile(frames, 99), max: frames.length ? maximum(frames) : null,
    mspt: percentile(ticks, 50), msptP99: percentile(ticks, 99),
    heapLast: heap.length ? heap[heap.length - 1] : null,
    heapMax: heap.length ? maximum(heap) : null,
    rssLast: rss.length ? rss[rss.length - 1] : null,
    vramLast: vram.length ? vram[vram.length - 1] : null,
    gpuP95: gpuQ.length ? percentile(gpuQ, 95) : null,
    gpuCoverage: null, // computed per page (needs frame count)
    dropped: state.events.filter((e) => e.event_type === "dropped").length,
    mods };
}

function renderKpis(s) {
  $("kpiFps").textContent = s.fps === null ? "not measured" : fmt(s.fps, 1);
  $("kpiP99").textContent = s.p99 === null ? "not measured" : fmt(s.p99) + " ms";
  $("kpiMspt").textContent = s.mspt === null ? "not measured" : fmt(s.mspt) + " ms";
  $("kpiHeap").textContent = s.heapLast === null ? "not measured" : fmt(s.heapLast, 0) + " MB";
  $("kpiGpu").textContent = s.gpuP95 === null ? "not measured" : "p95 " + fmt(s.gpuP95) + " ms";
  $("kpiRss").textContent = s.rssLast === null ? "not measured" : fmt(s.rssLast, 0) + " MB";
  $("kpiVram").textContent = s.vramLast === null ? "not measured" : fmt(s.vramLast, 0) + " MB";
  $("kpiDropped").textContent = String(s.dropped);
  $("sessionLabel").textContent = state.sessionId
    ? `session ${state.sessionId.slice(0, 8)}… (${state.events.length} events${state.synthetic ? ", SYNTHETIC" : ""})`
    : "no session loaded";
}

function histogram(vals, bins = 20) {
  if (!vals.length) return "<p class='muted'>No data in the selected range — not measured, not zero.</p>";
  const max = maximum(vals), min = minimum(vals);
  const width = (max - min) / bins || 1;
  const counts = Array(bins).fill(0);
  vals.forEach((v) => { counts[Math.min(bins - 1, Math.floor((v - min) / width))]++; });
  const peak = maximum(counts);
  return counts.map((c, i) => {
    const lo = min + i * width;
    const cls = lo > 50 ? "crit" : lo > 33.33 ? "warn" : "";
    return `<div>${fmt(lo, 1)}–${fmt(lo + width, 1)} ms ` +
      `<span class="bar ${cls}" style="width:${(c / peak * 60).toFixed(1)}%"></span> ${c}</div>`;
  }).join("");
}

function frameChart(frames) {
  const c = document.createElement("canvas");
  const W = 900, H = 195;
  c.width = W; c.height = H; c.style.height = "auto";
  const ctx = c.getContext("2d");
  if (!frames.length) { ctx.fillStyle = "#93a1b5"; ctx.font = "12px monospace"; ctx.fillText("No frame data in range", 16, 28); return c; }
  const padL = 62, padR = 18, padT = 18, padB = 34;
  const plotW = W - padL - padR, plotH = H - padT - padB;
  const max = Math.max(35, ...frames);

  ctx.font = "11px monospace";
  // Horizontal grid + Y-axis labels
  const ticks = [0, 16.67, 33.33, max];
  if (max > 55) ticks.splice(3, 0, 50);
  ticks.forEach((v) => {
    const y = padT + plotH - (Math.min(v, max) / max) * plotH;
    ctx.strokeStyle = v === 33.33 ? "rgba(181,137,0,0.65)" : (v === 16.67 ? "rgba(56,189,248,0.35)" : "rgba(148,163,184,0.16)");
    ctx.lineWidth = v === 33.33 ? 1.5 : 1;
    ctx.beginPath(); ctx.moveTo(padL, y); ctx.lineTo(W - padR, y); ctx.stroke();
    ctx.fillStyle = v === 33.33 ? "#fbbf24" : "#93a1b5";
    ctx.fillText(`${fmt(v, v === 16.67 || v === 33.33 ? 1 : 0)} ms`, 6, y + 4);
  });

  // Axes
  ctx.strokeStyle = "#334155"; ctx.lineWidth = 1;
  ctx.beginPath();
  ctx.moveTo(padL, padT); ctx.lineTo(padL, padT + plotH); ctx.lineTo(W - padR, padT + plotH);
  ctx.stroke();

  // X-axis frame ticks
  const xCount = 5;
  for (let i = 0; i <= xCount; i++) {
    const idx = Math.round((i / xCount) * Math.max(0, frames.length - 1)) + 1;
    const x = padL + (i / xCount) * plotW;
    ctx.fillStyle = "#93a1b5";
    ctx.fillText(`#${idx}`, Math.min(W - padR - 34, Math.max(padL, x - 12)), padT + plotH + 15);
  }

  // Frametime series
  ctx.strokeStyle = "#4ade80"; ctx.lineWidth = 1.5; ctx.beginPath();
  frames.forEach((v, i) => {
    const x = padL + (frames.length === 1 ? 0 : (i / (frames.length - 1)) * plotW);
    const y = padT + plotH - (Math.min(v, max) / max) * plotH;
    i === 0 ? ctx.moveTo(x, y) : ctx.lineTo(x, y);
  });
  ctx.stroke();

  ctx.fillStyle = "#93a1b5";
  ctx.fillText(`Frametime (ms) · 16.7 ms = 60 FPS · 33.3 ms = 30 FPS · ${frames.length} frames`, padL, H - 5);
  return c;
}

/* ---- M5: multi-series line chart (canvas, no libraries) ---- */

function lineChart(series, opts = {}) {
  const c = document.createElement("canvas");
  const W = 900, H = 230;
  c.width = W; c.height = H; c.style.height = "auto";
  const ctx = c.getContext("2d");
  const all = series.flatMap((s) => s.points.map((p) => p[1]));
  if (!all.length) { ctx.fillStyle = "#93a1b5"; ctx.font = "12px monospace"; ctx.fillText("No data in range", 16, 28); return c; }

  const padL = 70, padR = 20, padT = 18, padB = 46;
  const plotW = W - padL - padR, plotH = H - padT - padB;
  const t0 = minimum(series.flatMap((s) => s.points.map((p) => p[0])));
  const t1 = maximum(series.flatMap((s) => s.points.map((p) => p[0])));
  const rawMax = Math.max(maximum(all), 1);
  const min = opts.minZero ? 0 : Math.min(0, ...all);
  const max = rawMax === min ? min + 1 : rawMax * 1.06;
  const span = Math.max(0.1, t1 - t0);
  const colors = ["#4ade80", "#fbbf24", "#38bdf8", "#f87171", "#a78bfa"];
  const unit = opts.unit ? ` ${opts.unit}` : "";

  ctx.font = "11px monospace";
  // Horizontal Y-axis gridlines & labels (5 steps)
  const ySteps = 4;
  for (let i = 0; i <= ySteps; i++) {
    const val = min + (max - min) * (i / ySteps);
    const y = padT + plotH - (i / ySteps) * plotH;
    ctx.strokeStyle = "rgba(148,163,184,0.16)";
    ctx.lineWidth = 1;
    ctx.beginPath(); ctx.moveTo(padL, y); ctx.lineTo(W - padR, y); ctx.stroke();
    ctx.fillStyle = "#93a1b5";
    const lbl = `${fmt(val, Math.abs(max - min) < 10 ? 1 : 0)}${unit}`;
    ctx.fillText(lbl, 6, y + 4);
  }

  // Vertical X-axis gridlines & time labels (6 steps)
  const xSteps = 5;
  for (let i = 0; i <= xSteps; i++) {
    const t = t0 + span * (i / xSteps);
    const x = padL + (i / xSteps) * plotW;
    ctx.strokeStyle = "rgba(148,163,184,0.12)";
    ctx.beginPath(); ctx.moveTo(x, padT); ctx.lineTo(x, padT + plotH); ctx.stroke();
    ctx.fillStyle = "#93a1b5";
    ctx.fillText(`${fmt(t, 1)}s`, Math.min(W - padR - 36, Math.max(padL, x - 12)), padT + plotH + 15);
  }

  // Plot frame axes
  ctx.strokeStyle = "#334155"; ctx.lineWidth = 1;
  ctx.beginPath();
  ctx.moveTo(padL, padT); ctx.lineTo(padL, padT + plotH); ctx.lineTo(W - padR, padT + plotH);
  ctx.stroke();

  // Series lines
  series.forEach((s, si) => {
    if (!s.points.length) return;
    ctx.strokeStyle = s.color || colors[si % colors.length];
    ctx.lineWidth = 2; ctx.beginPath();
    s.points.forEach((p, i) => {
      const x = padL + ((p[0] - t0) / span) * plotW;
      const y = padT + plotH - ((p[1] - min) / (max - min)) * plotH;
      i === 0 ? ctx.moveTo(x, y) : ctx.lineTo(x, y);
    });
    ctx.stroke();
  });

  // GC markers
  if (opts.markers && opts.markers.length) {
    ctx.strokeStyle = "rgba(248,113,113,0.75)"; ctx.lineWidth = 1;
    opts.markers.forEach((m) => {
      const x = padL + ((m.t - t0) / span) * plotW;
      ctx.beginPath(); ctx.moveTo(x, padT); ctx.lineTo(x, padT + plotH); ctx.stroke();
    });
    ctx.fillStyle = "#f87171";
    ctx.fillText(`GC (${opts.markers.length})`, W - padR - 56, padT + 11);
  }

  // Bottom legend (only series with points or first 4)
  let lx = padL;
  series.forEach((s, si) => {
    const col = s.color || colors[si % colors.length];
    const hasPts = s.points.length > 0;
    ctx.fillStyle = hasPts ? col : "#64748b";
    const text = `■ ${s.label}${hasPts ? "" : " (sem dados)"}`;
    ctx.fillText(text, lx, H - 8);
    lx += Math.max(115, text.length * 7.2 + 16);
  });
  return c;
}

function linregSlope(xs, ys) {
  if (xs.length < 2) return null;
  const mx = xs.reduce((a, b) => a + b, 0) / xs.length;
  const my = ys.reduce((a, b) => a + b, 0) / ys.length;
  const den = xs.reduce((a, x) => a + (x - mx) ** 2, 0);
  if (!den) return null;
  return xs.reduce((a, x, i) => a + (x - mx) * (ys[i] - my), 0) / den;
}

function memStats(evs) {
  const samples = evs.filter((e) => ["memory.sample", "memory.heap", "memory.native"].includes(e.event_type));
  const num = (a, ...ks) => { for (const k of ks) { const v = a && a[k]; if (typeof v === "number") return v; } return null; };
  const series = (...keys) => samples.map((e) => [tSec(e), num(e.attributes, ...keys)]).filter((p) => p[1] !== null);
  const heap = series("heap_used_mb", "heap.used_mb");
  const afterGc = series("heap_used_after_gc_mb", "heap_after_gc_mb", "heap.post_gc_mb");
  const span = state.rangeTo - state.rangeFrom;
  const warmup = Math.max(20, 0.25 * span);
  const fit = afterGc.filter((p) => p[0] - (afterGc[0] ? afterGc[0][0] : 0) >= warmup);
  const slope = fit.length >= 2 ? linregSlope(fit.map((p) => p[0]), fit.map((p) => p[1])) : null;
  const gcEvents = evs.filter((e) => e.event_type === "memory.gc");
  const gcMs = gcEvents.reduce((a, e) => a + (num(e.attributes, "duration_ms", "gc_duration_ms", "gc.last_duration_ms") || 0), 0);
  const hist = {};
  evs.filter((e) => e.event_type === "memory.histogram").forEach((e) => {
    const a = e.attributes || {};
    if (!a.class) return;
    const set = hist[a.histogram_set || "current"] || (hist[a.histogram_set || "current"] = {});
    set[a.class] = { cls: a.class, instances: a.instances || 0, shallow: a.shallow_bytes || 0, retained: a.retained_bytes ?? null, source: a.source || null };
  });
  const suspects = evs.filter((e) => e.event_type === "memory.leak-suspect").map((e) => e.attributes || {});
  const lifecycle = evs.filter((e) => e.event_type === "memory.lifecycle" || (e.attributes && e.attributes.lifecycle));
  const retainedRows = Object.values(hist).flatMap((s) => Object.values(s)).filter((r) => r.retained !== null);
  return { samples, heap, afterGc, slope: slope === null ? null : slope * 60, fitSamples: fit.length,
    warmup, gcEvents, gcMs, gcOverhead: span > 0 ? gcMs / (span * 1000) * 100 : null,
    hist, suspects, lifecycle, retainedRows,
    allocMax: Math.max(0, ...samples.map((e) => num(e.attributes, "alloc_rate_mb_s", "alloc.rate_mb_s") || 0)),
    rss: series("rss_mb", "rss.mb", "rss_used_mb"),
    native: series("native_mb", "nonheap.used_mb"),
  const modHeapEvents = evs.filter((e) => e.event_type === "memory.mod_heap");
  let modHeap = [];
  if (modHeapEvents.length) {
    const latestSample = Math.max(...modHeapEvents.map((e) => (e.attributes && e.attributes.sample_id) || 0));
    modHeap = modHeapEvents
      .filter((e) => ((e.attributes && e.attributes.sample_id) || 0) === latestSample)
      .map((e) => e.attributes || {})
      .sort((a, b) => (b.shallow_bytes || 0) - (a.shallow_bytes || 0));
  }
  return {
    vram: series("vram_used_mb", "vram.used_mb"),
    direct: series("direct_buffer_mb", "direct.used_mb"),
    modHeap,
}

function gpuStats(evs) {
  const num = (a, ...ks) => { for (const k of ks) { const v = a && a[k]; if (typeof v === "number") return v; } return null; };
  const queries = evs.filter((e) => e.event_type === "gpu.query").map((e) => ({ t: tSec(e), dur: num(e.attributes, "duration_ms", "gpu_duration_ms", "gpu_ms"), pass: (e.attributes || {}).pass || (e.attributes || {}).phase || (e.attributes || {}).label || "unknown", backlog: num(e.attributes, "backlog"), age: num(e.attributes, "query_age_frames"), avail: (e.attributes || {}).available !== false, frame: e.frame_id ?? (e.attributes || {}).frame_id }));
  const frames = evs.filter((e) => e.event_type === "frame").length;
  const durs = queries.map((q) => q.dur).filter((x) => x !== null);
  const avail = queries.filter((q) => q.avail && q.dur !== null).length;
  const passes = {};
  queries.forEach((q) => { if (q.dur !== null) (passes[q.pass] = passes[q.pass] || []).push(q.dur); });
  const phases = {};
  evs.filter((e) => e.event_type === "render.phase").forEach((e) => {
    const a = e.attributes || {};
    const p = phases[a.phase || "unknown"] || (phases[a.phase || "unknown"] = { cpu: [], gpu: [], count: 0 });
    p.count++;
    const d = durMs(e); if (d !== null) p.cpu.push(d);
    const g = num(a, "gpu_duration_ms"); if (g !== null) p.gpu.push(g);
  });
  const ledger = {};
  const lifecycleTs = evs.filter((e) => e.event_type === "memory.lifecycle" || (e.attributes && e.attributes.lifecycle)).map((e) => e.ts_ns);
  evs.filter((e) => e.event_type === "gpu.resource").forEach((e) => {
    const a = e.attributes || {};
    if (!a.resource_id) return;
    const r = ledger[a.resource_id] || (ledger[a.resource_id] = { id: a.resource_id, type: a.resource_type, owner: a.owner, createdTs: e.ts_ns, bytes: 0, deleted: false, resizes: 0 });
    if (a.action === "create") { r.createdTs = e.ts_ns; r.deleted = false; r.bytes = num(a, "estimated_bytes") || 0; }
    else if (a.action === "resize") { r.resizes++; r.bytes = num(a, "estimated_bytes") ?? r.bytes; }
    else if (a.action === "delete") r.deleted = true;
  });
  const orphans = Object.values(ledger).filter((r) => !r.deleted && lifecycleTs.some((t) => typeof t === "number" && typeof r.createdTs === "number" && t > r.createdTs + 30e9));
  const hw = evs.filter((e) => e.event_type === "gpu.hardware").map((e) => e.attributes || {});
  const caps = evs.filter((e) => e.event_type === "capability").map((e) => e.attributes || {});
  return { queries, frames, durs, avail, coverage: frames ? avail / frames : null,
    backlogMax: queries.reduce((m, q) => (q.backlog !== null && q.backlog !== undefined ? Math.max(m, q.backlog) : m), 0),
    passes, phases, ledger: Object.values(ledger), orphans, hw,
    renderer: caps.map((c) => c.renderer).find(Boolean) || null,
    shader: caps.map((c) => c.shader_pack).find(Boolean) || null };
}

/* ---- M6: startup / network / I/O / mixins / incidents (mirrors the
   CLI aggregation in cli/observatory.py; same thresholds, same honesty
   rules: never convert absence to zero, never claim a conflict without
   evidence, payloads are never stored or rendered) ---- */

const M6 = {
  NETWORK_SPAM_PER_S: 100, IO_STALL_MS: 250, LOG_SPAM_PER_MIN: 10,
  EVENT_HOT_MS: 1000, LOCK_MS: 100,
};
function redactText(s) {
  if (typeof s !== "string") return s;
  return s
    .replace(/\b(token|password|secret|api[_-]?key|auth)\s*=\s*[^\s,;]+/gi, "$1=[REDACTED]")
    .replace(/Authorization:\s*Bearer\s+\S+/gi, "Authorization: Bearer [REDACTED]")
    .replace(/\b\d{1,3}(?:\.\d{1,3}){3}\b/g, "[REDACTED-IP]")
    .replace(/\b[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}\b/g, "[REDACTED-EMAIL]");
}
function classifyOverlap(ts) {
  const inj = ts.map((t) => t.injection);
  if (ts.some((t) => t.outcome === "failed")) return "apply failure";
  if (inj.includes("@Overwrite")) return "overwrite — investigate";
  if (inj.filter((i) => i === "@Redirect").length >= 2) return "redirect-vs-redirect — investigate";
  if (inj.some((i) => ["@ModifyVariable", "@ModifyArg", "@ModifyConstant"].includes(i))) return "modify-variable/arg/constant — investigate";
  return "compatible — not a confirmed conflict";
}
function startupStats(evs) {
  const phases = evs.filter((e) => e.event_type === "startup.phase").map((e) => {
    const a = e.attributes || {};
    const unobs = e.measurement_kind === "not measured" || a.status === "unobserved";
    return { phase: a.phase || "unknown", start: typeof a.start_offset_s === "number" ? a.start_offset_s : tSec(e),
      duration_ms: unobs ? null : (typeof durMs(e) === "number" ? durMs(e) : (typeof a.duration_ms === "number" ? a.duration_ms : null)),
      mod_id: a.mod_id || e.mod_id || null, status: a.status || "ok", cache_hit: !!a.cache_hit,
      warning: a.warning || null, note: a.note || null, unobserved: unobs, seq: e.sequence,
      thread_name: e.thread_name || null, measurement_kind: e.measurement_kind || null,
      attributes: a, raw: e };
  }).sort((a, b) => a.start - b.start);
  const measured = phases.filter((p) => !p.unobserved && p.duration_ms !== null);
  const total = measured.length ? measured.reduce((a, p) => a + p.duration_ms, 0) : null;
  const byMod = {};
  measured.forEach((p) => { if (p.mod_id) byMod[p.mod_id] = (byMod[p.mod_id] || 0) + p.duration_ms; });
  const startKind = (evs.find((e) => e.event_type === "session.start") || {}).attributes || {};
  return { phases, total, byMod, startKind: startKind.start_kind || null,
    firstPlayable: phases.find((p) => p.phase === "first_playable_frame") || null,
    unobserved: phases.filter((p) => p.unobserved).map((p) => p.phase),
    warnings: phases.filter((p) => p.status === "warning"),
    errors: phases.filter((p) => p.status === "error") };
}
function networkStats(evs) {
  const channels = evs.filter((e) => e.event_type === "network.packet").map((e) => {
    const a = e.attributes || {};
    return { channel: a.channel || "unknown", packet_type: a.packet_type || "unknown",
      direction: a.direction || "unknown", count: a.count || 0, bytes_total: a.bytes_total || 0,
      size_p95: a.size_p95_bytes ?? null, encode_p95: a.encode_ms_p95 ?? null,
      handler_p95: a.handler_ms_p95 ?? null, errors: a.errors || 0,
      packets_per_s: a.packets_per_s ?? null, bytes_per_s: a.bytes_per_s ?? null,
      window_s: a.window_s ?? null, phase: a.phase || "play", seq: e.sequence };
  }).sort((a, b) => (b.packets_per_s || 0) - (a.packets_per_s || 0));
  const io = evs.filter((e) => e.event_type === "io.operation").map((e) => {
    const a = e.attributes || {};
    return { subsystem: a.subsystem || "unknown", operation: a.operation || "unknown",
      bytes_total: a.bytes_total || 0, duration_ms: a.duration_ms ?? null,
      queue_depth: a.queue_depth ?? null, errors: a.errors || 0,
      critical_path: !!a.critical_path, correlated_thread: a.correlated_thread || null, ts_ns: e.ts_ns, seq: e.sequence };
  });
  const bySub = {};
  io.forEach((r) => {
    const s = bySub[r.subsystem] || (bySub[r.subsystem] = { bytes: 0, ops: 0, maxMs: 0, errors: 0 });
    s.bytes += r.bytes_total; s.ops++; s.errors += r.errors;
    if (typeof r.duration_ms === "number") s.maxMs = Math.max(s.maxMs, r.duration_ms);
  });
  const stalls = [];
  io.forEach((r) => {
    if (!r.critical_path || typeof r.duration_ms !== "number" || r.duration_ms < M6.IO_STALL_MS) return;
    const blocked = evs.find((e) => (e.event_type === "tick" || e.event_type === "frame")
      && typeof durMs(e) === "number" && durMs(e) >= r.duration_ms
      && Math.abs((e.ts_ns || 0) - (r.ts_ns || 0)) <= 2e9);
    stalls.push({ ...r, blocked: blocked ? { event_type: blocked.event_type, duration_ms: durMs(blocked), thread: blocked.thread_name, seq: blocked.sequence } : null, confirmed: !!blocked });
  });
  const markers = evs.filter((e) => e.event_type === "log.marker").map((e) => {
    const a = e.attributes || {};
    return { fingerprint: a.fingerprint || "unknown", level: a.level || "unknown",
      count: a.count || 0, rate_per_min: a.rate_per_min ?? null, window_s: a.window_s ?? null,
      nested_causes: a.nested_causes || [], suppressed: a.suppressed || [],
      message_redacted: redactText(a.message_redacted || ""), stack_frames: a.stack_frames || [], seq: e.sequence };
  }).sort((a, b) => (b.rate_per_min || 0) - (a.rate_per_min || 0));
  return { channels, io, bySub, stalls,
    asyncLong: io.filter((r) => !r.critical_path && typeof r.duration_ms === "number" && r.duration_ms >= M6.IO_STALL_MS),
    spam: channels.filter((c) => c.phase !== "login" && (c.packets_per_s || 0) >= M6.NETWORK_SPAM_PER_S),
    markers, logSpam: markers.filter((m) => (m.rate_per_min || 0) >= M6.LOG_SPAM_PER_MIN),
    totalPackets: channels.reduce((a, c) => a + c.count, 0),
    totalBytes: channels.reduce((a, c) => a + c.bytes_total, 0),
    totalErrors: channels.reduce((a, c) => a + c.errors, 0) + io.reduce((a, r) => a + r.errors, 0) };
}
function mixinStats(evs) {
  const transforms = evs.filter((e) => e.event_type === "mixin.transform").map((e) => {
    const a = e.attributes || {};
    return { mod_id: a.mod_id || e.mod_id || null, mixin_config: a.mixin_config || null,
      target_class: a.target_class || "unknown", target_method: a.target_method || "unknown",
      injection: a.injection || "unknown", priority: a.priority ?? null,
      outcome: a.outcome || "unknown", error: a.error || null, seq: e.sequence };
  });
  const groups = {};
  transforms.forEach((t) => { (groups[`${t.target_class}.${t.target_method}`] = groups[`${t.target_class}.${t.target_method}`] || []).push(t); });
  const overlaps = Object.entries(groups).filter(([, ts]) => ts.length >= 2).map(([key, ts]) => {
    const [cls, method] = [key.slice(0, key.lastIndexOf(".")), key.slice(key.lastIndexOf(".") + 1)];
    return { target_class: cls, target_method: method, transforms: ts,
      classification: classifyOverlap(ts),
      mods: [...new Set(ts.map((t) => t.mod_id).filter(Boolean))] };
  });
  const listeners = evs.filter((e) => e.event_type === "eventbus.listener").map((e) => {
    const a = e.attributes || {};
    return { owner: a.owner || "unknown", event_type: a.event_type || "unknown",
      side: a.side || "unknown", priority: a.priority || null, calls: a.calls || 0,
      total_ms: a.total_ms ?? null, self_ms: a.self_ms ?? null,
      calls_per_s: a.calls_per_s ?? null, exceptions: a.exceptions || 0, seq: e.sequence };
  }).sort((a, b) => (b.total_ms || 0) - (a.total_ms || 0));
  return { transforms, overlaps,
    investigate: overlaps.filter((o) => o.classification.includes("investigate") || o.classification.includes("failure")),
    compatible: overlaps.filter((o) => o.classification.startsWith("compatible")),
    failed: transforms.filter((t) => t.outcome === "failed"),
    listeners, hot: listeners.filter((r) => (r.total_ms || 0) >= M6.EVENT_HOT_MS) };
}
function incidentStats(evs) {
  const isInc = (e) => e.event_type === "incident" || (typeof e.event_type === "string" && e.event_type.startsWith("incident."));
  const incidents = evs.filter(isInc).map((e) => {
    const a = e.attributes || {};
    const ts = e.ts_ns || 0;
    const window = evs.filter((x) => ts - 60e9 <= (x.ts_ns || 0) && (x.ts_ns || 0) < ts);
    const byType = {};
    window.forEach((x) => { byType[x.event_type] = (byType[x.event_type] || 0) + 1; });
    return { id: `INC-${e.sequence}`, seq: e.sequence,
      kind: a.kind || e.event_type.split(".").pop(),
      event_type: e.event_type, severity: a.severity || "unknown",
      confidence: a.confidence || "inconclusive", ts_ns: ts,
      cause_chain: a.cause_chain || [], suppressed: a.suppressed || [],
      evidence: a.evidence || {}, watchdog_state: a.watchdog_state || (a.evidence && a.evidence.watchdog_state) || null,
      note: a.note || "", timeline_events: window.length, timeline_by_type: byType };
  });
  const end = evs.find((e) => e.event_type === "session.end");
  const endA = end ? (end.attributes || {}) : null;
  const locks = evs.filter((e) => e.event_type === "cpu.lock").map((e) => {
    const a = e.attributes || {};
    return { lock: a.lock, waiter: a.waiter_thread, owner: a.owner_thread, wait_ms: a.wait_ms, seq: e.sequence };
  });
  const deadlocks = evs.filter((e) => e.event_type === "cpu.deadlock").map((e) => {
    const a = e.attributes || {};
    return { cycle: a.cycle || [], locks: a.locks || [], wait_ms: a.wait_ms, seq: e.sequence };
  });
  const dropped = evs.filter((e) => e.event_type === "session.dropped-events").map((e) => {
    const a = e.attributes || {};
    return { collector: a.dropped_collector, count: a.dropped_count, interval: a.interval };
  });
  return { incidents, end: endA, locks, deadlocks, dropped,
    exitKind: endA ? (endA.exit_kind || endA.exit || null) : null,
    exitReason: endA ? (endA.reason || null) : null,
    lastGap: endA ? (endA.last_event_gap_s ?? null) : null };
}

function renderMinecraftCard() {
  const list = state.mcInstances || [];
  const launchers = state.mcLaunchers || [];
  const scanNote = state.mcScanning
    ? "Escaneando processos Java e launchers…"
    : (state.mcLastScan ? `Última verificação: ${esc(state.mcLastScan)}` : "");
  const btnLbl = state.mcScanning ? "⏳ Detectando…" : "↻ Verificar novamente";
  if (!list.length) {
    const launcherInfo = launchers.length
      ? `<p>Launchers abertos detectados: ${launchers.map((l) => `<span class="badge kind-sampled">${esc(l.name)} (PID ${l.pid})</span>`).join(" ")} — inicie o jogo no launcher para detectar o processo Java do Minecraft.</p>`
      : "";
    return `<div class="card"><h3>Minecraft em Execução (Detecção Automática)</h3>
      <p class="muted">Nenhuma instância do Minecraft (Java/Forge/Fabric/NeoForge) em execução no momento.${scanNote ? ` ${scanNote}.` : ""}</p>
      ${launcherInfo}
      <p><button type="button" data-mc-rescan="1" ${state.mcScanning ? "disabled class='btn-busy'" : ""}>${btnLbl}</button></p></div>`;
  }
  const rows = list.map((inst) => {
    const loaderTxt = [inst.loader, inst.loader_version].filter(Boolean).join(" ");
    const memTxt = inst.xmx_mb ? ` · -Xmx ${inst.xmx_mb} MB` : "";
    const modBadge = inst.observatory_mod ? kindBadge("measured") : `<span class="badge">mod observatory ausente</span>`;
    const sessBtns = (inst.sessions || []).slice(0, 3).map((sf) =>
      `<button type="button" class="btn-primary btn-sm" data-recording="${esc(sf.recording || "")}" data-mc-pid="${inst.pid}" data-mc-file="${esc(sf.rel)}">Carregar ${esc(sf.file)}</button>`
    ).join(" ");
    return `<div class="mc-inst-row">
      <div class="mc-inst-meta">
        <div><b>${esc(inst.instance_name)}</b> <span class="badge kind-measured">${esc(inst.kind)}</span> ${modBadge}</div>
        <div class="muted">${esc(inst.launcher)} · MC ${esc(inst.mc_version || "?")} · ${esc(loaderTxt)} · PID ${inst.pid}${memTxt}</div>
        ${inst.game_dir ? `<div class="muted" style="font-size:11.5px">${esc(inst.game_dir)}</div>` : ""}
      </div>
      <div class="mc-inst-actions">
        ${sessBtns || `<span class="muted">Nenhuma sessão .jsonl na pasta desta instância</span>`}
      </div>
    </div>`;
  }).join("");
  return `<div class="card mc-card"><h3>Minecraft em Execução (${list.length} detectada${list.length > 1 ? "s" : ""})</h3>
    ${rows}
    <p style="margin-top:8px;margin-bottom:0;display:flex;gap:10px;align-items:center;flex-wrap:wrap">
      <button type="button" class="btn-sm ${state.mcScanning ? "btn-busy" : ""}" data-mc-rescan="1" ${state.mcScanning ? "disabled" : ""}>${state.mcScanning ? "⏳ Detectando…" : "↻ Atualizar detecção"}</button>
      ${scanNote ? `<span class="muted">${scanNote}</span>` : ""}
    </p></div>`;
}

function renderOverview(s) {
  const topMods = Object.entries(s.mods).sort((a, b) => b[1] - a[1]).slice(0, 10);
  const worst = [...s.evs].filter((e) => e.event_type === "frame")
    .sort((a, b) => (durMs(b) || 0) - (durMs(a) || 0)).slice(0, 5);
  const has = (pred) => s.evs.some(pred);
  const cov = [
    ["frames", has((e) => e.event_type === "frame"), "frame"],
    ["ticks", has((e) => e.event_type === "tick"), "tick"],
    ["memory samples", has((e) => e.event_type === "memory.sample"), "memory.sample"],
    ["GPU timer queries", has((e) => e.event_type === "gpu.query"), "gpu.query"],
    ["worldgen", has((e) => e.event_type.startsWith("worldgen.")), "worldgen.*"],
    ["startup phases", has((e) => e.event_type === "startup.phase"), "startup.phase"],
    ["network packets", has((e) => e.event_type === "network.packet"), "network.packet"],
    ["mixin transforms", has((e) => e.event_type === "mixin.transform"), "mixin.transform"],
    ["incidents", has((e) => typeof e.event_type === "string" && e.event_type.startsWith("incident.")), "incident.*"],
    ["CPU spans", has((e) => e.event_type === "span"), "span"],
  ];
  const frameSpikes = s.frames.filter((v) => v > 50).length;
  const slowTicks = s.evs.filter((e) => e.event_type === "tick" && (durMs(e) || 0) > 50).length;
  const incidents = s.evs.filter((e) => typeof e.event_type === "string" && e.event_type.startsWith("incident.")).length;
  const deadlocks = s.evs.filter((e) => e.event_type === "cpu.deadlock").length;
  const g = gpuStats(s.evs);
  const m = memStats(s.evs);
  return `${renderMinecraftCard()}
  <div class="card"><h3>KPIs (selected range ${state.rangeFrom}–${state.rangeTo}s)</h3>
    <p>Frames: ${s.frames.length} · median ${fmt(s.p50)} ms · p95 ${fmt(s.p95)} ms · p99 ${fmt(s.p99)} ms · max ${fmt(s.max)} ms</p>
    <p>MSPT median: ${fmt(s.mspt)} ms · p99 ${fmt(s.msptP99)} ms · Heap last: ${fmt(s.heapLast, 0)} MB (max ${fmt(s.heapMax, 0)} MB)</p>
    <p>GPU p95: ${s.gpuP95 === null ? "<b>not measured</b> (no timer queries)" : fmt(s.gpuP95) + " ms"} · RSS last: ${s.rssLast === null ? "<b>not measured</b>" : fmt(s.rssLast, 0) + " MB"} · VRAM last: ${s.vramLast === null ? "<b>not measured</b>" : fmt(s.vramLast, 0) + " MB"} · CPU per-thread: <b>not measured</b> in this slice.</p></div>
  <div class="card"><h3>Coverage — what this session actually measured</h3>
    <p>${cov.map(([label, ok, ev]) => `${esc(label)} ${ok ? kindBadge("measured") : kindBadge("not measured")}`).join(" · ")}</p>
    <p class="muted">A subsystem without its event type (${cov.filter(([, ok]) => !ok).map(([, , ev]) => "<code>" + ev + "</code>").join(", ") || "none missing"}) is not measured — never zero. Click a worst frame below to inspect it, or open the matching page for the full view.</p>
    <p>Findings in range (counts, not verdicts): frame spikes &gt;50 ms: <b>${frameSpikes}</b> · slow ticks &gt;50 ms: <b>${slowTicks}</b> · incidents: <b>${incidents}</b> · deadlocks: <b>${deadlocks}</b> · GL orphans: <b>${g.orphans.length}</b> · leak suspects: <b>${m.suspects.length}</b></p></div>
  <div class="card"><h3>Top mods by event count</h3>
    ${topMods.length ? "<table><tr><th>mod</th><th>events</th></tr>" + topMods.map(([m, n]) => `<tr><td>${esc(m)}</td><td>${n}</td></tr>`).join("") + "</table>" : "<p class='muted'>No mod attribution in the selected range.</p>"}</div>
  <div class="card"><h3>Worst frames (click to inspect)</h3>
    ${worst.length ? "<table><tr><th>frame</th><th>duration ms</th><th>thread</th><th>mod</th></tr>" + worst.map((e) => `<tr data-seq="${e.sequence}"><td>${e.frame_id}</td><td>${fmt(durMs(e))}</td><td>${esc(e.thread_name || "")}</td><td>${esc(e.mod_id || "")}</td></tr>`).join("") + "</table>" : "<p class='muted'>No frame events in range.</p>"}</div>`;
}

function renderFrames(s) {
  const rows = [...s.evs].filter((e) => e.event_type === "frame")
    .sort((a, b) => ((durMs(b) || 0) - (durMs(a) || 0)) * (state.sortDir))
    .slice(0, 200);
  const chart = frameChart(s.frames);
  return `<div class="card"><h3>Frametime series (orange line = 33.33 ms budget)</h3></div>
  <div class="card"><h3>Percentiles &amp; histogram</h3>
    <p>p50 ${fmt(s.p50)} ms · p95 ${fmt(s.p95)} ms · p99 ${fmt(s.p99)} ms · max ${fmt(s.max)} ms · 1% low (mean of worst 1%): ${fmt(s.frames.length ? s.frames.slice().sort((a, b) => b - a).slice(0, Math.max(1, Math.floor(s.frames.length * 0.01))).reduce((a, b) => a + b, 0) / Math.max(1, Math.floor(s.frames.length * 0.01)) : null)} ms</p>
    ${histogram(s.frames)}</div>
  <div class="card"><h3>Frame list (worst 200, click a row to drill down)</h3>
    <table><tr><th>frame</th><th>duration ms</th><th>CPU ms</th><th>thread</th><th>mod</th></tr>
    ${rows.map((e) => `<tr data-seq="${e.sequence}"><td>${e.frame_id}</td><td>${fmt(durMs(e))}</td><td>${fmt(e.attributes && e.attributes.cpu_ms)}</td><td>${esc(e.thread_name || "")}</td><td>${esc(e.mod_id || "")}</td></tr>`).join("")}</table></div>`;
}

function renderMods(s) {
  const rows = Object.entries(s.mods).sort((a, b) => b[1] - a[1]);
  const st = startupStats(s.evs);
  const mx = mixinStats(s.evs);
  const ent = entStats(s.evs);
  const extra = {};
  Object.entries(st.byMod).forEach(([m, ms]) => { (extra[m] = extra[m] || {}).startupMs = ms; });
  mx.transforms.forEach((t) => { if (t.mod_id) (extra[t.mod_id] = extra[t.mod_id] || {}).mixins = ((extra[t.mod_id] || {}).mixins || 0) + 1; });
  [...ent.entities, ...ent.blockEntities].forEach((r) => { if (r.mod_id) (extra[r.mod_id] = extra[r.mod_id] || {}).entityMs = ((extra[r.mod_id] || {}).entityMs || 0) + r.total_ms; });
  const hasExtra = Object.keys(extra).length > 0;
  return `<div class="card"><h3>Mods — ranking by event count</h3>
  <p class="muted">CPU / allocations / retained memory per mod: <b>not measured</b> in this slice — only event counts are available from this session. Do not treat event count as CPU cost.${hasExtra ? " Startup time, mixin transforms and entity cost per mod are shown when the session carries them." : ""}</p>
  ${rows.length ? "<table><tr><th>mod</th><th>events</th><th>share</th>" + (hasExtra ? "<th>startup ms</th><th>mixin transforms</th><th>entity total ms</th>" : "") + "</tr>" + rows.map(([m, n]) => `<tr><td>${esc(m)}</td><td>${n}</td><td>${fmt(n / s.evs.length * 100, 1)}%</td>${hasExtra ? `<td>${extra[m] && extra[m].startupMs !== undefined ? fmt(extra[m].startupMs, 0) : "—"}</td><td>${extra[m] && extra[m].mixins !== undefined ? extra[m].mixins : "—"}</td><td>${extra[m] && extra[m].entityMs !== undefined ? fmt(extra[m].entityMs, 1) : "—"}</td>` : ""}</tr>`).join("") + "</table>" : "<p class='muted'>No mod data.</p>"}</div>`;
}

function renderMemory(s) {
  const m = memStats(s.evs);
  if (!m.samples.length && !m.gcEvents.length && !Object.keys(m.hist).length && !m.suspects.length) {
    return `<div class="card"><h3>Memory</h3><p><b>not measured</b> — this session has no <code>memory.sample</code> / <code>memory.heap</code> / <code>memory.gc</code> / <code>memory.histogram</code> events. Absence of data is not zero. Load a session recorded with the observatory mod, or the synthetic example <code>examples/session-synthetic-memory.jsonl</code>.</p></div>`;
  }
  const heapVals = m.heap.map((p) => p[1]);
  const rssVals = m.rss.map((p) => p[1]);
  const vramVals = m.vram.map((p) => p[1]);
  const nativeVals = m.native.map((p) => p[1]);
  const slopeTxt = m.slope === null ? "not measured (fewer than 2 comparable post-GC samples after warmup)"
    : `${fmt(m.slope)} MB/min (${m.fitSamples} comparable samples after ${fmt(m.warmup, 0)} s warmup) — suspect threshold 5.0 MB/min`;
  const slopeCls = m.slope !== null && m.slope > 5 ? "crit" : "";
  const histSets = Object.keys(m.hist);
  const diffRows = histSets.includes("baseline") && histSets.includes("current")
    ? Object.values(m.hist.current).map((c) => {
        const b = m.hist.baseline[c.cls] || { instances: 0, shallow: 0 };
        return { cls: c.cls, dInst: c.instances - b.instances, dBytes: c.shallow - b.shallow, cur: c.shallow, retained: c.retained };
      }).sort((a, b) => b.dBytes - a.dBytes) : [];
  const modHeapTotalBytes = m.modHeap.reduce((acc, r) => acc + (r.shallow_bytes || 0), 0);
  const modHeapHtml = m.modHeap.length
    ? `<table><tr><th>mod</th><th>shallow RAM (MB)</th><th>% do snapshot</th><th>instâncias</th><th>classes</th></tr>${m.modHeap.map((r) => `<tr><td><code>${esc(r.mod_id || "other")}</code></td><td>${fmt(r.shallow_mb, 2)} MB</td><td>${modHeapTotalBytes ? fmt(((r.shallow_bytes || 0) / modHeapTotalBytes) * 100, 1) + "%" : "—"}</td><td>${(r.instances || 0).toLocaleString()}</td><td>${r.classes || 0}</td></tr>`).join("")}</table>`
    : `<p class="muted"><b>not measured</b> — esta sessão não tem eventos <code>memory.mod_heap</code> (coletados a cada 60s após 15s de warmup).</p>`;
  return `<div class="card"><h3>Memory — ${m.samples.length} samples · heap last ${fmt(heapVals.length ? heapVals[heapVals.length - 1] : null, 0)} MB (max ${fmt(heapVals.length ? maximum(heapVals) : null, 0)} MB)</h3>
    <p class="muted">Heap committed is NOT RSS, and heap used is NOT retained size. Categories are never summed across overlapping kinds. Warmup (first ${fmt(m.warmup, 0)} s) is excluded from the leak slope.</p></div>
  <div class="card"><h3>RAM por Mod (Shallow Heap — <code>GC.class_histogram</code>)</h3>${modHeapHtml}</div>
  <div class="card"><h3>Heap / RSS / native / VRAM over time (MB)</h3><div id="memChart"></div></div>
  <div class="card"><h3>Post-GC live set (comparable samples only)</h3><div id="postGcChart"></div>
    <p>Post-GC slope: <b class="${slopeCls}">${slopeTxt}</b> · post-GC first ${fmt(m.afterGc.length ? m.afterGc[0][1] : null, 1)} MB → last ${fmt(m.afterGc.length ? m.afterGc[m.afterGc.length - 1][1] : null, 1)} MB</p>
    <p>Allocation rate max: ${fmt(m.allocMax, 1)} MB/s · GC pauses: ${m.gcEvents.length} events, ${fmt(m.gcMs, 0)} ms total, overhead ${fmt(m.gcOverhead, 2)}% (threshold 5%) — red ticks on the heap chart are GC events.</p></div>
  <div class="card"><h3>Heap histogram ${histSets.length ? "(" + histSets.join(" vs ") + ")" : ""}</h3>
    ${diffRows.length ? `<table><tr><th data-sort="cls">class</th><th data-sort="dBytes">Δ shallow bytes</th><th data-sort="dInst">Δ instances</th><th>current bytes</th><th>retained (imported)</th></tr>
    ${diffRows.map((r) => `<tr><td>${esc(r.cls)}</td><td>${r.dBytes}</td><td>${r.dInst}</td><td>${r.cur}</td><td>${r.retained !== null ? r.retained + " B" : "—"}</td></tr>`).join("")}</table>`
    : histSets.length ? Object.entries(m.hist).map(([set, rows]) => `<h4>${esc(set)}</h4><table><tr><th>class</th><th>instances</th><th>shallow bytes</th><th>retained (imported)</th></tr>${Object.values(rows).sort((a, b) => b.shallow - a.shallow).slice(0, 10).map((r) => `<tr><td>${esc(r.cls)}</td><td>${r.instances}</td><td>${r.shallow}</td><td>${r.retained !== null ? r.retained + " B" : "—"}</td></tr>`).join("")}</table>`).join("")
    : "<p><b>not measured</b> — no <code>memory.histogram</code> events. Import from <code>jcmd &lt;pid&gt; GC.class_histogram</code> (CLI: <code>observatory memory --histogram &lt;file&gt;</code>).</p>"}</div>
  <div class="card"><h3>Leak suspects (weak-ref lifecycle — suspect, never confirmation)</h3>
    ${m.suspects.length ? `<table><tr><th>suspect</th><th>category</th><th>owner</th><th>lifecycle</th><th>weak ref alive</th><th>GC cycles</th><th>confidence</th></tr>
    ${m.suspects.map((a) => `<tr><td>${esc(a.object || a.suspect_id || "")}</td><td>${esc(a.category || "")}</td><td>${esc(a.owner || "")}</td><td>${esc(a.lifecycle || "")}</td><td>${a.weak_ref_alive === true ? "yes" : a.weak_ref_alive === false ? "no" : "—"}</td><td>${a.gc_cycles_since_release ?? "—"}</td><td>${esc(a.confidence || "suspected")}${m.retainedRows.length ? " (retained import present)" : ""}</td></tr>`).join("")}</table>
    <p class="muted">A live weak reference alone is a suspect, not confirmation — confirm with a heap path to a GC root (MAT/Jifa).</p>`
    : "<p>No leak suspects recorded. Weak-ref lifecycle events absent is <b>not</b> proof of no leak.</p>"}</div>
  <div class="card"><h3>Retained-size analysis (MAT / Jifa import)</h3>
    ${m.retainedRows.length ? `<table><tr><th>class</th><th>retained bytes</th><th>source</th></tr>${m.retainedRows.map((r) => `<tr><td>${esc(r.cls)}</td><td>${r.retained}</td><td>${esc(r.source || "import")}</td></tr>`).join("")}</table><p class="muted">Retained size comes only from the import — it is never computed from object counts.</p>`
    : "<p><b>not measured — no retained-size import.</b> This session has no <code>memory.histogram</code> rows with <code>retained_bytes</code>. Import a MAT/Jifa dominator export to see retained sizes and paths to GC roots; the CLI accepts histogram files (<code>observatory memory --histogram</code>) and heap dumps are opt-in only (<code>observatory memory --dump-manifest --confirm</code> prints the preflight — no dump is taken by the CLI).</p>"}</div>
  <div class="card"><h3>Lifecycle events (world / level / resource / shader)</h3>
    ${m.lifecycle.length ? `<table><tr><th>seq</th><th>lifecycle</th><th>target</th><th>released</th></tr>${m.lifecycle.slice(-20).map((e) => `<tr><td>${e.sequence}</td><td>${esc((e.attributes || {}).lifecycle || "")}</td><td>${esc((e.attributes || {}).target || "")}</td><td>${(e.attributes || {}).released === true ? "yes" : (e.attributes || {}).released === false ? "no — suspect" : "—"}</td></tr>`).join("")}</table>`
    : "<p><b>not measured</b> — no lifecycle events in the selected range.</p>"}
    <p class="muted">Direct buffers last: ${fmt(m.direct.length ? m.direct[m.direct.length - 1][1] : null, 1)} MB · native last: ${fmt(nativeVals.length ? nativeVals[nativeVals.length - 1] : null, 1)} MB · VRAM last: ${fmt(vramVals.length ? vramVals[vramVals.length - 1] : null, 1)} MB (global VRAM when present, not per-process).</p></div>`;
}

function renderGpu(s) {
  const g = gpuStats(s.evs);
  const hasData = g.queries.length || Object.keys(g.ledger).length || g.hw.length || Object.keys(g.phases).length;
  if (!hasData) {
    return `<div class="card"><h3>GPU / Render</h3><p><b>not measured</b> — this session has no <code>gpu.query</code>, <code>gpu.resource</code>, <code>gpu.hardware</code> or <code>render.phase</code> events. Headless sessions cannot validate GPU. Load a session from a real client with timer queries enabled, or the synthetic example <code>examples/session-synthetic-memory.jsonl</code> (timer queries + GL ledger, no real GPU).</p>
    <p class="muted">To capture a real frame for inspection: RenderDoc — open RenderDoc, launch the game, press the capture key during the slow frame (docs: https://renderdoc.org/docs/); Nsight Graphics — Frame Profiler / GPU Trace on the running game (https://developer.nvidia.com/nsight-graphics). The observatory only provides glDebug labels/groups when enabled — it does not inject a capture itself.</p></div>`;
  }
  const durs = g.durs;
  const passRows = Object.entries(g.passes).map(([p, vals]) => ({ pass: p, count: vals.length, p50: percentile(vals, 50), p95: percentile(vals, 95), max: maximum(vals) })).sort((a, b) => b.p95 - a.p95);
  const phaseRows = Object.entries(g.phases).map(([p, v]) => ({ phase: p, count: v.count, cpuP95: percentile(v.cpu, 95), gpuP95: percentile(v.gpu, 95) }));
  const live = g.ledger.filter((r) => !r.deleted);
  const liveBytes = live.reduce((a, r) => a + r.bytes, 0);
  const peakBytes = g.ledger.reduce((a, r) => a + r.bytes, 0);
  return `<div class="card"><h3>GPU / Render — ${g.queries.length} timer queries · coverage ${g.coverage === null ? "not measured" : fmt(g.coverage * 100, 0) + "%"} (available / frames) · backlog max ${g.backlogMax}</h3>
    <p>GPU p50 ${fmt(percentile(durs, 50))} ms · p95 ${fmt(percentile(durs, 95))} ms · p99 ${fmt(percentile(durs, 99))} ms · max ${fmt(durs.length ? maximum(durs) : null)} ms — timer-query results are delayed and non-blocking; a low coverage means most frames have no GPU measurement.</p>
    <p class="muted">Renderer: ${esc(g.renderer || "not measured")} · shader pack: ${esc(g.shader || "not measured")} · CPU submit and GPU run in parallel and are shown in separate lanes — they are never summed as a wall-clock decomposition.</p></div>
  <div class="card"><h3>CPU submit vs GPU duration (separate lanes)</h3><div id="gpuChart"></div></div>
  <div class="card"><h3>Pass breakdown (timer queries per pass)</h3>
    ${passRows.length ? `<table><tr><th data-sort="pass">pass</th><th data-sort="count">queries</th><th data-sort="p95">p95 ms</th><th>p50 ms</th><th>max ms</th></tr>${passRows.map((r) => `<tr><td>${esc(r.pass)}</td><td>${r.count}</td><td>${fmt(r.p95)}</td><td>${fmt(r.p50)}</td><td>${fmt(r.max)}</td></tr>`).join("")}</table>` : "<p><b>not measured</b> — no pass-tagged queries.</p>"}
    <h4>Render phases (CPU submit p95 vs GPU p95)</h4>
    ${phaseRows.length ? `<table><tr><th>phase</th><th>spans</th><th>CPU submit p95 ms</th><th>GPU p95 ms</th></tr>${phaseRows.map((r) => `<tr><td>${esc(r.phase)}</td><td>${r.count}</td><td>${fmt(r.cpuP95)}</td><td>${fmt(r.gpuP95)}</td></tr>`).join("")}</table>` : "<p><b>not measured</b> — no <code>render.phase</code> spans.</p>"}</div>
  <div class="card"><h3>GL resource ledger (estimated bytes — not VRAM per mod)</h3>
    <p>${g.ledger.length} resources · ${live.length} live · live estimated ${liveBytes} B · peak estimated ${peakBytes} B · orphans <b>${g.orphans.length}</b></p>
    ${g.ledger.length ? `<table><tr><th data-sort="id">resource</th><th>type</th><th>owner</th><th data-sort="bytes">estimated bytes</th><th>resizes</th><th>lifecycle</th></tr>
    ${g.ledger.slice().sort((a, b) => b.bytes - a.bytes).slice(0, 50).map((r) => `<tr><td>${esc(r.id)}${g.orphans.some((o) => o.id === r.id) ? " <b>ORPHAN</b>" : ""}</td><td>${esc(r.type || "")}</td><td>${esc(r.owner || "")}</td><td>${r.bytes}</td><td>${r.resizes}</td><td>${r.deleted ? "deleted" : "live"}</td></tr>`).join("")}</table>` : "<p><b>not measured</b> — no <code>gpu.resource</code> events.</p>"}
    <p class="muted">Orphan = live after a lifecycle event (reload/unload) and never deleted. Estimated bytes account for mipmaps/format/compression as reported by the collector — they are not measured VRAM, and driver overhead is not included.</p></div>
  <div class="card"><h3>Hardware sensors ${g.hw.length ? "(" + g.hw.length + " samples)" : ""}</h3>
    ${g.hw.length ? (() => { const l = g.hw[g.hw.length - 1]; return `<p>Last sample — utilisation ${l.gpu_util_pct ?? "—"}% · temp ${l.temp_c ?? "—"} °C · power ${l.power_w ?? "—"} W · clocks ${l.clocks_mhz ?? "—"} MHz · VRAM ${l.vram_used_mb ?? "—"}/${l.vram_total_mb ?? "—"} MB (global VRAM, not Minecraft-exclusive — on Windows WDDM per-process VRAM is not reliably available).</p>`; })() : "<p><b>not measured</b> — no <code>gpu.hardware</code> events (NVML/OS APIs unavailable or disabled).</p>"}</div>
  <div class="card"><h3>Frame capture (RenderDoc / Nsight) — genuine workflow, not an in-app analysis</h3>
    <p>To inspect a slow frame in depth, capture it with an external graphics debugger — the observatory does not fake a capture internally:</p>
    <ol><li><b>RenderDoc</b> (<a href="https://renderdoc.org/docs/">renderdoc.org/docs</a>): launch the game from RenderDoc (or inject into the running process), reproduce the slow frame, press the capture key. The capture shows draw calls, textures, buffers and timings per pass.</li>
    <li><b>Nsight Graphics</b> (<a href="https://developer.nvidia.com/nsight-graphics">developer.nvidia.com/nsight-graphics</a>): use GPU Trace / Frame Profiler on the running game for GPU timings and shader costs.</li>
    <li>Enable the observatory's glDebug labels (KHR_debug) first so passes and resource owners appear labelled inside the capture; keep captures local — they may contain shader/texture data.</li></ol></div>`;
}

/* ---- M6 pages ---- */

function startupWaterfall(st) {
  const c = document.createElement("canvas");
  const W = 960, rowH = 26, topPad = 28, bottomPad = 40;
  const H = Math.max(160, topPad + st.phases.length * rowH + bottomPad);
  c.width = W; c.height = H; c.style.height = "auto";
  const ctx = c.getContext("2d");
  const span = Math.max(1, ...st.phases.map((p) => p.start + (p.duration_ms || 0) / 1000));
  const labelW = 240, padR = 20, plotW = W - labelW - padR, barH = 16;

  ctx.font = "11.5px monospace";
  // Time axis header ticks
  const xSteps = 5;
  for (let i = 0; i <= xSteps; i++) {
    const t = span * (i / xSteps);
    const x = labelW + (i / xSteps) * plotW;
    ctx.strokeStyle = "rgba(148,163,184,0.16)";
    ctx.lineWidth = 1;
    ctx.beginPath(); ctx.moveTo(x, topPad - 6); ctx.lineTo(x, H - bottomPad); ctx.stroke();
    ctx.fillStyle = "#93a1b5";
    ctx.fillText(`${fmt(t, 1)}s`, Math.min(W - padR - 36, Math.max(labelW, x - 10)), 15);
  }
  ctx.strokeStyle = "#334155";
  ctx.beginPath(); ctx.moveTo(labelW, topPad - 6); ctx.lineTo(labelW, H - bottomPad); ctx.stroke();

  st.phases.forEach((p, i) => {
    const rowY = topPad + i * rowH;
    const barY = rowY + 4;
    if (i % 2 === 1) {
      ctx.fillStyle = "rgba(255,255,255,0.025)";
      ctx.fillRect(0, rowY, W, rowH);
    }
    const x0 = labelW + (p.start / span) * plotW;
    const rawName = String(p.phase || "");
    const phaseName = rawName.length > 29 ? rawName.slice(0, 28) + "…" : rawName;
    ctx.fillStyle = p.status === "error" ? "#f87171" : p.status === "warning" ? "#fbbf24" : "#cbd5e1";
    ctx.fillText(phaseName, 8, barY + 12);

    if (p.unobserved) {
      const uw = Math.min(96, Math.max(78, plotW * 0.14));
      ctx.fillStyle = "#334155";
      ctx.fillRect(x0, barY, uw, barH);
      ctx.fillStyle = "#e2e8f0";
      ctx.fillText("unobserved", x0 + 6, barY + 12);
    } else {
      const w = Math.max(4, (p.duration_ms / 1000 / span) * plotW);
      ctx.fillStyle = p.status === "error" ? "#dc2626" : p.status === "warning" ? "#d97706" : "#22c55e";
      ctx.fillRect(x0, barY, w, barH);
      const durTxt = p.duration_ms >= 1000 ? `${fmt(p.duration_ms / 1000, 2)} s (${fmt(p.duration_ms, 0)} ms)` : `${fmt(p.duration_ms, 0)} ms`;
      const tx = Math.min(W - padR - durTxt.length * 7 - 4, x0 + w + 6);
      ctx.fillStyle = "#cbd5e1";
      ctx.fillText(durTxt, Math.max(labelW + 4, tx), barY + 12);
    }
  });

  if (st.firstPlayable) {
    const x = labelW + (st.firstPlayable.start / span) * plotW;
    ctx.strokeStyle = "#38bdf8"; ctx.lineWidth = 2;
    ctx.beginPath(); ctx.moveTo(x, topPad - 6); ctx.lineTo(x, H - bottomPad); ctx.stroke();
    ctx.fillStyle = "#38bdf8";
    ctx.fillText("▼ first playable", Math.min(W - 125, x + 4), H - bottomPad + 14);
  }

  ctx.fillStyle = "#93a1b5";
  ctx.fillText(`span 0 – ${fmt(span, 1)} s · total measured ${fmt(st.total, 0)} ms · unobserved phases are shown grey and are never timed`, 8, H - 10);
  return c;
}

function renderStartupPhaseDetail(p, st, allEvs) {
  if (!p) return "";
  const pct = (st.total && p.duration_ms !== null) ? (p.duration_ms / st.total * 100) : null;
  const endS = p.duration_ms !== null ? p.start + p.duration_ms / 1000 : p.start;
  const correlated = allEvs.filter((e) => {
    if (e.sequence === p.seq || e.event_type === "startup.phase") return false;
    const t = tSec(e);
    return t >= p.start && t <= endS;
  });
  const extraAttrs = Object.entries(p.attributes || {}).filter(([k]) => !["phase", "start_offset_s", "mod_id", "status", "cache_hit", "warning", "note"].includes(k));
  let diagHtml = "";
  if (p.unobserved) {
    diagHtml = `<div class="notice"><b>Fase não observada (${esc(p.phase)}):</b> ocorre antes da inicialização do mod Observatory. Duração detalhada e causa interna não são medidas nesta fatia.</div>`;
  } else if (p.warning) {
    const isTagOverride = /override|tag|datapack/i.test(p.warning);
    diagHtml = `<div class="notice"><b>Aviso registrado nesta fase:</b> <code>${esc(p.warning)}</code>` +
      (isTagOverride
        ? `<br><span class="muted">O que este evento registrou: apenas o resumo do aviso (<code>${esc(p.warning)}</code>). Os nomes individuais das tags sobrescritas e a quebra por listener de reload não vêm gravados no evento <code>startup.phase</code> — quando houver eventos <code>log.marker</code> ou <code>io.operation</code> na mesma janela, eles aparecem abaixo.</span>`
        : `<br><span class="muted">Detalhe extraído diretamente do atributo <code>warning</code> do evento.</span>`) +
      `</div>`;
  } else if (p.note) {
    diagHtml = `<div class="card" style="margin:8px 0"><b>Nota:</b> ${esc(p.note)}</div>`;
  } else {
    diagHtml = `<p class="muted">Nenhum aviso ou erro específico foi anexado a este evento de fase. Veja os eventos correlacionados na mesma janela abaixo ou o JSON bruto no Inspector.</p>`;
  }
  const corrRows = correlated.slice(0, 20).map((e) => {
    const a = e.attributes || {};
    const detail = a.message || a.warning || a.channel || a.subsystem || a.target || a.class || a.phase || "";
    return `<tr data-seq="${e.sequence}"><td>${e.sequence}</td><td>${fmt(tSec(e), 2)}s</td><td><code>${esc(e.event_type)}</code></td><td>${esc(e.mod_id || "—")}</td><td>${esc(String(detail).slice(0, 90))}</td></tr>`;
  }).join("");

  return `<div class="card" id="startupDetailCard" style="border-color:rgba(56,189,248,0.45)">
    <div style="display:flex;justify-content:space-between;align-items:center;flex-wrap:wrap;gap:8px">
      <h3 style="margin:0">🔍 Detalhamento da fase: <code>${esc(p.phase)}</code></h3>
      <span class="badge ${p.status === "error" ? "kind-not-measured" : p.status === "warning" ? "kind-sampled" : "kind-measured"}">${esc(p.status)}</span>
    </div>
    <p style="margin-top:8px">
      <b>Início:</b> +${fmt(p.start, 2)} s ·
      <b>Duração:</b> ${p.unobserved ? "<b>unobserved</b>" : `${fmt(p.duration_ms, 0)} ms (${fmt(p.duration_ms / 1000, 2)} s)`}${pct !== null ? ` (${fmt(pct, 1)}% do total medido)` : ""} ·
      <b>Mod atribuído:</b> <code>${esc(p.mod_id || "não atribuído")}</code> ·
      <b>Thread:</b> ${esc(p.thread_name || "—")} ·
      <b>Cache hit:</b> ${p.cache_hit ? "sim" : "não"} ·
      <b>Medição:</b> ${kindBadge(p.measurement_kind || (p.unobserved ? "not measured" : "measured"))}
    </p>
    ${diagHtml}
    ${extraAttrs.length ? `<p><b>Atributos extras do evento:</b> ${extraAttrs.map(([k, v]) => `<code>${esc(k)}=${esc(JSON.stringify(v))}</code>`).join(" · ")}</p>` : ""}
    <h4 style="margin:10px 0 6px">Eventos correlacionados nesta janela (+${fmt(p.start, 2)}s – +${fmt(endS, 2)}s): ${correlated.length}</h4>
    ${correlated.length
      ? `<table><tr><th>seq</th><th>tempo</th><th>tipo</th><th>mod</th><th>detalhe</th></tr>${corrRows}</table>`
      : `<p class="muted">Nenhum outro evento (<code>log.marker</code>, <code>io.operation</code>, <code>mixin.transform</code>, <code>incident.*</code>) ocorreu dentro do intervalo desta fase nesta sessão.</p>`}
    <details style="margin-top:8px"><summary class="muted" style="cursor:pointer">Ver JSON completo do evento (seq ${p.seq ?? "—"})</summary>
      <pre>${esc(JSON.stringify(p.raw || p.attributes || p, null, 2))}</pre>
    </details>
  </div>`;
}

function renderStartup(s) {
  const st = startupStats(s.evs);
  if (!st.phases.length) {
    return `<div class="card"><h3>Startup</h3><p><b>not measured</b> — this session has no <code>startup.phase</code> events. Phases before the mod entrypoint are unobserved, never invented. Load a session recorded with the observatory mod, or the synthetic example <code>examples/session-synthetic-incidents.jsonl</code>.</p></div>`;
  }
  let selPhase = st.phases.find((p) => p.seq === state.selectedStartupSeq) || null;
  if (!selPhase) {
    selPhase = st.errors[0] || st.warnings[0] || st.phases.find((p) => !p.unobserved) || st.phases[0];
  }
  const byModRows = Object.entries(st.byMod).sort((a, b) => b[1] - a[1])
    .map(([m, ms]) => `<tr><td>${esc(m)}</td><td>${fmt(ms, 0)}</td></tr>`).join("");
  let compareHtml = "";
  if (state.compareEvents) {
    const cst = startupStats(state.compareEvents);
    const rows = [];
    let verdict = "PASS", detail = "candidate is not slower than baseline beyond 5% and no measured phase is missing";
    if (!cst.phases.length) {
      verdict = "not measured"; detail = "the comparison session has no startup.phase events";
    } else {
      st.phases.filter((p) => !p.unobserved).forEach((p) => {
        const q = cst.phases.find((x) => x.phase === p.phase && !x.unobserved);
        if (!q) { rows.push({ phase: p.phase, base: p.duration_ms, cand: null, delta: null, status: "missing in candidate" }); verdict = "FAIL"; detail = "a measured phase is missing in the candidate"; }
        else rows.push({ phase: p.phase, base: p.duration_ms, cand: q.duration_ms, delta: q.duration_ms - p.duration_ms, status: "compared" });
      });
      if (st.total !== null && cst.total !== null && cst.total > st.total * 1.05) { verdict = "FAIL"; detail = "candidate total is more than 5% slower than baseline"; }
    }
    compareHtml = `<div class="card"><h3>Cold vs warm — ${verdict} (${esc(state.compareId || "comparison session")})</h3>
      <p>Baseline (${esc(st.startKind || "unknown")}): ${fmt(st.total, 0)} ms · candidate (${esc(cst.startKind || "unknown")}): ${fmt(cst.total, 0)} ms · ${esc(detail)}</p>
      <table><tr><th>phase</th><th>baseline ms</th><th>candidate ms</th><th>Δ ms</th><th>status</th></tr>
      ${rows.map((r) => `<tr><td>${esc(r.phase)}</td><td>${fmt(r.base, 0)}</td><td>${r.cand === null ? "—" : fmt(r.cand, 0)}</td><td>${r.delta === null ? "—" : fmt(r.delta, 0)}</td><td>${esc(r.status)}</td></tr>`).join("")}</table></div>`;
  }
  return `<div class="card"><h3>Startup waterfall — ${esc(st.startKind || "unknown")} start · measured total ${fmt(st.total, 0)} ms</h3>
    <p class="muted">Phases before the mod entrypoint (process start, JVM init) are <b>unobserved</b> — shown grey, never timed. The blue line marks the first playable frame. Clique em qualquer barra ou linha abaixo para detalhar a fase.</p>
    <div id="startupWaterfall"></div>
    <p><label>Compare with session <input type="file" id="comparePicker" accept=".jsonl"></label>
    ${state.compareEvents ? `<button id="clearCompareBtn" type="button">Clear comparison</button>` : ""}</p></div>
  ${renderStartupPhaseDetail(selPhase, st, s.evs)}
  ${compareHtml}
  <div class="card"><h3>Per-phase timings (clique numa linha para detalhar ou no cabeçalho para ordenar)</h3>
    <table><tr><th data-sort="phase">phase</th><th data-sort="start">offset s</th><th data-sort="duration_ms">duration ms</th><th>mod</th><th>status</th><th>note</th><th></th></tr>
    ${st.phases.map((p) => {
      const isSel = selPhase && p.seq === selPhase.seq;
      return `<tr data-seq="${p.seq}" data-startup-seq="${p.seq}" class="${isSel ? "selected" : ""}" style="cursor:pointer"><td>${esc(p.phase)}</td><td>${fmt(p.start, 1)}</td><td>${p.unobserved ? "<b>unobserved</b>" : fmt(p.duration_ms, 0)}</td><td>${esc(p.mod_id || "—")}</td><td>${esc(p.status)}${p.cache_hit ? " · cache hit" : ""}</td><td>${esc(p.warning || p.note || "")}</td><td><button type="button" class="btn-sm" data-startup-btn="${p.seq}">Detalhar</button></td></tr>`;
    }).join("")}</table></div>
  <div class="card"><h3>Per-mod startup time</h3>
    ${byModRows ? `<table><tr><th>mod</th><th>measured ms</th></tr>${byModRows}</table>` : "<p><b>not measured</b> — no phase carried a mod id.</p>"}
    ${st.warnings.length ? `<p>Warnings: ${st.warnings.map((p) => esc(p.phase + ": " + (p.warning || ""))).join("; ")}</p>` : ""}
    ${st.errors.length ? `<p class="crit">Errors: ${st.errors.map((p) => esc(p.phase)).join(", ")}</p>` : ""}</div>`;
}

function renderNetwork(s) {
  const n = networkStats(s.evs);
  const hasNet = n.channels.length, hasIo = n.io.length, hasLog = n.markers.length;
  if (!hasNet && !hasIo && !hasLog) {
    return `<div class="card"><h3>Network / I/O</h3><p><b>not measured</b> — this session has no <code>network.packet</code>, <code>io.operation</code> or <code>log.marker</code> events. Packet data is aggregate-only by construction: no payload, chat, credential or address is ever stored. Load a session recorded with the observatory mod, or the synthetic example <code>examples/session-synthetic-incidents.jsonl</code>.</p></div>`;
  }
  const subRows = Object.entries(n.bySub).map(([sub, v]) => `<tr><td>${esc(sub)}</td><td>${v.ops}</td><td>${v.bytes}</td><td>${fmt(v.maxMs, 0)}</td><td>${v.errors}</td></tr>`).join("");
  return `<div class="card"><h3>Network — ${n.totalPackets} packets · ${n.totalBytes} bytes · ${n.totalErrors} errors (aggregates only — no payload stored)</h3>
    ${hasNet ? `<table><tr><th data-sort="channel">channel</th><th>packet type</th><th>direction</th><th>phase</th><th data-sort="packets_per_s">packets/s</th><th data-sort="bytes_per_s">bytes/s</th><th>size p95 B</th><th>encode p95 ms</th><th>handler p95 ms</th><th>errors</th></tr>
    ${n.channels.map((c) => `<tr><td>${esc(c.channel)}${n.spam.includes(c) ? " <b>SPAM</b>" : ""}</td><td>${esc(c.packet_type)}</td><td>${esc(c.direction)}</td><td>${esc(c.phase)}</td><td>${fmt(c.packets_per_s, 1)}</td><td>${fmt(c.bytes_per_s, 0)}</td><td>${fmt(c.size_p95, 0)}</td><td>${fmt(c.encode_p95, 2)}</td><td>${fmt(c.handler_p95, 2)}</td><td>${c.errors}</td></tr>`).join("")}</table>
    <p class="muted">Spam threshold: ${M6.NETWORK_SPAM_PER_S} packets/s in the play phase (login handshake is a separate window and is never counted as spam). A channel above it is a suspect, not proof of a bug.</p>`
    : "<p><b>not measured</b> — no <code>network.packet</code> aggregates.</p>"}</div>
  <div class="card"><h3>Disk I/O by subsystem</h3>
    ${hasIo ? `<table><tr><th>subsystem</th><th>operations</th><th>bytes</th><th>max duration ms</th><th>errors</th></tr>${subRows}</table>
    <h4>I/O-stall correlations (critical-path I/O + blocked thread in the same window)</h4>
    ${n.stalls.length ? `<table><tr><th>subsystem</th><th>operation</th><th>duration ms</th><th>blocked thread</th><th>confirmed</th></tr>
    ${n.stalls.map((st) => `<tr><td>${esc(st.subsystem)}</td><td>${esc(st.operation)}</td><td>${fmt(st.duration_ms, 0)}</td><td>${st.blocked ? esc(`${st.blocked.event_type} ${fmt(st.blocked.duration_ms, 0)} ms (${st.blocked.thread || "?"})`) : "none in window"}</td><td>${st.confirmed ? "yes" : "no — unconfirmed"}</td></tr>`).join("")}</table>`
    : "<p>No critical-path I/O above the 250 ms stall threshold.</p>"}
    ${n.asyncLong.length ? `<p class="muted">Long async I/O NOT blamed (no blocked thread): ${n.asyncLong.map((r) => esc(`${r.subsystem} ${r.operation} ${fmt(r.duration_ms, 0)} ms`)).join("; ")}.</p>` : ""}`
    : "<p><b>not measured</b> — no <code>io.operation</code> aggregates.</p>"}</div>
  <div class="card"><h3>Log-spam fingerprints (deduplicated, redacted)</h3>
    ${hasLog ? `<table><tr><th data-sort="fingerprint">fingerprint</th><th>level</th><th>count</th><th data-sort="rate_per_min">rate/min</th><th>redacted message</th><th>nested causes</th></tr>
    ${n.markers.map((m) => `<tr><td>${esc(m.fingerprint)}${n.logSpam.includes(m) ? " <b>SPAM</b>" : ""}</td><td>${esc(m.level)}</td><td>${m.count}</td><td>${fmt(m.rate_per_min, 1)}</td><td>${esc(m.message_redacted)}</td><td>${esc(m.nested_causes.join(" ← ") || "—")}</td></tr>`).join("")}</table>
    <p class="muted">Spam threshold: ${M6.LOG_SPAM_PER_MIN}/min. Only fingerprints, rates and redacted snippets are shown — raw log lines, tokens and addresses are never stored.</p>`
    : "<p><b>not measured</b> — no <code>log.marker</code> events.</p>"}</div>`;
}

function renderMixins(s) {
  const mx = mixinStats(s.evs);
  if (!mx.transforms.length && !mx.listeners.length) {
    return `<div class="card"><h3>Mixins / Events</h3><p><b>not measured</b> — this session has no <code>mixin.transform</code> or <code>eventbus.listener</code> events. Load a session recorded with the observatory mod, or the synthetic example <code>examples/session-synthetic-incidents.jsonl</code>.</p></div>`;
  }
  const injTypes = [...new Set(mx.transforms.map((t) => t.injection))].sort();
  const pris = [...new Set(mx.transforms.map((t) => t.priority))].sort((a, b) => (a ?? 0) - (b ?? 0));
  const rows = mx.transforms.filter((t) =>
    (!state.mxInj || t.injection === state.mxInj) &&
    (!state.mxPri || String(t.priority) === state.mxPri));
  return `<div class="card"><h3>Mixins — ${mx.transforms.length} transforms · ${mx.overlaps.length} overlaps (${mx.investigate.length} investigate, ${mx.compatible.length} compatible) · ${mx.failed.length} failed applies</h3>
    <p><label>Injection <select id="mxInjSel"><option value="">all</option>${injTypes.map((i) => `<option value="${esc(i)}"${state.mxInj === i ? " selected" : ""}>${esc(i)}</option>`).join("")}</select></label>
    <label>Priority <select id="mxPriSel"><option value="">all</option>${pris.map((p) => `<option value="${p}"${state.mxPri === String(p) ? " selected" : ""}>${p}</option>`).join("")}</select></label>
    <span class="muted">Filters apply to the transform graph below.</span></p>
    <p class="muted">Overlap is an indicator for investigation — a confirmed conflict needs a reproduction test (remove one mixin, rerun). A compatible overlap is never shown as a conflict.</p></div>
  <div class="card"><h3>Mixin target graph (mod → config → method → site)</h3>
    <table><tr><th>mod</th><th>mixin config</th><th>target class</th><th>method</th><th>injection</th><th>priority</th><th>outcome</th></tr>
    ${rows.map((t) => `<tr><td>${esc(t.mod_id || "—")}</td><td>${esc(t.mixin_config || "—")}</td><td>${esc(t.target_class)}</td><td>${esc(t.target_method)}</td><td>${esc(t.injection)}</td><td>${t.priority ?? "—"}</td><td>${esc(t.outcome)}${t.error ? " — " + esc(t.error) : ""}</td></tr>`).join("") || "<tr><td colspan='7'>No transforms match the filters.</td></tr>"}</table></div>
  <div class="card"><h3>Overlaps</h3>
    ${mx.overlaps.length ? `<table><tr><th>target</th><th>classification</th><th>injections</th><th>mods</th></tr>
    ${mx.overlaps.map((o) => `<tr><td>${esc(o.target_class)}.${esc(o.target_method)}</td><td><b>${esc(o.classification)}</b></td><td>${o.transforms.map((t) => esc(`${t.injection} p${t.priority}`)).join(", ")}</td><td>${esc(o.mods.join(", "))}</td></tr>`).join("")}</table>`
    : "<p>No overlapping transforms in the selected range.</p>"}</div>
  <div class="card"><h3>EventBus rankings (click a header to sort)</h3>
    ${mx.listeners.length ? `<table><tr><th data-sort="owner">owner</th><th>event</th><th>side</th><th data-sort="calls">calls</th><th data-sort="total_ms">total ms</th><th>self ms</th><th>calls/s</th><th>exceptions</th></tr>
    ${mx.listeners.map((r) => `<tr><td>${esc(r.owner)}${mx.hot.includes(r) ? " <b>HOT</b>" : ""}</td><td>${esc(r.event_type)}</td><td>${esc(r.side)}</td><td>${r.calls}</td><td>${fmt(r.total_ms, 0)}</td><td>${fmt(r.self_ms, 0)}</td><td>${fmt(r.calls_per_s, 1)}</td><td>${r.exceptions}</td></tr>`).join("")}</table>
    <p class="muted">Hot threshold: ${M6.EVENT_HOT_MS} ms total. Listener semantics were not changed — compare against a run with the listener removed in a copy.</p>`
    : "<p><b>not measured</b> — no <code>eventbus.listener</code> events.</p>"}</div>`;
}

function causeTreeHTML(chain, suppressed) {
  if (!chain.length && !suppressed.length) return "<p>No cause chain recorded — cause is <b>unknown</b>, not asserted.</p>";
  const rows = chain.map((c, i) => `<li>${i === 0 ? "" : "caused by: "}${esc(c.exception)} — ${esc(redactText(c.message_redacted || ""))}${c.stack_frames && c.stack_frames.length ? `<br><span class="muted">${esc(c.stack_frames.join(" → "))}</span>` : ""}</li>`).join("");
  const sup = suppressed.map((s) => `<li>suppressed: ${esc(s)}</li>`).join("");
  return `<ul>${rows}${sup}</ul>`;
}

function renderIncidents(s) {
  const inc = incidentStats(s.evs);
  const slowTicks = s.evs.filter((e) => e.event_type === "tick" && (durMs(e) || 0) > 50);
  const hasData = inc.incidents.length || inc.end !== null || inc.locks.length || inc.deadlocks.length;
  if (!hasData) {
    return `<div class="card"><h3>Incidents</h3><p><b>not measured</b> — this session has no <code>incident.*</code> events and no <code>session.end</code>. A missing incident is not proof the run was clean: the watchdog may have been disabled. Load a session with incident capture, or the synthetic example <code>examples/session-synthetic-incidents.jsonl</code>.</p></div>`;
  }
  const sel = state.selectedIncident
    ? inc.incidents.find((i) => i.id === state.selectedIncident) : null;
  const timelineRows = sel ? Object.entries(sel.timeline_by_type).sort((a, b) => b[1] - a[1])
    .map(([t, n]) => `<tr><td>${esc(t)}</td><td>${n}</td></tr>`).join("") : "";
  return `<div class="card"><h3>Incidents — ${inc.incidents.length} recorded · session exit: ${esc(inc.exitKind || "unknown")}${inc.exitReason ? ` (reason: ${esc(inc.exitReason)})` : ""}${inc.lastGap !== null ? ` · last-event gap ${fmt(inc.lastGap, 1)} s (trailing trace may be lost)` : ""}</h3>
    <p class="muted">Severity and confidence are separate: confidence is graded from the evidence actually present. Click a row to see its T-minus timeline, cause tree and attachments; click again in the inspector for the raw event.</p>
    <table><tr><th data-sort="id">incident</th><th>kind</th><th>severity</th><th>confidence</th><th>T-minus events</th><th>watchdog</th></tr>
    ${inc.incidents.map((i) => `<tr data-incident="${i.id}" data-seq="${i.seq}"${state.selectedIncident === i.id ? " class='selected'" : ""}><td>${i.id}</td><td>${esc(i.kind)}</td><td>${esc(i.severity)}</td><td>${esc(i.confidence)}</td><td>${i.timeline_events}</td><td>${esc(i.watchdog_state || "not recorded")}</td></tr>`).join("") || "<tr><td colspan='6'>No incident markers in the selected range.</td></tr>"}</table>
    <p>Slow ticks (&gt;50 ms) in range: ${slowTicks.length}</p></div>
  ${sel ? `<div class="card"><h3>Incident ${sel.id} — ${esc(sel.kind)} (${esc(sel.severity)}, confidence ${esc(sel.confidence)})</h3>
    <h4>T-minus timeline (60 s before the incident)</h4>
    <table><tr><th>event type</th><th>count</th></tr>${timelineRows}</table>
    <h4>Cause tree</h4>${causeTreeHTML(sel.cause_chain, sel.suppressed)}
    <h4>Attachments manifest</h4>
    <p>Evidence: ${esc(JSON.stringify(sel.evidence))}</p>
    <p>Truncation: ${sel.evidence.truncated ? `${sel.evidence.truncated_lines || "?"} log lines dropped from the tail` : "no truncation recorded"} · malformed session lines are counted by the CLI loader, not hidden.</p>
    <p>Watchdog state: ${esc(sel.watchdog_state || "not recorded")} · auto-restart: never — the watchdog captures only, it does not kill or restart.</p>
    <p><button id="incidentExportBtn" type="button">Download incident bundle (JSON)</button>
    <span class="muted">Full .zip bundle (manifest + findings + timeline + redacted logs + session subset): <code>observatory incidents export ${sel.id} --session &lt;file&gt; --out &lt;zip&gt;</code> — no .hprof by default.</span></p></div>` : ""}
  ${inc.deadlocks.length ? `<div class="card"><h3>Deadlocks (observed wait cycles — confirmed)</h3>
    ${inc.deadlocks.map((d) => `<p>Cycle: ${esc(d.cycle.join(" ↔ "))} · locks ${esc(d.locks.join(", "))} · wait ${fmt(d.wait_ms, 0)} ms</p>`).join("")}</div>` : ""}
  ${inc.locks.length ? `<div class="card"><h3>Lock waits</h3>
    <table><tr><th>lock</th><th>waiter</th><th>owner</th><th>wait ms</th></tr>
    ${inc.locks.map((l) => `<tr><td>${esc(l.lock || "")}</td><td>${esc(l.waiter || "")}</td><td>${esc(l.owner || "")}</td><td>${fmt(l.wait_ms, 0)}</td></tr>`).join("")}</table>
    <p class="muted">Only real waits with owner + waiter are listed; idle workers are not flagged.</p></div>` : ""}
  ${inc.dropped.length ? `<div class="card"><h3>Dropped events (collector overflow)</h3>
    ${inc.dropped.map((d) => `<p>${esc(d.collector || "")}: ${d.count} dropped in ${esc(d.interval || "")}</p>`).join("")}</div>` : ""}`;
}

/* ---- M7: CPU flamegraph, timeline, compare, lab, bisect, settings ---- */

const LAB_SCENARIOS = [
  { id: "B01", desc: "Cold/warm boot to menu" },
  { id: "B02", desc: "Create/load world — first playable frame" },
  { id: "B03", desc: "Idle camera, no shader — baseline FPS/MSPT/CPU/RAM" },
  { id: "B04", desc: "Walk/fly existing chunks — frame tails, load/rebuild/IO, no unintended generation" },
  { id: "B05", desc: "New chunks flight — chunks/s, per-stage/feature, backlog, completeness" },
  { id: "B06", desc: "Dense forest / procedural trees — generation and rendering, tree counts/borders" },
  { id: "B07", desc: "Village / NPC / pathfinding — entity AI, MSPT, simulation invariants" },
  { id: "B09", desc: "Shader/PBR off vs on — GPU/CPU phases, resource use, visual checks" },
  { id: "B10", desc: "Distant Horizons off/on, same workload — LOD throughput/backlog, quality policy, CPU contention" },
  { id: "B11", desc: "DH Turbo / other generator variants — stage completeness, duplicate work, same-world invariants" },
  { id: "B12", desc: "Sustained exploration 30-60min — heap post-GC slope, native/GL growth, queues, crashes" },
  { id: "B13", desc: "Repeated enter/exit worlds — world/level/thread/resource leaks" },
  { id: "B14", desc: "Repeated dimension swaps — entity/chunk/resource release and correctness" },
  { id: "B15", desc: "Resource/shader reload cycles — GL ledger, heap/native, error-free reload" },
  { id: "B17", desc: "Crash/freeze/OOM synthetic — incident capture, durability, correct confidence" },
  { id: "B18", desc: "Profiler overhead — Off vs Passive/Standard/Investigation on identical workload" },
];
const PROFILES = [
  { id: "Off", collects: "hooks disabled, no persistent sampler", overhead: "practically baseline" },
  { id: "Passive", collects: "frame/tick counters, GC, memory, heartbeat, compact black box", overhead: "<1%" },
  { id: "Standard", collects: "CPU sampling, subsystem/mod aggregates, selected queues", overhead: "<3%" },
  { id: "Investigation", collects: "finer sampling, selected traces, GL queries, targeted hooks", overhead: "<10%" },
  { id: "DeepTrace", collects: "narrow instrumentation, limited duration, detailed data", overhead: "variable — cost reported" },
];
/* Lab gate defaults mirror lab/runner.py DEFAULT_TOLERANCES exactly. */
const LAB_TOL = { frametime_pct: 5.0, mspt_pct: 5.0, memory_pct: 10.0, throughput_pct: 10.0 };

/* ---- Flamegraph: aggregate spans by call path; self = inclusive minus
   children (clamped at 0 — concurrent/overlapping children are flagged,
   never silently double-counted). Width is proportional to inclusive
   time; zooming re-roots the tree and preserves totals. ---- */
function flameStats(evs, threadFilter) {
  const spans = evs.filter((e) => e.event_type === "span" && typeof e.duration_ns === "number");
  const nodes = {};
  spans.forEach((e) => {
    const id = e.span_id || `seq-${e.sequence}`;
    nodes[id] = { id, name: e.name || (e.attributes && e.attributes.name) || "span",
      durMs: e.duration_ns / 1e6,
      cpuMs: typeof e.cpu_time_ns === "number" ? e.cpu_time_ns / 1e6 : null,
      thread: e.thread_name || "unknown", mod: e.mod_id || null,
      kind: e.measurement_kind || "not measured", parentId: e.parent_span_id || null,
      corr: e.correlation_id || null, tsNs: e.ts_ns || 0, children: [] };
  });
  const kept = Object.values(nodes).filter((n) => !threadFilter || n.thread === threadFilter);
  const byId = {};
  kept.forEach((n) => { byId[n.id] = n; });
  const roots = [];
  kept.forEach((n) => {
    const p = n.parentId && byId[n.parentId];
    if (p && p !== n) p.children.push(n);
    else roots.push(n);
  });
  kept.forEach((n) => {
    const childSum = n.children.reduce((a, c) => a + c.durMs, 0);
    n.selfMs = Math.max(0, n.durMs - childSum);
    n.childOverlapMs = Math.max(0, childSum - n.durMs);
  });
  const threads = [...new Set(spans.map((e) => e.thread_name || "unknown"))].sort();
  const totalMs = roots.reduce((a, r) => a + r.durMs, 0);
  const totalSelfMs = kept.reduce((a, n) => a + n.selfMs, 0);
  const agg = { name: "(root)", path: "", inclusiveMs: totalMs, selfMs: totalSelfMs,
    samples: roots.length, children: new Map(), kind: "measured" };
  const addToAgg = (node, aggNode) => {
    let child = aggNode.children.get(node.name);
    if (!child) {
      child = { name: node.name, path: aggNode.path ? aggNode.path + " > " + node.name : node.name,
        inclusiveMs: 0, selfMs: 0, samples: 0, children: new Map(),
        kind: node.kind, thread: node.thread, mod: node.mod };
      aggNode.children.set(node.name, child);
    }
    child.inclusiveMs += node.durMs; child.selfMs += node.selfMs; child.samples += 1;
    node.children.forEach((c) => addToAgg(c, child));
  };
  roots.forEach((r) => addToAgg(r, agg));
  const flat = [];
  const walk = (a) => { a.children.forEach((c) => { flat.push(c); walk(c); }); };
  walk(agg);
  const hot = flat.filter((n) => n.selfMs > 0)
    .sort((a, b) => b.selfMs - a.selfMs).slice(0, 10);
  const byName = {};
  kept.forEach((n) => {
    const r = byName[n.name] || (byName[n.name] = { name: n.name, selfMs: 0, samples: 0, callers: new Set() });
    r.selfMs += n.selfMs; r.samples += 1;
    const p = n.parentId && byId[n.parentId];
    if (p) r.callers.add(p.name);
  });
  const bottomUp = Object.values(byName)
    .map((r) => ({ ...r, callers: [...r.callers].sort() }))
    .sort((a, b) => b.selfMs - a.selfMs);
  const locks = evs.filter((e) => e.event_type === "cpu.lock").map((e) => {
    const a = e.attributes || {};
    return { lock: a.lock, waiter: a.waiter_thread, owner: a.owner_thread, wait_ms: a.wait_ms ?? null };
  });
  const deadlocks = evs.filter((e) => e.event_type === "cpu.deadlock").map((e) => {
    const a = e.attributes || {};
    return { cycle: a.cycle || [], locks: a.locks || [], wait_ms: a.wait_ms ?? null };
  });
  const flows = {};
  kept.forEach((n) => {
    if (!n.corr) return;
    (flows[n.corr] = flows[n.corr] || []).push(n);
  });
  const asyncFlows = Object.entries(flows).map(([id, ns]) => {
    const s = [...ns].sort((a, b) => a.tsNs - b.tsNs);
    const wallMs = s.length > 1 ? (maximum(s.map((n) => n.tsNs + n.durMs * 1e6)) - minimum(s.map((n) => n.tsNs))) / 1e6 : s[0].durMs;
    return { id, spans: s.map((n) => `${n.name} (${n.thread}, ${fmt(n.durMs, 1)} ms)`), wallMs };
  });
  return { spans: kept, roots, totalMs, totalSelfMs, agg, hot, bottomUp, threads,
    locks, deadlocks, asyncFlows,
    overlapMs: kept.reduce((a, n) => a + n.childOverlapMs, 0),
    kind: spans.some((e) => e.measurement_kind === "sampled") ? "sampled"
      : (spans.length ? (spans[0].measurement_kind || "not measured") : "not measured") };
}
function findAggNode(agg, path) {
  if (!path) return agg;
  const parts = path.split(" > ");
  let cur = agg;
  for (const p of parts) { cur = cur.children.get(p); if (!cur) return agg; }
  return cur;
}
function flameSvg(agg, zoomPath) {
  const root = findAggNode(agg, zoomPath);
  const total = root.inclusiveMs || 0;
  const rows = [];
  const walk = (node, depth, x0) => {
    rows[depth] = rows[depth] || [];
    rows[depth].push({ node, x0, w: total ? node.inclusiveMs / total * 900 : 0 });
    let x = x0;
    [...node.children.values()].sort((a, b) => b.inclusiveMs - a.inclusiveMs).forEach((c) => {
      walk(c, depth + 1, x);
      x += total ? c.inclusiveMs / total * 900 : 0;
    });
  };
  walk(root, 0, 0);
  const H = Math.max(60, rows.length * 22 + 24);
  const palette = ["#2c6e3f", "#3a7d44", "#4caf7d", "#5b8dd9", "#8e6cc8", "#b58900"];
  let svg = `<svg viewBox="0 0 900 ${H}" width="900" height="${H}" role="img" aria-label="Flamegraph, root ${esc(root.name)}, total ${fmt(total, 1)} ms">`;
  rows.forEach((row, d) => {
    row.forEach(({ node, x0, w }) => {
      if (w < 0.5) return;
      const pct = total ? node.inclusiveMs / total * 100 : 0;
      const fill = node.selfMs > 0 && node.inclusiveMs > 0 && node.selfMs / node.inclusiveMs > 0.8
        ? "#b58900" : palette[d % palette.length];
      svg += `<g data-flame-path="${esc(node.path)}" tabindex="0"><rect x="${x0.toFixed(1)}" y="${d * 22 + 4}" width="${Math.max(1, w - 1).toFixed(1)}" height="18" fill="${fill}" stroke="#0e1012" stroke-width="0.5"><title>${esc(node.name)} — self ${fmt(node.selfMs, 2)} ms, inclusive ${fmt(node.inclusiveMs, 2)} ms (${fmt(pct, 1)}% of zoomed total), ${node.samples} sample${node.samples === 1 ? "" : "s"}</title></rect>${w > 48 ? `<text x="${(x0 + 4).toFixed(1)}" y="${d * 22 + 17}" font-size="11" fill="#fff">${esc(node.name)}</text>` : ""}</g>`;
    });
  });
  svg += `<text x="4" y="${H - 6}" font-size="11" fill="#888">root ${esc(root.name)} — ${fmt(total, 1)} ms · click a frame to zoom (totals preserved); click the breadcrumb or Reset to zoom out</text></svg>`;
  return svg;
}
function renderCpu(s) {
  const f = flameStats(s.evs, state.cpuThread);
  if (!f.spans.length) {
    return `<div class="card"><h3>CPU / Threads</h3><p><b>not measured</b> — this session has no <code>span</code> events (CPU profiling spans from a Spark/JFR import). Flamegraphs need span hierarchies with <code>span_id</code> / <code>parent_span_id</code> / <code>duration_ns</code>; frame and tick totals alone cannot build one. Load a session recorded with CPU sampling enabled, or the synthetic example <code>examples/session-synthetic-spans.jsonl</code> (3 render frames + 2 server ticks, hand-checkable totals).</p>
    <p class="muted">Lock/wait and async-flow data are also absent — they come from <code>cpu.lock</code> / <code>cpu.deadlock</code> events and spans carrying a <code>correlation_id</code>.</p></div>`;
  }
  const zoomNode = findAggNode(f.agg, state.cpuZoom);
  const crumbs = state.cpuZoom
    ? `<p>Zoomed into <b>${esc(state.cpuZoom)}</b> — ${fmt(zoomNode.inclusiveMs, 1)} ms of ${fmt(f.totalMs, 1)} ms total <button id="cpuZoomReset" type="button">Reset zoom</button></p>` : "";
  const threadOpts = f.threads.map((t) => `<option value="${esc(t)}"${state.cpuThread === t ? " selected" : ""}>${esc(t)}</option>`).join("");
  const flameHtml = state.cpuView === "topdown"
    ? `<div id="flameHost">${flameSvg(f.agg, state.cpuZoom)}</div>
       <p class="muted">Width ∝ inclusive time ${kindBadge(f.kind)}. Self time is shown in the tooltip and the table below. ${f.overlapMs > 0 ? `<b>Warning:</b> ${fmt(f.overlapMs, 1)} ms of child time overlaps its parent (concurrent spans) — self time was clamped, not double-counted.` : "No overlapping child spans in this forest."}</p>`
    : `<table><tr><th data-sort="name">function</th><th data-sort="selfMs">self ms total</th><th>% of total</th><th>samples</th><th>callers</th></tr>
       ${f.bottomUp.map((r) => `<tr><td>${esc(r.name)}</td><td>${fmt(r.selfMs, 2)}</td><td>${fmt(f.totalMs ? r.selfMs / f.totalMs * 100 : null, 1)}%</td><td>${r.samples}</td><td>${esc(r.callers.join(", ") || "— (root)")}</td></tr>`).join("")}</table>
       <p class="muted">Bottom-up: self time summed per function across all call paths, with its callers. ${kindBadge(f.kind)}</p>`;
  return `<div class="card"><h3>CPU / Threads — flamegraph ${kindBadge(f.kind)} · ${f.spans.length} spans · forest total ${fmt(f.totalMs, 1)} ms</h3>
    <p><label>Thread <select id="cpuThreadSel"><option value="">all threads</option>${threadOpts}</select></label>
    <label>View <select id="cpuViewSel"><option value="topdown"${state.cpuView === "topdown" ? " selected" : ""}>top-down flamegraph</option><option value="bottomup"${state.cpuView === "bottomup" ? " selected" : ""}>bottom-up (self time)</option></select></label>
    <span class="muted">Thread filter and zoom apply to the flamegraph, hot table and bottom-up view. CPU time is never inferred from wall time — spans without <code>cpu_time_ns</code> show wall time only.</span></p>
    ${crumbs}${flameHtml}</div>
  <div class="card"><h3>Top hot frames (by self time)</h3>
    <table><tr><th data-sort="name">frame</th><th data-sort="selfMs">self ms</th><th>inclusive ms</th><th>% of total</th><th>samples</th><th></th></tr>
    ${f.hot.map((n) => `<tr><td>${esc(n.name)}</td><td>${fmt(n.selfMs, 2)}</td><td>${fmt(n.inclusiveMs, 2)}</td><td>${fmt(f.totalMs ? n.selfMs / f.totalMs * 100 : null, 1)}%</td><td>${n.samples}</td><td><button type="button" data-zoom-path="${esc(n.path)}">zoom</button></td></tr>`).join("") || "<tr><td colspan='6'>No self time recorded.</td></tr>"}</table></div>
  <div class="card"><h3>Lock / wait graph</h3>
    ${f.locks.length ? `<table><tr><th>lock</th><th>waiter</th><th>owner</th><th>wait ms</th></tr>${f.locks.map((l) => `<tr><td>${esc(l.lock || "")}</td><td>${esc(l.waiter || "")}</td><td>${esc(l.owner || "")}</td><td>${fmt(l.wait_ms, 1)}</td></tr>`).join("")}</table>
    <p class="muted">Only real waits with owner + waiter are listed; idle workers are not flagged.</p>` : "<p><b>not measured</b> — no <code>cpu.lock</code> events in the selected range.</p>"}
    ${f.deadlocks.length ? `<p class="crit">Deadlocks (observed wait cycles — confirmed): ${f.deadlocks.map((d) => esc(d.cycle.join(" ↔ "))).join("; ")}</p>` : ""}</div>
  <div class="card"><h3>Async flow (submit → complete, by correlation id)</h3>
    ${f.asyncFlows.length ? `<table><tr><th>correlation id</th><th>spans</th><th>wall ms</th></tr>${f.asyncFlows.map((fl) => `<tr><td>${esc(fl.id)}</td><td>${esc(fl.spans.join(" → "))}</td><td>${fmt(fl.wallMs, 1)}</td></tr>`).join("")}</table>` : "<p><b>not measured</b> — no spans carry a <code>correlation_id</code> in the selected range.</p>"}</div>`;
}

/* ---- Timeline: frames/ticks/markers on one shared axis; the window
   can be applied as the shared time range for every other page. ---- */
function timelineWindow() {
  const evs = state.events;
  if (!evs.length) return { from: 0, to: 30, span: 30 };
  const t0 = state.t0 || evs[0].ts_ns || 0;
  const span = Math.max(1, (evs[evs.length - 1].ts_ns - t0) / 1e9);
  return { from: state.tlFrom ?? 0, to: state.tlTo ?? span, span };
}
function timelineCanvas(evs, from, to) {
  const c = document.createElement("canvas");
  const W = 900, H = 210;
  c.width = W; c.height = H; c.style.height = "auto";
  const ctx = c.getContext("2d");
  const padL = 62, padR = 18, padT = 16, padB = 42;
  const plotW = W - padL - padR, plotH = H - padT - padB;
  const span = Math.max(0.001, to - from);
  const x = (t) => padL + ((t - from) / span) * plotW;
  const frames = evs.filter((e) => e.event_type === "frame");
  const fmax = Math.max(35, ...frames.map((e) => durMs(e) || 0));

  ctx.font = "11px monospace";
  [0, 33.33, fmax].forEach((v) => {
    const y = padT + plotH - (Math.min(v, fmax) / fmax) * plotH;
    ctx.strokeStyle = v === 33.33 ? "rgba(181,137,0,0.65)" : "rgba(148,163,184,0.16)";
    ctx.beginPath(); ctx.moveTo(padL, y); ctx.lineTo(W - padR, y); ctx.stroke();
    ctx.fillStyle = v === 33.33 ? "#fbbf24" : "#93a1b5";
    ctx.fillText(`${fmt(v, v === 33.33 ? 1 : 0)} ms`, 6, y + 4);
  });
  for (let i = 0; i <= 5; i++) {
    const t = from + span * (i / 5);
    const tx = padL + (i / 5) * plotW;
    ctx.fillStyle = "#93a1b5";
    ctx.fillText(`${fmt(t, 1)}s`, Math.min(W - padR - 36, Math.max(padL, tx - 10)), padT + plotH + 15);
  }

  frames.forEach((e) => {
    const t = tSec(e), d = durMs(e) || 0;
    if (t < from || t > to) return;
    ctx.fillStyle = d > 50 ? "#f87171" : d > 33.33 ? "#fbbf24" : "#4ade80";
    const h = Math.min(d, fmax) / fmax * plotH;
    ctx.fillRect(x(t), padT + plotH - h, 2, h);
  });
  ctx.fillStyle = "#38bdf8";
  evs.filter((e) => e.event_type === "tick").forEach((e) => {
    const t = tSec(e); if (t < from || t > to) return;
    ctx.fillRect(x(t), padT + plotH + 2, 1.5, 5);
  });
  ctx.fillStyle = "#f87171";
  evs.filter((e) => typeof e.event_type === "string" && e.event_type.startsWith("incident.")).forEach((e) => {
    const t = tSec(e); if (t < from || t > to) return;
    ctx.fillRect(x(t), padT, 2, plotH);
  });
  ctx.fillStyle = "#a78bfa";
  evs.filter((e) => e.event_type === "memory.gc").forEach((e) => {
    const t = tSec(e); if (t < from || t > to) return;
    ctx.fillRect(x(t), padT, 1.5, 28);
  });
  ctx.fillStyle = "#93a1b5";
  ctx.fillText(`frame bars (green <33.3 ms, amber <50 ms, red >50 ms) · ticks (blue) · incidents (red) · GC (purple) · ${fmt(from, 1)}–${fmt(to, 1)}s`, padL, H - 8);
  return c;
}
function renderTimeline(s) {
  const evs = state.events;
  if (!evs.length) {
    return `<div class="card"><h3>Timeline</h3><p><b>not measured</b> — no session loaded. Load a session file to see frames, ticks, incidents and GC markers on one shared axis.</p></div>`;
  }
  const w = timelineWindow();
  const inWin = evs.filter((e) => { const t = tSec(e); return t >= w.from && t <= w.to; });
  const inc = inWin.filter((e) => typeof e.event_type === "string" && e.event_type.startsWith("incident."));
  const gc = inWin.filter((e) => e.event_type === "memory.gc");
  const marks = inWin.filter((e) => e.event_type === "session.mark");
  return `<div class="card"><h3>Timeline — shared axis · window ${fmt(w.from, 1)}–${fmt(w.to, 1)} s</h3>
    <p class="muted">Click the chart to centre the window on that time. Zooming here only changes this page's window until you apply it.</p>
    <div id="tlChart"></div>
    <p><button id="tlZoomIn" type="button">Zoom in</button>
    <button id="tlZoomOut" type="button">Zoom out</button>
    <button id="tlReset" type="button">Reset to full session</button>
    <button id="tlApply" type="button">Apply window as shared time range</button>
    <span class="muted">Shared range is currently ${state.rangeFrom}–${state.rangeTo} s (see the range bar above).</span></p></div>
  <div class="card"><h3>Markers in window (${inWin.length} events)</h3>
    <p>Incidents: ${inc.length} · GC events: ${gc.length} · session marks: ${marks.length} · frames: ${inWin.filter((e) => e.event_type === "frame").length} · ticks: ${inWin.filter((e) => e.event_type === "tick").length}</p>
    ${inc.length ? `<table><tr><th>time s</th><th>incident</th><th>kind</th></tr>${inc.map((e) => `<tr data-seq="${e.sequence}"><td>${fmt(tSec(e), 2)}</td><td>${esc(e.event_type)}</td><td>${esc((e.attributes || {}).kind || "")}</td></tr>`).join("")}</table>` : "<p class='muted'>No incidents in this window.</p>"}
    ${marks.length ? `<table><tr><th>time s</th><th>mark</th></tr>${marks.map((e) => `<tr data-seq="${e.sequence}"><td>${fmt(tSec(e), 2)}</td><td>${esc((e.attributes || {}).label || (e.attributes || {}).message || "")}</td></tr>`).join("")}</table>` : ""}</div>`;
}

/* ---- Performance/Comparison: mirrors CLI `observatory compare` rows
   and lab/runner.py gates (same metrics, tolerances, verdict rules). ---- */
function compareStats(baseEvs, candEvs) {
  const summ = (evs) => {
    const frames = evs.filter((e) => e.event_type === "frame").map(durMs).filter((x) => x !== null);
    const ticks = evs.filter((e) => e.event_type === "tick").map(durMs).filter((x) => x !== null);
    const heap = evs.filter((e) => e.event_type === "memory.sample")
      .map((e) => e.attributes && e.attributes.heap_used_mb).filter((x) => typeof x === "number");
    const chunks = evs.filter((e) => e.event_type === "worldgen.chunk").length;
    const span = evs.length >= 2 ? Math.max(0.001, (evs[evs.length - 1].ts_ns - evs[0].ts_ns) / 1e9) : null;
    return { frameMedian: percentile(frames, 50), frameP95: percentile(frames, 95),
      frameP99: percentile(frames, 99), frameMax: frames.length ? maximum(frames) : null,
      tickMedian: percentile(ticks, 50), tickP99: percentile(ticks, 99),
      heapMax: heap.length ? maximum(heap) : null,
      chunksPerS: span ? chunks / span : null, frames: frames.length, ticks: ticks.length };
  };
  const b = summ(baseEvs), c = summ(candEvs);
  const pct = (oldV, newV) => (oldV === null || newV === null || oldV === 0) ? null : (newV - oldV) / oldV * 100;
  const rows = [
    { metric: "frame median ms", baseline: b.frameMedian, candidate: c.frameMedian, change: pct(b.frameMedian, c.frameMedian), kind: "measured" },
    { metric: "frame p95 ms", baseline: b.frameP95, candidate: c.frameP95, change: pct(b.frameP95, c.frameP95), kind: "measured" },
    { metric: "frame p99 ms", baseline: b.frameP99, candidate: c.frameP99, change: pct(b.frameP99, c.frameP99), kind: "measured" },
    { metric: "frame max ms", baseline: b.frameMax, candidate: c.frameMax, change: pct(b.frameMax, c.frameMax), kind: "measured" },
    { metric: "tick median ms", baseline: b.tickMedian, candidate: c.tickMedian, change: pct(b.tickMedian, c.tickMedian), kind: "measured" },
    { metric: "tick p99 ms", baseline: b.tickP99, candidate: c.tickP99, change: pct(b.tickP99, c.tickP99), kind: "measured" },
    { metric: "heap max MB", baseline: b.heapMax, candidate: c.heapMax, change: pct(b.heapMax, c.heapMax), kind: "measured" },
    { metric: "chunks/s", baseline: b.chunksPerS, candidate: c.chunksPerS, change: pct(b.chunksPerS, c.chunksPerS), kind: "measured" },
  ];
  rows.forEach((r) => { if (r.baseline === null || r.candidate === null) r.kind = "not measured"; });
  const gates = [
    { metric: "frame median ms", change: rows[0].change, tol: LAB_TOL.frametime_pct, dir: "lower", passed: rows[0].change === null ? null : rows[0].change <= LAB_TOL.frametime_pct },
    { metric: "frame p99 ms", change: rows[2].change, tol: LAB_TOL.frametime_pct, dir: "lower", passed: rows[2].change === null ? null : rows[2].change <= LAB_TOL.frametime_pct },
    { metric: "tick median ms", change: rows[4].change, tol: LAB_TOL.mspt_pct, dir: "lower", passed: rows[4].change === null ? null : rows[4].change <= LAB_TOL.mspt_pct },
    { metric: "heap max MB", change: rows[6].change, tol: LAB_TOL.memory_pct, dir: "lower", passed: rows[6].change === null ? null : rows[6].change <= LAB_TOL.memory_pct },
    { metric: "chunks/s", change: rows[7].change, tol: LAB_TOL.throughput_pct, dir: "higher", passed: rows[7].change === null ? null : rows[7].change >= -LAB_TOL.throughput_pct },
  ];
  const failed = gates.some((g) => g.passed === false);
  const unmeasured = gates.some((g) => g.passed === null);
  const verdict = failed ? "FAIL" : (unmeasured ? "PASS (with unmeasured gates)" : "PASS");
  return { base: b, cand: c, rows, gates, verdict, failed, unmeasured };
}
function renderCompare(s) {
  if (!state.compareEvents) {
    return `<div class="card"><h3>Performance / Comparison</h3><p><b>not measured</b> — no candidate session loaded. Load a second session below to compare it against the current one (baseline), with the same metric deltas and regression gates as <code>observatory compare &lt;base&gt; &lt;cand&gt;</code>.</p>
    <p><label>Compare with session <input type="file" id="comparePicker" accept=".jsonl"></label></p>
    <p class="muted">Gates (lab/runner.py defaults): frametime +${LAB_TOL.frametime_pct}%, MSPT +${LAB_TOL.mspt_pct}%, heap +${LAB_TOL.memory_pct}%, throughput −${LAB_TOL.throughput_pct}%. A gate with no data on either side is <b>not measured</b>, never a pass by default.</p></div>`;
  }
  const cp = compareStats(state.events, state.compareEvents);
  return `<div class="card"><h3>Performance / Comparison — verdict ${cp.verdict}</h3>
    <p>Baseline: ${esc(state.sessionId || "current session")} (${cp.base.frames} frames, ${cp.base.ticks} ticks) · Candidate: ${esc(state.compareId || "comparison session")} (${cp.cand.frames} frames, ${cp.cand.ticks} ticks)</p>
    <p><label>Compare with session <input type="file" id="comparePicker" accept=".jsonl"></label> <button id="clearCompareBtn" type="button">Clear comparison</button></p>
    <p class="muted">Same rules as the CLI: change % is null when either side has no data, and absence of data is never treated as zero. ${cp.failed ? "At least one regression gate failed." : cp.unmeasured ? "No gate failed, but some gates could not be measured." : "All gates passed."}</p></div>
  <div class="card"><h3>Metric deltas</h3>
    <table><tr><th data-sort="metric">metric</th><th>baseline</th><th>candidate</th><th data-sort="change">change %</th><th>kind</th></tr>
    ${cp.rows.map((r) => `<tr><td>${esc(r.metric)}</td><td>${fmt(r.baseline)}</td><td>${fmt(r.candidate)}</td><td>${r.change === null ? "—" : fmt(r.change, 2) + "%"}</td><td>${kindBadge(r.kind)}</td></tr>`).join("")}</table></div>
  <div class="card"><h3>Regression gates (lab/runner.py defaults)</h3>
    <table><tr><th>metric</th><th>change %</th><th>tolerance</th><th>verdict</th></tr>
    ${cp.gates.map((g) => `<tr><td>${esc(g.metric)}</td><td>${g.change === null ? "—" : fmt(g.change, 2) + "%"}</td><td>${g.dir === "higher" ? "≥ −" : "≤ +"}${g.tol}%</td><td>${g.passed === null ? "not measured" : g.passed ? "PASS" : "FAIL"}</td></tr>`).join("")}</table></div>`;
}

/* ---- Benchmark Lab: scenario presets + a loaded lab report artefact. ---- */
function renderLab(s) {
  const rep = state.labReport;
  const presets = `<div class="card"><h3>Scenario presets (${LAB_SCENARIOS.length})</h3>
    <p class="muted">Scenarios are run by the CLI on real sessions — the dashboard never launches Minecraft and never fakes a run. Last verdicts appear only after loading a report artefact below.</p>
    <table><tr><th data-sort="id">scenario</th><th>description</th><th>run command</th></tr>
    ${LAB_SCENARIOS.map((sc) => `<tr><td>${sc.id}</td><td>${esc(sc.desc)}</td><td><code>observatory benchmark run --scenario scenarios/${sc.id}.json --baseline &lt;a&gt; --candidate &lt;b&gt; --out report.json</code></td></tr>`).join("")}</table></div>`;
  const loader = `<div class="card"><h3>Lab report artefact</h3>
    <p><label>Load a benchmark report (JSON) <input type="file" id="labReportPicker" accept=".json"></label>
    ${rep ? `<button id="clearLabReportBtn" type="button">Clear report</button>` : ""}</p>
    ${rep ? "" : `<p><b>not measured</b> — no lab report loaded. Produce one with <code>observatory benchmark run --scenario scenarios/B03.json --baseline &lt;a&gt; --candidate &lt;b&gt; --out report.json</code> (exit 0 = PASS, 3 = FAIL), then load <code>report.json</code> here.</p>`}</div>`;
  if (!rep) return presets + loader;
  const gates = Array.isArray(rep.gates) ? rep.gates : [];
  const invs = Array.isArray(rep.invariants) ? rep.invariants : [];
  return presets + loader + `<div class="card"><h3>Report — ${esc(rep.scenario_id || "?")} · overall ${esc(rep.overall || "unknown")}</h3>
    <p>${esc(rep.scenario || "")} · seed ${rep.seed ?? "—"} · warmup ${rep.warmup_s ?? "—"} s · duration ${rep.duration_s ?? "—"} s · repetitions ${rep.repetitions ?? "—"} · file ${esc(state.labReportName || "")}</p>
    <h4>Gates</h4>
    ${gates.length ? `<table><tr><th>metric</th><th>baseline</th><th>candidate</th><th>change %</th><th>tolerance / limit</th><th>verdict</th></tr>
    ${gates.map((g) => `<tr><td>${esc(g.metric)}</td><td>${fmt(g.baseline)}</td><td>${fmt(g.candidate)}</td><td>${g.change_pct === null || g.change_pct === undefined ? "—" : fmt(g.change_pct, 2) + "%"}</td><td>${g.limit !== null && g.limit !== undefined ? "limit " + g.limit : "tol " + (g.tolerance_pct ?? "—") + "%"}</td><td>${g.passed === null ? "not measured" : g.passed ? "PASS" : "FAIL"}</td></tr>`).join("")}</table>` : "<p><b>not measured</b> — report has no gates.</p>"}
    <h4>Invariants</h4>
    ${invs.length ? `<table><tr><th>invariant</th><th>verdict</th><th>detail</th></tr>
    ${invs.map((i) => `<tr><td>${esc(i.invariant)}</td><td>${i.passed === null ? "not measured" : i.passed ? "PASS" : "FAIL"}</td><td>${esc(i.detail || "")}</td></tr>`).join("")}</table>` : "<p><b>not measured</b> — report has no invariants.</p>"}
    <p class="muted">${esc((rep.honesty && rep.honesty.gpu) || "GPU/FPS claims require a real client on real hardware — headless runs cannot validate them.")}</p></div>`;
}

/* ---- Bisect: a loaded ddmin plan (+ optional run log) artefact. ---- */
function bisectMinimalSet(runs) {
  const fails = runs.filter((r) => r.outcome === "FAIL");
  const passes = runs.filter((r) => r.outcome === "PASS").length;
  const invalid = runs.filter((r) => r.outcome === "INVALID").length;
  if (!fails.length) return { minimal: null, status: "no FAIL recorded", fails: 0, passes, invalid };
  const smallest = fails.reduce((a, b) => (b.mods || []).length < (a.mods || []).length ? b : a);
  return { minimal: [...(smallest.mods || [])].sort(), status: "candidate minimal set (confirm with add-back control)",
    fails: fails.length, passes, invalid,
    note: "confirm by re-adding each removed mod: failure must return when the culprit is reintroduced" };
}
function renderBisect(s) {
  const plan = state.bisectPlan, runs = state.bisectRuns;
  const loader = `<div class="card"><h3>Bisect artefacts</h3>
    <p><label>Load a bisect plan (JSON) <input type="file" id="bisectPlanPicker" accept=".json"></label>
    <label>Load a run log (JSONL) <input type="file" id="bisectRunsPicker" accept=".jsonl"></label>
    ${plan || runs ? `<button id="clearBisectBtn" type="button">Clear artefacts</button>` : ""}</p>
    ${!plan && !runs ? `<p><b>not measured</b> — no bisect artefact loaded. Produce a plan with <code>observatory bisect plan --manifest scenarios/mods-manifest-example.json --out plan.json</code> (read-only, never launches Minecraft), run the steps in an isolated cloned instance, record one JSON object per line (<code>{"step": N, "mods": [...], "outcome": "PASS|FAIL|INVALID|INCONCLUSIVE|TIMEOUT"}</code>), then load both files here.</p>` : ""}</div>`;
  if (!plan && !runs) {
    return `<div class="card"><h3>Bisect — dependency-aware ddmin</h3>
    <p class="muted">Protected mods (Forge, Minecraft, observatory, test harness) are never candidates. A launch that fails because of a missing dependency is INVALID, not a reproduction. Binary search assumes a monotonic single culprit; use interaction/pair tests when ddmin stalls.</p></div>` + loader;
  }
  let planHtml = "";
  if (plan) {
    const steps = Array.isArray(plan.steps) ? plan.steps : [];
    planHtml = `<div class="card"><h3>Bisect plan — ${plan.candidate_count ?? (plan.candidates || []).length} candidates · file ${esc(state.bisectPlanName || "")}</h3>
    <p>Protected present: ${esc((plan.protected_present || []).join(", ") || "none")} · dependency closure of candidates: ${(plan.dependency_closure_of_candidates || []).length} mods</p>
    ${plan.oracle ? `<p>Oracle: ${esc(plan.oracle)}</p>` : ""}
    ${(plan.warnings || []).length ? `<p class="crit">Warnings: ${esc(plan.warnings.join("; "))}</p>` : ""}
    ${(plan.missing_dependencies || []).length ? `<p class="crit">Missing mandatory dependencies: ${esc(plan.missing_dependencies.map((m) => `${m.mod} → ${m.missing_dependency}`).join("; "))} — launches missing them are INVALID, not FAIL.</p>` : ""}
    ${(plan.dependency_cycles || []).length ? `<p class="crit">Dependency cycles: ${esc(plan.dependency_cycles.map((c) => c.join(" → ")).join("; " ))} — ddmin treats each cycle as one unit.</p>` : ""}
    <h4>Plan steps (ddmin, first round)</h4>
    ${steps.length ? `<table><tr><th>step</th><th>kind</th><th>mods</th><th>note</th></tr>
    ${steps.map((st) => `<tr><td>${st.step}</td><td>${esc(st.kind)}</td><td>${esc((st.mods || []).join(", "))}</td><td>${esc(st.note || "")}</td></tr>`).join("")}</table>` : "<p><b>not measured</b> — plan has no steps.</p>"}
    <p class="muted">Candidates: ${esc((plan.candidates || []).join(", "))}</p></div>`;
  }
  let runsHtml = "";
  if (runs) {
    const mfs = bisectMinimalSet(runs);
    runsHtml = `<div class="card"><h3>Run log — ${runs.length} runs · ${mfs.fails} FAIL · ${mfs.passes} PASS · ${mfs.invalid} INVALID · file ${esc(state.bisectRunsName || "")}</h3>
    <p>Minimal failing set: <b>${mfs.minimal ? esc(mfs.minimal.join(", ")) : "none"}</b> — ${esc(mfs.status)}</p>
    ${mfs.note ? `<p class="muted">${esc(mfs.note)}</p>` : ""}
    <table><tr><th>step</th><th>mods</th><th>outcome</th><th>evidence</th></tr>
    ${runs.map((r) => `<tr><td>${r.step ?? "—"}</td><td>${esc((r.mods || []).join(", "))}</td><td>${esc(r.outcome || "")}</td><td>${esc(r.evidence || "")}</td></tr>`).join("")}</table></div>`;
  }
  return loader + planHtml + runsHtml;
}

/* ---- Settings: profiles, thresholds, retention, export privacy, API. ---- */
function renderSettings(s) {
  const tokenSet = (() => { try { return !!sessionStorage.getItem("obs_token"); } catch { return false; } })();
  const thresholds = [
    ["frame budget", "33.33 ms", "frames above it are jank; above 50 ms is a spike"],
    ["slow tick", "> 50 ms", "server/client tick"],
    ["network spam", "> 100 packets/s (play phase)", "login handshake is a separate window"],
    ["log spam", "> 10 lines/min per fingerprint", "deduplicated, redacted"],
    ["post-GC live-set slope", "> 5.0 MB/min", "comparable post-GC samples after warmup"],
    ["GL orphans", "> 0", "live resources after a lifecycle event, never deleted"],
    ["deadlock", "observed wait cycle only", "idle workers are never a cycle"],
  ];
  return `<div class="card"><h3>Settings — dashboard-local only</h3>
    <p class="muted">These settings control this dashboard (what it shows and exports). The mod's own collectors are configured in the Forge config files (<code>examples/forge-config/</code>); changing a profile here does not change what the mod records.</p></div>
  <div class="card"><h3>Collection profile</h3>
    <p><label>Profile <select id="settingsProfileSel">${PROFILES.map((p) => `<option value="${p.id}"${state.settingsProfile === p.id ? " selected" : ""}>${p.id}</option>`).join("")}</select></label></p>
    <table><tr><th>profile</th><th>collects by default</th><th>overhead target</th></tr>
    ${PROFILES.map((p) => `<tr${state.settingsProfile === p.id ? " class='selected'" : ""}><td>${p.id}</td><td>${esc(p.collects)}</td><td>${esc(p.overhead)}</td></tr>`).join("")}</table>
    <p class="muted">Overhead targets are project goals, not measured results — they must be measured by scenario B18 (Off vs Passive/Standard/Investigation on an identical workload) on the target machine.</p></div>
  <div class="card"><h3>Thresholds &amp; budgets (read-only here — set in scenario manifests and CLI flags)</h3>
    <table><tr><th>rule</th><th>threshold</th><th>note</th></tr>
    ${thresholds.map(([r, t, n]) => `<tr><td>${esc(r)}</td><td>${esc(t)}</td><td>${esc(n)}</td></tr>`).join("")}</table></div>
  <div class="card"><h3>Data retention &amp; export privacy</h3>
    <p><label>Keep session data for <input type="number" id="settingsRetention" value="${state.settingsRetentionDays}" min="1" max="365" step="1"> days (dashboard-local; the loopback API serves files from its sessions dir)</label></p>
    <p><label><input type="checkbox" id="settingsRedact"${state.settingsRedact ? " checked" : ""}> Redact tokens, IPs and emails in exported bundles (incident downloads, selection export)</label></p>
    <p class="muted">Suggested budgets (prompt §6): 32–64 MiB passive buffers, 128–256 MiB investigation; 2 GiB rotating for light traces, dumps separate with quota and opt-in. The dashboard never uploads anything — all exports are local downloads.</p></div>
  <div class="card"><h3>Local API auth</h3>
    <p>API token: <b>${tokenSet ? "configured (value never shown)" : "not configured"}</b></p>
    ${tokenSet ? `<p><button id="settingsClearToken" type="button">Clear stored token</button></p>` : `<p class="muted">The token is stored in session storage by the API login flow and is never displayed or logged. Start the API with <code>python3 dashboard/api_server.py</code> (loopback only).</p>`}</div>
  <div class="card"><h3>Reset</h3>
    <p><button id="settingsReset" type="button">Reset dashboard settings to defaults</button> <span class="muted">Resets only this dashboard's own settings (profile, retention, redaction) — never the mod config or any session data.</span></p></div>`;
}

/* ---- M4: worldgen + entities (computed from the loaded session) ---- */

function wgAttrs(e) { return (e.attributes && typeof e.attributes === "object") ? e.attributes : {}; }

function wgStats(evs) {
  const chunks = new Map();
  const stages = {}, features = {}, structures = {}, lod = {};
  const queue = [], tickets = [];
  const taskSeen = {};
  const dims = new Set();
  evs.forEach((e) => {
    const a = wgAttrs(e);
    if (e.event_type === "worldgen.chunk" && Array.isArray(a.chunk)) {
      chunks.set(`${a.dimension || "unknown"}|${a.chunk[0]},${a.chunk[1]}`, a);
      if (a.dimension) dims.add(a.dimension);
    } else if (e.event_type === "worldgen.stage" && typeof a.duration_ms === "number") {
      (stages[a.stage || "unknown"] = stages[a.stage || "unknown"] || []).push(a.duration_ms);
    } else if (e.event_type === "worldgen.feature") {
      const f = features[a.feature || "unknown"] || (features[a.feature || "unknown"] = { count: 0, durs: [], biomes: new Set() });
      f.count++;
      if (typeof a.duration_ms === "number") f.durs.push(a.duration_ms);
      if (a.biome) f.biomes.add(a.biome);
    } else if (e.event_type === "worldgen.structure") {
      const st = structures[a.structure || "unknown"] || (structures[a.structure || "unknown"] = { count: 0, durs: [] });
      st.count++;
      if (typeof a.duration_ms === "number") st.durs.push(a.duration_ms);
    } else if (e.event_type === "worldgen.queue") queue.push(a);
    else if (e.event_type === "worldgen.ticket") tickets.push(a);
    else if (e.event_type === "lod.step") {
      const s = lod[a.step || "unknown"] || (lod[a.step || "unknown"] = { count: 0, durs: [], waits: [], flows: new Set() });
      s.count++;
      if (typeof a.duration_ms === "number") s.durs.push(a.duration_ms);
      if (typeof a.wait_ms === "number") s.waits.push(a.wait_ms);
      if (a.flow_id) s.flows.add(a.flow_id);
    } else if (e.event_type === "task" && a.status === "executed" && a.task_id) {
      const k = `${a.task_id}|${a.stage}|${JSON.stringify(a.chunk)}`;
      taskSeen[k] = (taskSeen[k] || 0) + 1;
    }
  });
  const duplicates = Object.entries(taskSeen).filter(([, n]) => n > 1).map(([k, n]) => ({ key: k, executions: n }));
  const suspects = tickets.filter((t) => t.status === "active" && t.type !== "spawn" && t.type !== "forceload" && typeof t.age_s === "number" && t.age_s > 120);
  return { chunks, stages, features, structures, lod, queue, tickets, duplicates, suspects, dims };
}

function heatmapCanvas(tiles, title) {
  const c = document.createElement("canvas");
  c.width = 900; c.height = 220; c.style.height = "220px";
  const ctx = c.getContext("2d");
  ctx.fillStyle = "#888"; ctx.font = "12px monospace";
  if (!tiles.length) { ctx.fillText("No tile data in range", 10, 20); return c; }
  const xs = tiles.map((t) => t.tx), zs = tiles.map((t) => t.tz);
  const x0 = minimum(xs), x1 = maximum(xs), z0 = minimum(zs), z1 = maximum(zs);
  const cols = Math.max(1, x1 - x0 + 1), rows = Math.max(1, z1 - z0 + 1);
  const cw = 900 / cols, ch = 220 / rows;
  const max = maximum(tiles.map((t) => t.total));
  tiles.forEach((t) => {
    const r = max ? t.total / max : 0;
    ctx.fillStyle = r > 0.66 ? "#b23a2e" : r > 0.33 ? "#b58900" : "#2c6e3f";
    ctx.fillRect((t.tx - x0) * cw + 1, (t.tz - z0) * ch + 1, cw - 2, ch - 2);
    ctx.fillStyle = "#fff";
    ctx.fillText(`${fmt(t.total, 0)} ms`, (t.tx - x0) * cw + 4, (t.tz - z0) * ch + 14);
  });
  ctx.fillStyle = "#888";
  ctx.fillText(`${title} — tile = ${state.wgTile} chunks/side · colour by total ms (green < 33% of max, amber < 66%, red above)`, 10, 12);
  return c;
}

function renderWorldgen(s) {
  const evs = s.evs.filter((e) => e.event_type.startsWith("worldgen.") || e.event_type === "lod.step" || e.event_type === "task");
  const w = wgStats(s.evs);
  if (!evs.length) {
    return `<div class="card"><h3>Worldgen</h3><p><b>not measured</b> — this session has no <code>worldgen.*</code> or <code>lod.step</code> events. Absence of data is not zero. Load a session recorded with the observatory mod, or the synthetic example <code>examples/session-synthetic-worldgen.jsonl</code>.</p></div>`;
  }
  const span = state.rangeTo > state.rangeFrom ? state.rangeTo - state.rangeFrom : null;
  const dimOpts = [...w.dims].map((d) => `<option value="${esc(d)}"${state.wgDim === d ? " selected" : ""}>${esc(d)}</option>`).join("");
  const stageOpts = Object.keys(w.stages).sort().map((st) => `<option value="${esc(st)}"${state.wgStage === st ? " selected" : ""}>${esc(st)}</option>`).join("");
  const dimF = state.wgDim, stgF = state.wgStage;
  const chunkRows = [...w.chunks.values()].filter((a) => (!dimF || (a.dimension || "unknown") === dimF));
  const tiles = {};
  chunkRows.forEach((a) => {
    const k = `${Math.floor(a.chunk[0] / state.wgTile)},${Math.floor(a.chunk[1] / state.wgTile)}`;
    const t = tiles[k] || (tiles[k] = { tx: Math.floor(a.chunk[0] / state.wgTile), tz: Math.floor(a.chunk[1] / state.wgTile), total: 0, chunks: 0 });
    t.total += a.duration_ms || 0; t.chunks++;
  });
  const stageRows = Object.entries(w.stages)
    .filter(([st]) => !stgF || st === stgF)
    .map(([st, vals]) => ({ stage: st, count: vals.length, p50: percentile(vals, 50), p95: percentile(vals, 95), p99: percentile(vals, 99), max: maximum(vals), total: vals.reduce((a, b) => a + b, 0) }))
    .sort((a, b) => b.total - a.total);
  const featRows = Object.entries(w.features)
    .map(([f, v]) => ({ feature: f, count: v.count, p95: percentile(v.durs, 95), max: v.durs.length ? maximum(v.durs) : null, total: v.durs.reduce((a, b) => a + b, 0), biomes: [...v.biomes].join(", ") }))
    .sort((a, b) => b.total - a.total);
  const structRows = Object.entries(w.structures)
    .map(([st, v]) => ({ structure: st, count: v.count, p95: percentile(v.durs, 95), max: v.durs.length ? maximum(v.durs) : null }))
    .sort((a, b) => b.count - a.count);
  const lodRows = Object.entries(w.lod).map(([step, v]) => ({ step, count: v.count, flows: v.flows.size, p95: percentile(v.durs, 95), waitP95: percentile(v.waits, 95) }));
  const qDepths = w.queue.map((q) => q.queue_depth).filter((x) => typeof x === "number");
  const qWaits = w.queue.map((q) => q.wait_ms).filter((x) => typeof x === "number");
  return `<div class="card"><h3>Worldgen — ${w.chunks.size} chunks · ${span ? fmt(w.chunks.size / span, 2) + " chunks/s" : "span unknown"} · ${evs.length} worldgen/LOD events</h3>
    <p><label>Dimension <select id="wgDimSel"><option value="">all</option>${dimOpts}</select></label>
    <label>Stage <select id="wgStageSel"><option value="">all</option>${stageOpts}</select></label>
    <label>Heatmap tile (chunks) <select id="wgTileSel">${[1, 2, 4, 8].map((t) => `<option value="${t}"${state.wgTile === t ? " selected" : ""}>${t}</option>`).join("")}</select></label>
    <span class="muted">Filters apply to the heatmap and stage table below.</span></p></div>
  <div class="card"><h3>Chunk heatmap (cost per tile)</h3><div id="wgHeat"></div></div>
  <div class="card"><h3>Stage waterfall — latency per ChunkStatus stage</h3>
    <table><tr><th>stage</th><th>chunks</th><th>total ms</th><th>p50 ms</th><th>p95 ms</th><th>p99 ms</th><th>max ms</th></tr>
    ${stageRows.map((r) => `<tr><td>${esc(r.stage)}</td><td>${r.count}</td><td>${fmt(r.total)}</td><td>${fmt(r.p50)}</td><td>${fmt(r.p95)}</td><td>${fmt(r.p99)}</td><td>${fmt(r.max)}</td></tr>`).join("")}</table></div>
  <div class="card"><h3>Features / structures ranking (click a header to sort by total)</h3>
    <table><tr><th data-sort="feature">feature</th><th data-sort="count">placements</th><th data-sort="total_ms">total ms</th><th>p95 ms</th><th>max ms</th><th>biomes</th></tr>
    ${featRows.map((r) => `<tr><td>${esc(r.feature)}</td><td>${r.count}</td><td>${fmt(r.total)}</td><td>${fmt(r.p95)}</td><td>${fmt(r.max)}</td><td>${esc(r.biomes)}</td></tr>`).join("")}</table>
    ${structRows.length ? `<table><tr><th>structure</th><th>placements</th><th>p95 ms</th><th>max ms</th></tr>${structRows.map((r) => `<tr><td>${esc(r.structure)}</td><td>${r.count}</td><td>${fmt(r.p95)}</td><td>${fmt(r.max)}</td></tr>`).join("")}</table>` : "<p class='muted'>No structure events in range.</p>"}</div>
  <div class="card"><h3>Queue / tickets / duplicates</h3>
    <p>Queue samples: ${w.queue.length} · max depth ${qDepths.length ? maximum(qDepths) : "—"} · wait p95 ${fmt(percentile(qWaits, 95))} ms · active workers ${w.queue.length ? (w.queue[w.queue.length - 1].active_workers ?? "—") : "—"}/${w.queue.length ? (w.queue[w.queue.length - 1].max_workers ?? "—") : "—"}</p>
    <p>Tickets: ${w.tickets.length} total · leak suspects (active, non-spawn/forceload, age &gt; 120 s): <b>${w.suspects.length}</b>${w.suspects.length ? " — " + w.suspects.map((t) => esc(`${t.ticket_id} (${t.owner}, ${t.age_s}s, chunk ${JSON.stringify(t.chunk)})`)).join("; ") : ""}</p>
    <p>Duplicate work: ${w.duplicates.length ? w.duplicates.map((d) => esc(`${d.key} x${d.executions}`)).join("; ") : "none detected (coalesced/cancelled requests are not counted)"}</p></div>
  <div class="card"><h3>LOD pipeline (Distant Horizons et al. — per step, flow-linked)</h3>
    ${lodRows.length ? `<table><tr><th>step</th><th>steps</th><th>flows</th><th>duration p95 ms</th><th>wait p95 ms</th></tr>${lodRows.map((r) => `<tr><td>${esc(r.step)}</td><td>${r.count}</td><td>${r.flows}</td><td>${fmt(r.p95)}</td><td>${fmt(r.waitP95)}</td></tr>`).join("")}</table>` : "<p><b>not measured</b> — no <code>lod.step</code> events in this session (no DH/LOD pipeline active or no adapter).</p>"}</div>`;
}

function entStats(evs) {
  const ticksByDim = {};
  const rank = (type) => {
    const g = {};
    evs.forEach((e) => {
      if (e.event_type !== type) return;
      const a = wgAttrs(e);
      const rid = a.registry_id || a.entity_type || "unknown";
      const r = g[rid] || (g[rid] = { registry_id: rid, count: 0, total_ms: 0, perMax: null, ai_ms: 0, path_ms: 0, mod_id: a.mod_id, dimension: a.dimension });
      r.count += typeof a.count === "number" ? a.count : 1;
      if (typeof a.total_ms === "number") r.total_ms += a.total_ms;
      if (typeof a.per_instance_ms === "number") r.perMax = r.perMax === null ? a.per_instance_ms : Math.max(r.perMax, a.per_instance_ms);
      if (typeof a.ai_ms === "number") r.ai_ms += a.ai_ms;
      if (typeof a.pathfinding_ms === "number") r.path_ms += a.pathfinding_ms;
    });
    return Object.values(g).sort((a, b) => b.total_ms - a.total_ms);
  };
  evs.forEach((e) => {
    if (e.event_type === "tick" && typeof durMs(e) === "number") {
      const d = wgAttrs(e).dimension || "unknown";
      (ticksByDim[d] = ticksByDim[d] || []).push(durMs(e));
    }
  });
  return { ticksByDim, entities: rank("entity.sample"), blockEntities: rank("blockentity.sample") };
}

function renderEntities(s) {
  const evs = s.evs;
  const t = entStats(evs);
  const hasEnt = t.entities.length || t.blockEntities.length;
  const hasTicks = Object.keys(t.ticksByDim).length > 0;
  if (!hasEnt && !hasTicks) {
    return `<div class="card"><h3>Entities / Ticks</h3><p><b>not measured</b> — this session has no tick-dimension or <code>entity.sample</code> / <code>blockentity.sample</code> events. Load a session with entity tracking, or the synthetic example <code>examples/session-synthetic-worldgen.jsonl</code>.</p></div>`;
  }
  const dimRows = Object.entries(t.ticksByDim).map(([dim, vals]) => {
    const mean = vals.reduce((a, b) => a + b, 0) / vals.length;
    return { dim, count: vals.length, mean, p50: percentile(vals, 50), p95: percentile(vals, 95), p99: percentile(vals, 99), max: maximum(vals), tps: Math.min(20, 1000 / mean) };
  });
  const rowHtml = (r, isBlock) => `<tr><td>${esc(r.registry_id)}</td><td>${esc(r.mod_id || "")}</td><td>${r.count}</td><td>${fmt(r.total_ms)}</td><td>${fmt(r.perMax)}</td><td>${fmt(r.ai_ms)}</td><td>${fmt(r.path_ms)}</td><td>${r.total_ms >= 40 || (r.perMax !== null && r.perMax >= 10) ? (r.count > 10 && (r.perMax || 0) < 10 ? "aggregate-hot" : "per-instance-hot") : "—"}</td></tr>`;
  return `<div class="card"><h3>Entities / Ticks — per-dimension MSPT &amp; TPS</h3>
    <table><tr><th>dimension</th><th>ticks</th><th>mean ms</th><th>p50 ms</th><th>p95 ms</th><th>p99 ms</th><th>max ms</th><th>TPS</th></tr>
    ${dimRows.map((r) => `<tr><td>${esc(r.dim)}</td><td>${r.count}</td><td>${fmt(r.mean)}</td><td>${fmt(r.p50)}</td><td>${fmt(r.p95)}</td><td>${fmt(r.p99)}</td><td>${fmt(r.max)}</td><td>${fmt(r.tps, 1)}</td></tr>`).join("") || "<tr><td colspan='8'>No tick events with a dimension in range — tick aggregates are in Overview.</td></tr>"}</table></div>
  <div class="card"><h3>Entity rankings — total vs per-instance (click a header to sort)</h3>
    <p class="muted">Aggregate-hot = many cheap instances; per-instance-hot = few expensive ones. Do not blame a type on total alone.</p>
    <table><tr><th data-sort="registry_id">registry id</th><th>mod</th><th data-sort="count">instances</th><th data-sort="total_ms">total ms</th><th data-sort="per_instance_ms">per-instance max ms</th><th>AI ms</th><th>pathfinding ms</th><th>verdict</th></tr>
    ${t.entities.map((r) => rowHtml(r, false)).join("") || "<tr><td colspan='8'>No entity samples in range — <b>not measured</b>.</td></tr>"}</table></div>
  <div class="card"><h3>Block entity rankings</h3>
    <table><tr><th>registry id</th><th>mod</th><th>instances</th><th>total ms</th><th>per-instance max ms</th><th>AI ms</th><th>pathfinding ms</th><th>verdict</th></tr>
    ${t.blockEntities.map((r) => rowHtml(r, true)).join("") || "<tr><td colspan='8'>No block-entity samples in range — <b>not measured</b>.</td></tr>"}</table></div>
  <div class="card"><h3>Position heatmap (entity/block-entity cost per tile)</h3><div id="entHeat"></div>
    <p class="muted">AI total ${fmt(t.entities.reduce((a, r) => a + r.ai_ms, 0))} ms · pathfinding total ${fmt(t.entities.reduce((a, r) => a + r.path_ms, 0))} ms (sampled events only).</p></div>`;
}

function renderPartial(page) {
  return `<div class="notice"><h3>${esc(page)} — not implemented in this slice</h3>
  <p>This page is part of the full dashboard spec (§5.3) but has no real data source in this slice, so it shows an honest empty state instead of fake data. No page in the current nav reaches this fallback — if you see it, the page name is unknown.</p></div>`;
}

function renderPageHeader() {
  const hdr = $("pageHeader");
  if (!hdr) return;
  const meta = PAGE_META[state.page] || { icon: "📄", label: state.page, tip: "" };
  hdr.innerHTML = `<h1><span>${meta.icon}</span> ${esc(meta.label)}</h1>` +
    (meta.tip ? `<p class="page-desc">${esc(meta.tip)}</p>` : "");
  const badge = $("recBadge");
  if (badge) {
    if (!state.events.length) {
      badge.textContent = "Offline";
      badge.className = "badge";
    } else if (state.synthetic) {
      badge.textContent = "Sintético";
      badge.className = "badge kind-sampled";
    } else {
      badge.textContent = "Sessão Real";
      badge.className = "badge kind-measured";
    }
  }
}

function render() {
  const s = stats();
  renderKpis(s);
  renderPageHeader();
  const page = $("page");
  let html = "";
  if (state.page === "Overview") html = renderOverview(s);
  else if (state.page === "Frame Inspector") html = renderFrames(s);
  else if (state.page === "Timeline") html = renderTimeline(s);
  else if (state.page === "CPU/Threads") html = renderCpu(s);
  else if (state.page === "Mods") html = renderMods(s);
  else if (state.page === "Memory") html = renderMemory(s);
  else if (state.page === "Worldgen") html = renderWorldgen(s);
  else if (state.page === "Entities/Ticks") html = renderEntities(s);
  else if (state.page === "GPU/Render") html = renderGpu(s);
  else if (state.page === "Startup") html = renderStartup(s);
  else if (state.page === "Network/I/O") html = renderNetwork(s);
  else if (state.page === "Mixins/Events") html = renderMixins(s);
  else if (state.page === "Incidents") html = renderIncidents(s);
  else if (state.page === "Benchmark Lab") html = renderLab(s);
  else if (state.page === "Performance/Comparison") html = renderCompare(s);
  else if (state.page === "Bisect") html = renderBisect(s);
  else if (state.page === "Settings") html = renderSettings(s);
  else html = renderPartial(state.page);
  page.innerHTML = html;
  if (state.page === "Frame Inspector") {
    const chart = frameChart(s.frames);
    const first = page.querySelector(".card");
    if (first) first.appendChild(chart);
  }
  if (state.page === "Worldgen") {
    const host = page.querySelector("#wgHeat");
    if (host) {
      const w = wgStats(s.evs);
      const tiles = {};
      [...w.chunks.values()].filter((a) => (!state.wgDim || (a.dimension || "unknown") === state.wgDim)).forEach((a) => {
        const k = `${Math.floor(a.chunk[0] / state.wgTile)},${Math.floor(a.chunk[1] / state.wgTile)}`;
        const t = tiles[k] || (tiles[k] = { tx: Math.floor(a.chunk[0] / state.wgTile), tz: Math.floor(a.chunk[1] / state.wgTile), total: 0, chunks: 0 });
        t.total += a.duration_ms || 0; t.chunks++;
      });
      host.appendChild(heatmapCanvas(Object.values(tiles), "Chunk generation cost"));
    }
    const dimSel = page.querySelector("#wgDimSel");
    if (dimSel) dimSel.addEventListener("change", () => { state.wgDim = dimSel.value; render(); });
    const stgSel = page.querySelector("#wgStageSel");
    if (stgSel) stgSel.addEventListener("change", () => { state.wgStage = stgSel.value; render(); });
    const tileSel = page.querySelector("#wgTileSel");
    if (tileSel) tileSel.addEventListener("change", () => { state.wgTile = Number(tileSel.value) || 2; render(); });
  }
  if (state.page === "Memory") {
    const m = memStats(s.evs);
    const host = page.querySelector("#memChart");
    if (host) host.appendChild(lineChart([
      { label: "heap", points: m.heap },
      { label: "RSS", points: m.rss },
      { label: "native", points: m.native },
      { label: "VRAM", points: m.vram },
    ], { unit: "MB", markers: m.gcEvents.map((e) => ({ t: tSec(e) })) }));
    const pg = page.querySelector("#postGcChart");
    if (pg) pg.appendChild(lineChart([
      { label: "post-GC live set", points: m.afterGc },
    ], { unit: "MB" }));
  }
  if (state.page === "GPU/Render") {
    const g = gpuStats(s.evs);
    const host = page.querySelector("#gpuChart");
    if (host) {
      const cpuPts = s.evs.filter((e) => e.event_type === "render.phase").map((e) => [tSec(e), durMs(e)]).filter((p) => p[1] !== null);
      const gpuPts = g.queries.filter((q) => q.dur !== null).map((q) => [q.t, q.dur]);
      host.appendChild(lineChart([
        { label: "CPU submit (render.phase)", points: cpuPts, color: "#5b8dd9" },
        { label: "GPU duration (timer query)", points: gpuPts, color: "#b58900" },
      ], { unit: "ms" }));
    }
  }
  if (state.page === "Entities/Ticks") {
    const host = page.querySelector("#entHeat");
    if (host) {
      const tiles = {};
      s.evs.forEach((e) => {
        if (e.event_type !== "entity.sample" && e.event_type !== "blockentity.sample") return;
        const a = wgAttrs(e);
        let ch = Array.isArray(a.chunk) ? a.chunk : null;
        if (!ch && Array.isArray(a.position)) ch = [Math.floor(a.position[0] / 16), Math.floor(a.position[2] / 16)];
        if (!ch) return;
        const k = `${Math.floor(ch[0] / state.wgTile)},${Math.floor(ch[1] / state.wgTile)}`;
        const t = tiles[k] || (tiles[k] = { tx: Math.floor(ch[0] / state.wgTile), tz: Math.floor(ch[1] / state.wgTile), total: 0, chunks: 0 });
        t.total += a.total_ms || 0; t.chunks++;
      });
      host.appendChild(heatmapCanvas(Object.values(tiles), "Entity cost"));
    }
  }
  if (state.page === "Timeline") {
    const w = timelineWindow();
    const host = page.querySelector("#tlChart");
    if (host) {
      const cv = timelineCanvas(state.events, w.from, w.to);
      host.appendChild(cv);
      cv.addEventListener("click", (ev) => {
        const rect = cv.getBoundingClientRect ? cv.getBoundingClientRect() : { left: 0, width: 900 };
        const frac = rect.width ? (ev.clientX - rect.left) / rect.width : 0.5;
        const centre = w.from + frac * (w.to - w.from);
        const half = (w.to - w.from) / 2;
        state.tlFrom = Math.max(0, centre - half);
        state.tlTo = Math.min(w.span, centre + half);
        render();
      });
    }
    const zoom = (factor) => {
      const mid = (w.from + w.to) / 2, half = Math.max(0.5, (w.to - w.from) / 2 * factor);
      state.tlFrom = Math.max(0, mid - half);
      state.tlTo = Math.min(w.span, mid + half);
      render();
    };
    const zi = page.querySelector("#tlZoomIn");
    if (zi) zi.addEventListener("click", () => zoom(0.5));
    const zo = page.querySelector("#tlZoomOut");
    if (zo) zo.addEventListener("click", () => zoom(2));
    const zr = page.querySelector("#tlReset");
    if (zr) zr.addEventListener("click", () => { state.tlFrom = null; state.tlTo = null; render(); });
    const za = page.querySelector("#tlApply");
    if (za) za.addEventListener("click", () => {
      state.rangeFrom = Math.floor(w.from); state.rangeTo = Math.ceil(w.to);
      $("rangeFrom").value = state.rangeFrom; $("rangeTo").value = state.rangeTo;
      render();
    });
  }
  if (state.page === "CPU/Threads") {
    const th = page.querySelector("#cpuThreadSel");
    if (th) th.addEventListener("change", () => { state.cpuThread = th.value; state.cpuZoom = null; render(); });
    const vw = page.querySelector("#cpuViewSel");
    if (vw) vw.addEventListener("change", () => { state.cpuView = vw.value; render(); });
    const zr = page.querySelector("#cpuZoomReset");
    if (zr) zr.addEventListener("click", () => { state.cpuZoom = null; render(); });
    page.querySelectorAll("[data-flame-path]").forEach((g) => {
      g.addEventListener("click", () => { state.cpuZoom = g.dataset.flamePath; render(); });
    });
    page.querySelectorAll("[data-zoom-path]").forEach((b) => {
      b.addEventListener("click", () => { state.cpuZoom = b.dataset.zoomPath; render(); });
    });
  }
  const loadCompareFile = async (ev) => {
    const f = ev.target.files[0];
    if (!f) return;
    const evs = [];
    (await f.text()).split("\n").forEach((line) => {
      if (!line.trim()) return;
      try { evs.push(JSON.parse(line)); } catch { /* ignored, counted by CLI */ }
    });
    state.compareEvents = evs;
    state.compareId = f.name;
    render();
  };
  if (state.page === "Startup" || state.page === "Performance/Comparison") {
    const cp = page.querySelector("#comparePicker");
    if (cp) cp.addEventListener("change", loadCompareFile);
    const cc = page.querySelector("#clearCompareBtn");
    if (cc) cc.addEventListener("click", () => { state.compareEvents = null; state.compareId = null; render(); });
  }
  if (state.page === "Benchmark Lab") {
    const lp = page.querySelector("#labReportPicker");
    if (lp) lp.addEventListener("change", async (ev) => {
      const f = ev.target.files[0];
      if (!f) return;
      try { state.labReport = JSON.parse(await f.text()); state.labReportName = f.name; }
      catch { alert("Not a valid benchmark report JSON."); state.labReport = null; }
      render();
    });
    const cl = page.querySelector("#clearLabReportBtn");
    if (cl) cl.addEventListener("click", () => { state.labReport = null; state.labReportName = null; render(); });
  }
  if (state.page === "Bisect") {
    const pp = page.querySelector("#bisectPlanPicker");
    if (pp) pp.addEventListener("change", async (ev) => {
      const f = ev.target.files[0];
      if (!f) return;
      try { state.bisectPlan = JSON.parse(await f.text()); state.bisectPlanName = f.name; }
      catch { alert("Not a valid bisect plan JSON."); state.bisectPlan = null; }
      render();
    });
    const rp = page.querySelector("#bisectRunsPicker");
    if (rp) rp.addEventListener("change", async (ev) => {
      const f = ev.target.files[0];
      if (!f) return;
      const runs = [];
      (await f.text()).split("\n").forEach((line) => {
        if (!line.trim()) return;
        try { runs.push(JSON.parse(line)); } catch { /* ignored */ }
      });
      state.bisectRuns = runs; state.bisectRunsName = f.name;
      render();
    });
    const cb = page.querySelector("#clearBisectBtn");
    if (cb) cb.addEventListener("click", () => { state.bisectPlan = null; state.bisectPlanName = null; state.bisectRuns = null; state.bisectRunsName = null; render(); });
  }
  if (state.page === "Settings") {
    const ps = page.querySelector("#settingsProfileSel");
    if (ps) ps.addEventListener("change", () => { state.settingsProfile = ps.value; render(); });
    const rt = page.querySelector("#settingsRetention");
    if (rt) rt.addEventListener("change", () => { state.settingsRetentionDays = Math.max(1, Number(rt.value) || 30); render(); });
    const rd = page.querySelector("#settingsRedact");
    if (rd) rd.addEventListener("change", () => { state.settingsRedact = rd.checked; });
    const ct = page.querySelector("#settingsClearToken");
    if (ct) ct.addEventListener("click", () => { try { sessionStorage.removeItem("obs_token"); } catch { /* no storage */ } render(); });
    const rs = page.querySelector("#settingsReset");
    if (rs) rs.addEventListener("click", () => { state.settingsProfile = "Passive"; state.settingsRetentionDays = 30; state.settingsRedact = true; render(); });
  }
  if (state.page === "Startup") {
    const st = startupStats(s.evs);
    const host = page.querySelector("#startupWaterfall");
    if (host) {
      const wf = startupWaterfall(st);
      wf.style.cursor = "pointer";
      wf.addEventListener("click", (ev) => {
        const rect = wf.getBoundingClientRect ? wf.getBoundingClientRect() : { top: 0, height: wf.height };
        const scaleY = rect.height ? (wf.height / rect.height) : 1;
        const y = (ev.clientY - rect.top) * scaleY;
        const idx = Math.floor((y - 28) / 26);
        if (idx >= 0 && idx < st.phases.length) {
          state.selectedStartupSeq = st.phases[idx].seq;
          const evObj = st.phases[idx].raw;
          if (evObj) {
            state.selected = evObj;
            $("inspectorBody").innerHTML = `<pre>${esc(JSON.stringify(evObj, null, 2))}</pre>`;
          }
          render();
        }
      });
      host.appendChild(wf);
    }
    page.querySelectorAll("[data-startup-seq], [data-startup-btn]").forEach((el) => {
      el.addEventListener("click", () => {
        const seq = Number(el.dataset.startupSeq || el.dataset.startupBtn);
        if (!Number.isNaN(seq)) {
          state.selectedStartupSeq = seq;
          const evObj = state.events.find((e) => e.sequence === seq);
          if (evObj) {
            state.selected = evObj;
            $("inspectorBody").innerHTML = `<pre>${esc(JSON.stringify(evObj, null, 2))}</pre>`;
          }
          render();
        }
      });
    });
    /* compare picker is wired in the shared block above (Startup + Performance/Comparison). */
  }
  if (state.page === "Mixins/Events") {
    const inj = page.querySelector("#mxInjSel");
    if (inj) inj.addEventListener("change", () => { state.mxInj = inj.value; render(); });
    const pri = page.querySelector("#mxPriSel");
    if (pri) pri.addEventListener("change", () => { state.mxPri = pri.value; render(); });
  }
  if (state.page === "Incidents") {
    page.querySelectorAll("tr[data-incident]").forEach((tr) => {
      tr.addEventListener("click", () => {
        state.selectedIncident = state.selectedIncident === tr.dataset.incident ? null : tr.dataset.incident;
        render();
      });
    });
    const eb = page.querySelector("#incidentExportBtn");
    if (eb) eb.addEventListener("click", () => {
      const inc = incidentStats(s.evs);
      const sel = inc.incidents.find((i) => i.id === state.selectedIncident);
      if (!sel) return;
      const dropKeys = new Set(["payload", "raw_log", "chat", "message", "jvm_args"]);
      const redactDeep = (o) => {
        if (Array.isArray(o)) return o.map(redactDeep);
        if (o && typeof o === "object") {
          const out = {};
          Object.entries(o).forEach(([k, v]) => { if (!dropKeys.has(k)) out[k] = redactDeep(v); });
          return out;
        }
        return typeof o === "string" ? redactText(o) : o;
      };
      const bundle = {
        bundle_kind: "incident-bundle (dashboard JSON — full .zip via CLI)",
        manifest: { incident_id: sel.id, kind: sel.kind, severity: sel.severity,
          confidence: sel.confidence, session_id: state.sessionId, synthetic: state.synthetic,
          watchdog_state: sel.watchdog_state,
          truncation: { log_tail_truncated: !!(sel.evidence && sel.evidence.truncated),
            truncated_log_lines: (sel.evidence && sel.evidence.truncated_lines) || 0 },
          redaction: { applied: true, dropped_fields: [...dropKeys],
            note: "log slices carry fingerprints + redacted snippets only; no .hprof is included" } },
        incident: redactDeep(sel),
        timeline: redactDeep(s.evs.filter((e) => sel.ts_ns - 60e9 <= (e.ts_ns || 0) && (e.ts_ns || 0) <= sel.ts_ns + 5e9)),
        note: "Full zip bundle: observatory incidents export " + sel.id + " --session <file> --out <zip> (no .hprof by default)",
      };
      const blob = new Blob([JSON.stringify(bundle, null, 2)], { type: "application/json" });
      const a = document.createElement("a");
      a.href = URL.createObjectURL(blob);
      a.download = `incident-${sel.id}-bundle.json`;
      a.click();
      URL.revokeObjectURL(a.href);
    });
  }
  page.querySelectorAll("[data-mc-rescan]").forEach((btn) => {
    btn.addEventListener("click", () => {
      refreshMinecraftInstances(true).catch(() => {});
    });
  });
  page.querySelectorAll("[data-mc-pid]").forEach((btn) => {
    btn.addEventListener("click", () => {
      if (desktopMode && btn.dataset.recording) return followRecording(btn.dataset.recording);
      loadInstanceSession(Number(btn.dataset.mcPid), btn.dataset.mcFile).catch((err) => {
        const rn = $("rangeNote");
        if (rn) rn.textContent = "Erro ao carregar sessão da instância: " + err.message;
      });
    });
  });
  page.querySelectorAll("tr[data-seq]").forEach((tr) => {
    tr.addEventListener("click", () => {
      const ev = state.events.find((e) => e.sequence === Number(tr.dataset.seq));
      state.selected = ev;
      $("inspectorBody").innerHTML = ev ? `<pre>${esc(JSON.stringify(ev, null, 2))}</pre>` : "";
      page.querySelectorAll("tr.selected").forEach((x) => x.classList.remove("selected"));
      tr.classList.add("selected");
    });
  });
  // Sortable tables: click a <th data-sort> to sort its table by that column.
  page.querySelectorAll("th[data-sort]").forEach((th) => {
    th.addEventListener("click", () => {
      const table = th.closest("table");
      if (!table) return;
      const idx = [...th.parentElement.children].indexOf(th);
      const rows = [...table.querySelectorAll("tr")].slice(1);
      const dir = th.dataset.dir === "asc" ? -1 : 1;
      th.dataset.dir = dir === 1 ? "asc" : "desc";
      rows.sort((a, b) => {
        const av = a.children[idx] ? a.children[idx].textContent.trim() : "";
        const bv = b.children[idx] ? b.children[idx].textContent.trim() : "";
        const an = parseFloat(av), bn = parseFloat(bv);
        if (!Number.isNaN(an) && !Number.isNaN(bn)) return (an - bn) * dir;
        return av.localeCompare(bv) * dir;
      });
      rows.forEach((r) => table.appendChild(r));
    });
  });
}

function buildNav() {
  const nav = $("nav");
  nav.innerHTML = "";
  NAV_GROUPS.forEach((grp) => {
    const wrap = document.createElement("div");
    const isCollapsed = state.collapsedGroups && state.collapsedGroups.has(grp.id);
    wrap.className = "nav-group" + (isCollapsed ? " collapsed" : "");

    const hdr = document.createElement("button");
    hdr.type = "button";
    hdr.className = "nav-group-hdr";
    hdr.innerHTML = `<span class="nav-group-title">${esc(grp.title)}</span><span>${isCollapsed ? "▸" : "▾"}</span>`;
    hdr.addEventListener("click", () => {
      if (state.collapsedGroups.has(grp.id)) state.collapsedGroups.delete(grp.id);
      else state.collapsedGroups.add(grp.id);
      safeStorageSet("obs_collapsed_groups", JSON.stringify([...state.collapsedGroups]));
      buildNav();
    });
    wrap.appendChild(hdr);

    const itemsBox = document.createElement("div");
    itemsBox.className = "nav-group-items";
    grp.items.forEach((p) => {
      if (!PAGES.includes(p)) return;
      const meta = PAGE_META[p] || { icon: "•", label: p, tip: "" };
      const b = document.createElement("button");
      b.type = "button";
      b.className = "nav-item" + (p === state.page ? " active" : "");
      b.title = meta.tip || p;
      b.dataset.tip = meta.tip || p;
      b.innerHTML = `<span class="nav-ico">${meta.icon}</span><span class="nav-lbl">${esc(meta.label)}${PARTIAL_PAGES.has(p) ? " *" : ""}</span>`;
      b.addEventListener("click", () => {
        state.page = p;
        buildNav();
        render();
      });
      itemsBox.appendChild(b);
    });
    wrap.appendChild(itemsBox);
    nav.appendChild(wrap);
  });
}

const desktopMode = typeof document !== "undefined" && document.currentScript?.dataset?.desktop === "1";
let tracking = null;

function followRecording(id = "") {
  tracking = { id, key: null, offset: 0 };
  pollRecording(tracking);
}

async function pollRecording(cursor) {
  if (tracking !== cursor) return;
  const note = $("rangeNote");
  const select = $("apiSessionSelect");
  try {
    const get = async url => {
      const response = await fetch(url, { cache: "no-store" });
      if (!response.ok) throw new Error("HTTP " + response.status);
      return response.json();
    };
    const rows = await get("/desktop/recordings");
    if (tracking !== cursor) return;
    const list = JSON.stringify(rows.map(r => r.id));
    if (select.dataset.list !== list) {
      select.replaceChildren(new Option("Automático · sessão mais recente", ""),
        ...rows.map(r => new Option(r.label, r.id)));
      select.dataset.list = list;
    }
    select.value = cursor.id;
    const row = cursor.id ? rows.find(r => r.id === cursor.id) : rows[0];
    if (!row) {
      note.textContent = cursor.id ? "Sessão indisponível." : "Aguardando gravação. Entre em um mundo com o Observatory ativo.";
      return;
    }
    if (cursor.key !== row.id || row.size < cursor.offset) {
      cursor.key = row.id;
      cursor.offset = 0;
    }
    while (cursor.offset < row.size) {
      const part = await get('/desktop/events?id=' + row.id + '&offset=' + cursor.offset);
      if (tracking !== cursor || part.offset === cursor.offset) return;
      parseSessionText(part.text, cursor.offset > 0);
      cursor.offset = part.offset;
    }
    note.textContent = (row.recent ? "Atualizada agora" : "Histórico") + " · " + row.label + " · " + state.events.length + (state.events.length === 1 ? " evento" : " eventos");
  } catch (err) {
    if (tracking === cursor) note.textContent = "Falha ao ler gravação: " + err.message;
  } finally {
    if (tracking === cursor) setTimeout(() => pollRecording(cursor), 2000);
  }
}

function parseSessionText(text, append = false) {
  const events = [];
  let malformed = 0;
  text.split("\n").forEach((line) => {
    if (!line.trim()) return;
    try { events.push(JSON.parse(line)); } catch { malformed++; }
  });
  if (!events.length) throw new Error("no readable events in file");
  if (append) {
    const extend = Number($("rangeTo").value) === state.rangeTo &&
      state.rangeTo >= Math.ceil((state.events.at(-1).ts_ns - state.t0) / 1e9);
    for (const event of events) state.events.push(event);
    if (extend) {
      state.rangeTo = Math.max(state.rangeTo, Math.ceil((events.at(-1).ts_ns - state.t0) / 1e9));
      $("rangeTo").value = state.rangeTo;
    }
    render();
    return;
  }
  state.events = events;
  state.t0 = events[0].ts_ns || 0;
  state.tlFrom = null; state.tlTo = null; // Timeline window resets to the full session
  state.selectedStartupSeq = null;
  state.sessionId = events[0].session_id || null;
  state.synthetic = events.some((e) => e.synthetic);
  const span = (events[events.length - 1].ts_ns - state.t0) / 1e9;
  state.rangeFrom = 0; state.rangeTo = Math.max(1, Math.ceil(span));
  $("rangeFrom").value = 0; $("rangeTo").value = state.rangeTo;
  $("rangeNote").textContent = `carregados ${events.length} eventos (${malformed} linhas inválidas ignoradas) · duração ${span.toFixed(1)}s`;
  render();
}

async function loadSessionById(sid) {
  const res = await fetch(`/v1/sessions/${encodeURIComponent(sid)}/events`);
  if (!res.ok) throw new Error(`API ${res.status}`);
  const text = await res.text();
  parseSessionText(text);
}

async function loadInstanceSession(pid, relFile) {
  tracking = null;
  const res = await fetch(`/v1/instances/session?pid=${encodeURIComponent(pid)}&file=${encodeURIComponent(relFile)}`);
  if (!res.ok) throw new Error(`API ${res.status}`);
  parseSessionText(await res.text());
}

async function loadApiSessions(loadSelected = true) {
  const token = (typeof sessionStorage !== "undefined" && sessionStorage.getItem("obs_token")) || "";
  const res = await fetch("/v1/sessions", { headers: token ? { "X-Observatory-Token": token } : {} });
  if (!res.ok) throw new Error(`API ${res.status}`);
  const data = await res.json();
  const sel = $("apiSessionSelect");
  const prev = sel.value;
  sel.innerHTML = "";
  data.sessions.forEach((s) => {
    const o = document.createElement("option");
    o.value = s.id;
    o.textContent = `${s.file || s.id} (${s.events} ev)`;
    sel.appendChild(o);
  });
  if (prev && data.sessions.some((s) => s.id === prev)) sel.value = prev;
  if (loadSelected && data.sessions.length) {
    const targetId = sel.value || data.sessions[0].id;
    await loadSessionById(targetId);
  } else if (!data.sessions.length && loadSelected) {
    const rn = $("rangeNote");
    if (rn) rn.textContent = "Nenhuma sessão disponível na API local.";
  }
}

function getApiToken() {
  if (typeof document !== "undefined" && document.querySelector) {
    const meta = document.querySelector('meta[name="observatory-token"]');
    if (meta && meta.content) return meta.content;
  }
  return (typeof sessionStorage !== "undefined" && sessionStorage.getItem("obs_token")) || "";
}

function resetDashboardState() {
  state.events = [];
  state.sessionId = null;
  state.synthetic = false;
  state.t0 = 0;
  state.selected = null;
  state.selectedIncident = null;
  state.selectedStartupSeq = null;
  state.compareEvents = null;
  state.compareId = null;
  state.labReport = null;
  state.labReportName = null;
  state.bisectPlan = null;
  state.bisectPlanName = null;
  state.bisectRuns = null;
  state.bisectRunsName = null;
  state.rangeFrom = 0;
  state.rangeTo = 30;
  state.modFilter = "";
  state.threadFilter = "";
  state.cpuThread = "";
  state.cpuZoom = null;
  state.tlFrom = null;
  state.tlTo = null;

  if (typeof document !== "undefined") {
    if ($("rangeFrom")) $("rangeFrom").value = 0;
    if ($("rangeTo")) $("rangeTo").value = 30;
    if ($("modFilter")) $("modFilter").value = "";
    if ($("threadFilter")) $("threadFilter").value = "";
    if ($("filePicker")) $("filePicker").value = "";
    if ($("recBadge")) {
      $("recBadge").textContent = "Offline";
      $("recBadge").className = "badge";
    }
    if ($("rangeNote")) $("rangeNote").textContent = "Painel limpo — pronto para nova sessão.";
    if ($("inspectorBody")) {
      $("inspectorBody").innerHTML = '<p class="muted">Clique em um frame, incidente ou linha da tabela para inspecionar o evento completo aqui.</p>';
    }
  }
  render();
}

function showToast(msg) {
  if (typeof document === "undefined" || !document.body || !document.body.appendChild) return;
  let el = $("obsToast");
  if (!el) {
    el = document.createElement("div");
    el.id = "obsToast";
    el.className = "toast-banner";
    document.body.appendChild(el);
  }
  el.textContent = msg;
  el.hidden = false;
  clearTimeout(showToast._timer);
  showToast._timer = setTimeout(() => { el.hidden = true; }, 3500);
}

async function refreshMinecraftInstances(interactive = false) {
  if (state.mcScanning) return;
  const pill = $("mcStatusBadge");
  const txt = $("mcStatusText");
  const btn = $("rescanMcBtn");
  state.mcScanning = true;
  if (pill) pill.className = "mc-pill scanning";
  if (txt) txt.textContent = "Escaneando processos…";
  if (btn) {
    btn.disabled = true;
    btn.textContent = "⏳ Detectando…";
    if (btn.classList) btn.classList.add("btn-busy");
  }
  if (interactive && state.page === "Overview") render();
  try {
    const res = await fetch("/v1/instances");
    if (!res.ok) throw new Error(`HTTP ${res.status}`);
    const data = await res.json();
    state.mcInstances = data.instances || [];
    state.mcLaunchers = data.launchers || [];
    state.mcLastScan = new Date().toLocaleTimeString();
    let feedback = "";
    if (state.mcInstances.length) {
      const first = state.mcInstances[0];
      const loader = first.loader || "Java";
      const ver = first.mc_version || "?";
      if (pill) pill.className = "mc-pill running";
      if (txt) txt.textContent = `MC: ${first.instance_name} (${ver} · ${loader} · PID ${first.pid})`;
      feedback = `✓ ${state.mcInstances.length} instância(s) encontrada(s): ${first.instance_name} (PID ${first.pid})`;
    } else if (state.mcLaunchers.length) {
      const ln = state.mcLaunchers.map((l) => l.name).join(", ");
      if (pill) pill.className = "mc-pill launcher";
      if (txt) txt.textContent = `Launcher aberto: ${ln} (jogo não iniciado)`;
      feedback = `Verificado às ${state.mcLastScan}: ${ln} aberto, mas nenhuma instância Java do jogo em execução.`;
    } else {
      if (pill) pill.className = "mc-pill idle";
      if (txt) txt.textContent = "Nenhum Minecraft rodando";
      feedback = `Verificado às ${state.mcLastScan}: nenhuma instância do Minecraft em execução.`;
    }
    if (interactive) showToast(feedback);
    if (btn) {
      btn.textContent = state.mcInstances.length ? "✓ Detectado!" : "✓ Verificado";
      setTimeout(() => { if (!state.mcScanning) btn.textContent = "↻ Detectar"; }, 1800);
    }
  } catch (err) {
    if (pill) pill.className = "mc-pill idle";
    if (txt) txt.textContent = "Detector offline";
    if (interactive) showToast("Falha ao detectar processos: " + (err && err.message ? err.message : err));
    if (btn) btn.textContent = "↻ Detectar";
  } finally {
    state.mcScanning = false;
    if (btn) {
      btn.disabled = false;
      if (btn.classList) btn.classList.remove("btn-busy");
    }
    if (state.page === "Overview") render();
  }
}

function initHoverTooltips() {
  const tipEl = $("hoverTooltip");
  if (!tipEl || typeof document === "undefined" || !document.addEventListener) return;
  let currentTarget = null;
  const positionTip = (target) => {
    if (!target || typeof target.getBoundingClientRect !== "function") return;
    const rect = target.getBoundingClientRect();
    const tw = tipEl.offsetWidth || 260;
    const th = tipEl.offsetHeight || 60;
    let left = rect.right + 10;
    let top = rect.top;
    if (left + tw > window.innerWidth - 12) {
      left = Math.max(10, Math.min(rect.left, window.innerWidth - tw - 12));
      top = rect.bottom + 8;
    }
    if (top + th > window.innerHeight - 12) {
      top = Math.max(10, rect.top - th - 8);
    }
    tipEl.style.left = `${Math.round(left)}px`;
    tipEl.style.top = `${Math.round(top)}px`;
  };
  const showTip = (target) => {
    const msg = target && target.dataset && target.dataset.tip;
    if (!msg) return;
    currentTarget = target;
    tipEl.textContent = msg;
    tipEl.hidden = false;
    positionTip(target);
  };
  const hideTip = () => {
    currentTarget = null;
    tipEl.hidden = true;
  };
  document.addEventListener("mouseover", (ev) => {
    const t = ev.target && ev.target.closest ? ev.target.closest("[data-tip]") : null;
    if (t) showTip(t);
    else if (currentTarget) hideTip();
  });
  document.addEventListener("mouseout", (ev) => {
    if (!currentTarget) return;
    const rel = ev.relatedTarget && ev.relatedTarget.closest ? ev.relatedTarget.closest("[data-tip]") : null;
    if (rel !== currentTarget) hideTip();
  });
  document.addEventListener("focusin", (ev) => {
    const t = ev.target && ev.target.closest ? ev.target.closest("[data-tip]") : null;
    if (t) showTip(t);
  });
  document.addEventListener("focusout", hideTip);
}

document.addEventListener("DOMContentLoaded", () => {
  if (typeof document !== "undefined" && document.body && document.body.classList) {
    if (safeStorageGet("obs_sidebar_collapsed", "0") === "1") document.body.classList.add("sidebar-collapsed");
    if (safeStorageGet("obs_inspector_collapsed", "0") === "1") document.body.classList.add("inspector-collapsed");
  }
  buildNav();
  render();
  initHoverTooltips();

  const sbBtn = $("toggleSidebarBtn");
  if (sbBtn) sbBtn.addEventListener("click", () => {
    if (!document.body || !document.body.classList) return;
    const on = document.body.classList.toggle("sidebar-collapsed");
    safeStorageSet("obs_sidebar_collapsed", on ? "1" : "0");
  });
  const toggleIns = () => {
    if (!document.body || !document.body.classList) return;
    const on = document.body.classList.toggle("inspector-collapsed");
    safeStorageSet("obs_inspector_collapsed", on ? "1" : "0");
  };
  const insBtn = $("toggleInspectorBtn");
  if (insBtn) insBtn.addEventListener("click", toggleIns);
  const closeInsBtn = $("closeInspectorBtn");
  if (closeInsBtn) closeInsBtn.addEventListener("click", toggleIns);

  const rescanBtn = $("rescanMcBtn");
  if (rescanBtn) rescanBtn.addEventListener("click", () => { refreshMinecraftInstances(true); });
  const mcPill = $("mcStatusBadge");
  if (mcPill) mcPill.addEventListener("click", () => {
    state.page = "Overview";
    buildNav();
    render();
    refreshMinecraftInstances(true);
  });

  $("filePicker").addEventListener("change", async (ev) => {
    const f = ev.target.files[0];
    if (!f) return;
    tracking = null;
    try { parseSessionText(await f.text()); }
    catch (err) { alert("Não foi possível carregar a sessão: " + err.message); }
  });
  $("loadApiBtn").addEventListener("click", () => {
    if (desktopMode) return followRecording();
    loadApiSessions(true).catch((err) => {
      const rn = $("rangeNote");
      if (rn) rn.textContent = "API local indisponível: " + err.message;
    });
  });
  const apiSel = $("apiSessionSelect");
  if (apiSel) apiSel.addEventListener("change", () => {
    if (desktopMode) return followRecording(apiSel.value);
    if (apiSel.value) loadSessionById(apiSel.value).catch(() => {});
  });
  $("applyRangeBtn").addEventListener("click", () => {
    state.rangeFrom = Number($("rangeFrom").value) || 0;
    state.rangeTo = Number($("rangeTo").value) || 0;
    state.modFilter = $("modFilter").value.trim();
    state.threadFilter = $("threadFilter").value.trim();
    render();
  });
  $("exportBtn").addEventListener("click", () => {
    const s = stats();
    const blob = new Blob([JSON.stringify({ session_id: state.sessionId, synthetic: state.synthetic,
      range: [state.rangeFrom, state.rangeTo], stats: { frames: s.frames.length, p99: s.p99 },
      events: s.evs }, null, 2)], { type: "application/json" });
    const a = document.createElement("a");
    a.href = URL.createObjectURL(blob);
    a.download = "observatory-selection.json";
    a.click();
    URL.revokeObjectURL(a.href);
  });
  const clearBtn = $("clearSessionBtn");
  if (clearBtn) clearBtn.addEventListener("click", async () => {
    tracking = null;
    resetDashboardState();
    const token = getApiToken();
    const wantsDelete = token && typeof confirm === "function"
      ? confirm("Deseja também apagar os arquivos de sessões antigas gravadas no disco para começar uma nova sessão limpa?\n\nOK = Limpar painel e apagar sessões antigas\nCancelar = Limpar apenas o painel")
      : false;
    if (!wantsDelete) {
      showToast("Painel limpo e pronto para uma nova sessão.");
      return;
    }
    try {
      const res = await fetch("/v1/sessions/clear", {
        method: "POST",
        headers: {
          "Content-Type": "application/json",
          "X-Observatory-Token": token,
        },
        body: JSON.stringify({ delete_files: true }),
      });
      const data = await res.json().catch(() => ({}));
      if (!res.ok) throw new Error(data.detail || data.error || `HTTP ${res.status}`);
      if (!desktopMode) await loadApiSessions(false).catch(() => {});
      await refreshMinecraftInstances(false).catch(() => {});
      const totalRemoved = (data.deleted_files || 0) + (data.deleted_dirs || 0);
      const warnSuffix = data.errors && data.errors.length ? ` (${data.errors.length} em uso)` : "";
      showToast(`Nova sessão pronta! ${totalRemoved} item(ns) antigo(s) removido(s)${warnSuffix}.`);
    } catch (err) {
      showToast("Painel limpo, mas falhou ao apagar arquivos: " + (err && err.message ? err.message : err));
    }
  });

  if (typeof fetch === "function") {
    if (desktopMode) {
      $("loadApiBtn").textContent = "Acompanhar";
      $("loadApiBtn").dataset.tip = "Voltar à sessão mais recente e acompanhar novas gravações.";
      $("apiSessionSelect").dataset.tip = "Selecione uma gravação para consultar o histórico.";
      followRecording();
    } else loadApiSessions(true).catch(() => {});
    refreshMinecraftInstances();
    if (typeof setInterval === "function") {
      setInterval(() => { refreshMinecraftInstances(); }, 12000);
    }
  }
});

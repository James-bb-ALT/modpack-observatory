// M7 dashboard harness: loads dashboard/app.js in a vm with a minimal
// DOM stub and checks the new M7 pages (CPU flamegraph, Timeline,
// Performance/Comparison, Benchmark Lab, Bisect, Settings) against the
// synthetic spans / incidents / t01 / worldgen example sessions.
// No browser available on this VM.
// NOTE: app.js uses top-level `let`/`const`, which live in the vm
// context's lexical environment, not on the sandbox object — so all
// interaction goes through vm.runInContext expressions.
"use strict";
const fs = require("fs");
const vm = require("vm");

const canvasCtx = () => new Proxy({}, {
  get: (t, k) => (k in t ? t[k] : (() => {})),
  set: (t, k, v) => { t[k] = v; return true; },
});
const makeEl = (tag) => ({
  tagName: (tag || "div").toUpperCase(), style: {}, dataset: {},
  children: [], innerHTML: "", textContent: "",
  width: 0, height: 0, value: "",
  getContext: () => canvasCtx(),
  getBoundingClientRect: () => ({ left: 0, width: 900 }),
  appendChild(c) { this.children.push(c); return c; },
  addEventListener() {}, querySelector() { return null; },
  querySelectorAll() { return []; },
});
const documentStub = {
  getElementById: () => makeEl("div"),
  createElement: (t) => makeEl(t),
  addEventListener() {},
  querySelectorAll: () => [],
};
const sandbox = { document: documentStub, window: {}, console, alert: () => {} };
vm.createContext(sandbox);
const run = (expr) => vm.runInContext(expr, sandbox);
vm.runInContext(fs.readFileSync("dashboard/app.js", "utf-8"), sandbox);

const loadJsonl = (p) => fs.readFileSync(p, "utf-8").split("\n").filter(Boolean).map((l) => JSON.parse(l));
const spans = loadJsonl("examples/session-synthetic-spans.jsonl");
const incidents = loadJsonl("examples/session-synthetic-incidents.jsonl");
const t01 = loadJsonl("examples/session-synthetic-t01.jsonl");
sandbox.__spans = spans;
sandbox.__incidents = incidents;
sandbox.__t01 = t01;
run("state.events = __spans; state.t0 = __spans[0].ts_ns; state.sessionId = __spans[0].session_id; state.synthetic = true; state.rangeFrom = 0; state.rangeTo = 60; state.cpuThread = ''; state.cpuView = 'topdown'; state.cpuZoom = null;");

let pass = 0, fail = 0;
const check = (name, cond, extra = "") => {
  if (cond) { pass++; console.log(`PASS ${name}`); }
  else { fail++; console.log(`FAIL ${name} ${extra}`); }
};

// --- flamegraph stats (hand-checkable totals, see examples/session-synthetic-spans.md) ---
const f = run("flameStats(stats().evs, '')");
check("flame spans=46", f.spans.length === 46, `got ${f.spans.length}`);
check("flame roots=8", f.roots.length === 8, `got ${f.roots.length}`);
check("flame totalMs=155.5", Math.abs(f.totalMs - 155.5) < 0.001, `got ${f.totalMs}`);
check("flame totalSelfMs=155.5 (no overlap, no double count)", Math.abs(f.totalSelfMs - 155.5) < 0.001, `got ${f.totalSelfMs}`);
check("flame overlapMs=0", f.overlapMs === 0, `got ${f.overlapMs}`);
check("flame threads=3 (Render/Server/Worker)", f.threads.length === 3 && f.threads.includes("Render thread") && f.threads.includes("Server thread") && f.threads.includes("Worker thread"), JSON.stringify(f.threads));
check("flame kind sampled", f.kind === "sampled", `got ${f.kind}`);
check("flame hot[0] EntityAI self 24.0", f.hot[0].name === "EntityAI" && Math.abs(f.hot[0].selfMs - 24.0) < 0.001, JSON.stringify(f.hot[0]));
check("flame hot includes ChunkRebuild self 18.0", f.hot.some((n) => n.name === "ChunkRebuild" && Math.abs(n.selfMs - 18.0) < 0.001));
check("flame agg RenderFrame inclusive 50.0", Math.abs(f.agg.children.get("RenderFrame").inclusiveMs - 50.0) < 0.001);
check("flame agg ServerTick inclusive 98.0", Math.abs(f.agg.children.get("ServerTick").inclusiveMs - 98.0) < 0.001);
check("flame bottomUp EntityAI self 24.0", f.bottomUp.find((r) => r.name === "EntityAI").selfMs === 24.0 || Math.abs(f.bottomUp.find((r) => r.name === "EntityAI").selfMs - 24.0) < 0.001);
check("flame bottomUp ChunkRebuild caller RenderTerrain", f.bottomUp.find((r) => r.name === "ChunkRebuild").callers.includes("RenderTerrain"));
check("flame thread filter Render total 53.0", Math.abs(run("flameStats(stats().evs, 'Render thread').totalMs") - 53.0) < 0.001);
check("flame thread filter Server total 98.5", Math.abs(run("flameStats(stats().evs, 'Server thread').totalMs") - 98.5) < 0.001);
check("flame thread filter Worker total 4.0", Math.abs(run("flameStats(stats().evs, 'Worker thread').totalMs") - 4.0) < 0.001);
check("flame zoom ChunkRebuild inclusive 18.0", Math.abs(run("findAggNode(flameStats(stats().evs, '').agg, 'RenderFrame > RenderLevel > RenderTerrain > ChunkRebuild').inclusiveMs") - 18.0) < 0.001);
check("flame zoom preserves totals in svg", run("flameSvg(flameStats(stats().evs, '').agg, 'RenderFrame > RenderLevel > RenderTerrain > ChunkRebuild')").includes("18.0 ms"));
check("flame svg has ChunkRebuild + tooltip", run("flameSvg(flameStats(stats().evs, '').agg, null)").includes("ChunkRebuild") && run("flameSvg(flameStats(stats().evs, '').agg, null)").includes("<title>"));
check("flame lock edge Render->Server 12ms", f.locks.length === 1 && f.locks[0].waiter === "Render thread" && f.locks[0].owner === "Server thread" && f.locks[0].wait_ms === 12);
check("flame async flow task-92 2 spans", f.asyncFlows.length === 1 && f.asyncFlows[0].id === "task-92" && f.asyncFlows[0].spans.length === 2);
check("flame WaitForGpu has wall time, no CPU time", f.spans.find((n) => n.name === "WaitForGpu").cpuMs === null && f.spans.find((n) => n.name === "WaitForGpu").durMs === 3.0);

// --- renderCpu ---
const htmlCpu = run("renderCpu(stats())");
check("renderCpu flamegraph + hot table + lock + async", htmlCpu.includes("flamegraph") && htmlCpu.includes("Top hot frames") && htmlCpu.includes("Lock / wait graph") && htmlCpu.includes("Async flow"));
check("renderCpu ChunkRebuild row", htmlCpu.includes("ChunkRebuild") && htmlCpu.includes("18.00"));
check("renderCpu thread selector", htmlCpu.includes('id="cpuThreadSel"') && htmlCpu.includes("Render thread"));
check("renderCpu zoom buttons", htmlCpu.includes("data-zoom-path="));
run("state.cpuView = 'bottomup';");
const htmlCpuBu = run("renderCpu(stats())");
check("renderCpu bottom-up view", htmlCpuBu.includes("Bottom-up") && htmlCpuBu.includes("EntityAI") && htmlCpuBu.includes("callers"));
run("state.cpuView = 'topdown';");
run("state.events = __incidents;");
check("renderCpu empty (no spans) not measured + names span events", run("renderCpu(stats())").includes("not measured") && run("renderCpu(stats())").includes("<code>span</code>"));
run("state.events = __spans;");

// --- Timeline ---
const w = run("timelineWindow()");
check("timeline window span > 0", w.span > 0 && w.from === 0, JSON.stringify(w));
const htmlTl = run("renderTimeline(stats())");
check("renderTimeline apply button + zoom", htmlTl.includes("Apply window as shared time range") && htmlTl.includes('id="tlZoomIn"') && htmlTl.includes('id="tlZoomOut"'));
check("renderTimeline markers counts", htmlTl.includes("Markers in window"));
run("timelineCanvas(state.events, 0, 0.3);");
check("timelineCanvas draws", true);
run("state.events = [];");
check("renderTimeline empty not measured", run("renderTimeline(stats())").includes("not measured"));
run("state.events = __spans;");

// --- Performance/Comparison ---
check("renderCompare empty not measured + picker", run("renderCompare(stats())").includes("not measured") && run("renderCompare(stats())").includes('id="comparePicker"'));
const cpSame = run("compareStats(__t01, __t01)");
check("compare identical sessions: changes 0 or unmeasured, verdict PASS", cpSame.rows.every((r) => r.change === 0 || r.change === null) && cpSame.verdict.startsWith("PASS"), cpSame.verdict);
const cp = run("compareStats(__t01, __incidents)");
check("compare t01 vs incidents: 8 rows, 5 gates", cp.rows.length === 8 && cp.gates.length === 5, `${cp.rows.length} rows, ${cp.gates.length} gates`);
check("compare gates mirror lab tolerances 5/5/10", cp.gates[0].tol === 5.0 && cp.gates[3].tol === 10.0);
check("compare verdict is PASS or FAIL (never invented)", cp.verdict === "PASS" || cp.verdict.startsWith("FAIL") || cp.verdict.startsWith("PASS (with"));
run("state.events = __t01; state.compareEvents = __incidents; state.compareId = 'incidents.jsonl';");
const htmlCmp = run("renderCompare(stats())");
check("renderCompare shows verdict + deltas + gates", htmlCmp.includes(cp.verdict) && htmlCmp.includes("Metric deltas") && htmlCmp.includes("Regression gates"));
check("renderCompare kind badges", htmlCmp.includes("kind-measured") || htmlCmp.includes("kind-not-measured"));
run("state.compareEvents = null; state.compareId = null;");

// --- Benchmark Lab ---
check("lab scenarios=16 incl B03+B18", run("LAB_SCENARIOS.length") === 16 && run("LAB_SCENARIOS.some((s) => s.id === 'B03')") && run("LAB_SCENARIOS.some((s) => s.id === 'B18')"));
const htmlLab = run("renderLab(stats())");
check("renderLab presets + run command", htmlLab.includes("B03") && htmlLab.includes("B18") && htmlLab.includes("observatory benchmark run"));
check("renderLab empty state names CLI", htmlLab.includes("observatory benchmark run --scenario scenarios/B03.json"));
sandbox.__labReport = { scenario_id: "B03", scenario: "Idle camera", seed: 1337, warmup_s: 30, duration_s: 120, repetitions: 3, overall: "FAIL",
  gates: [{ metric: "frame_median_ms", baseline: 16.0, candidate: 17.5, change_pct: 9.38, tolerance_pct: 5.0, passed: false },
          { metric: "chunks_per_s", baseline: 2.0, candidate: 2.0, change_pct: 0, tolerance_pct: 10.0, passed: true }],
  invariants: [{ invariant: "no_crash_incident", passed: true, detail: "no incident.crash in candidate" }],
  honesty: { gpu: "not measured in headless session runs" } };
run("state.labReport = __labReport; state.labReportName = 'report.json';");
const htmlLabRep = run("renderLab(stats())");
check("renderLab report FAIL + gates + invariants", htmlLabRep.includes("overall FAIL") && htmlLabRep.includes("frame_median_ms") && htmlLabRep.includes("no_crash_incident"));
run("state.labReport = null; state.labReportName = null;");

// --- Bisect ---
const htmlBis = run("renderBisect(stats())");
check("renderBisect empty state names CLI", htmlBis.includes("observatory bisect plan") && htmlBis.includes("mods-manifest-example.json"));
sandbox.__plan = { plan_kind: "bisect-ddmin", read_only: true, protected_set: ["forge", "minecraft", "observatory"],
  protected_present: ["forge", "minecraft"], candidates: ["mod-a", "mod-b", "mod-c", "mod-d"], candidate_count: 4,
  dependency_closure_of_candidates: ["mod-a", "mod-b", "mod-c", "mod-d", "forge"],
  missing_metadata: [], missing_dependencies: [], dependency_cycles: [], warnings: [],
  oracle: "crash on world load",
  steps: [{ step: 1, kind: "subset", mods: ["mod-a", "mod-b"], note: "if FAIL, culprit is inside this subset" },
          { step: 2, kind: "subset", mods: ["mod-c", "mod-d"], note: "if FAIL, culprit is inside this subset" },
          { step: 3, kind: "full-candidate-set", mods: ["mod-a", "mod-b", "mod-c", "mod-d"], note: "control" }] };
sandbox.__runs = [{ step: 1, mods: ["mod-a", "mod-b"], outcome: "PASS", evidence: "" },
  { step: 2, mods: ["mod-c", "mod-d"], outcome: "FAIL", evidence: "crash" },
  { step: 3, mods: ["mod-a", "mod-b", "mod-c", "mod-d"], outcome: "FAIL", evidence: "crash" }];
run("state.bisectPlan = __plan; state.bisectPlanName = 'plan.json'; state.bisectRuns = __runs; state.bisectRunsName = 'runs.jsonl';");
const htmlBisPlan = run("renderBisect(stats())");
check("renderBisect plan candidates + steps", htmlBisPlan.includes("4 candidates") && htmlBisPlan.includes("mod-a") && htmlBisPlan.includes("full-candidate-set"));
check("renderBisect minimal failing set mod-c, mod-d", htmlBisPlan.includes("mod-c, mod-d") && htmlBisPlan.includes("Minimal failing set"));
check("bisectMinimalSet smallest FAIL", run("bisectMinimalSet(__runs).minimal.join(',')") === "mod-c,mod-d");
check("bisectMinimalSet no FAIL -> null", run("bisectMinimalSet([{step:1,mods:['mod-a'],outcome:'PASS'}]).minimal") === null);
run("state.bisectPlan = null; state.bisectPlanName = null; state.bisectRuns = null; state.bisectRunsName = null;");

// --- Settings ---
const htmlSet = run("renderSettings(stats())");
check("renderSettings all 5 profiles", ["Off", "Passive", "Standard", "Investigation", "DeepTrace"].every((p) => htmlSet.includes(p)));
check("renderSettings overhead targets are goals, not results", htmlSet.includes("Overhead targets are project goals"));
check("renderSettings thresholds table", htmlSet.includes("network spam") && htmlSet.includes("100 packets/s"));
check("renderSettings token never shown, only configured/not configured", htmlSet.includes("not configured") && !htmlSet.includes("obs_token_value"));
check("renderSettings retention + redact + reset", htmlSet.includes('id="settingsRetention"') && htmlSet.includes('id="settingsRedact"') && htmlSet.includes('id="settingsReset"'));

// --- Overview coverage + Mods enrichment ---
run("state.events = __incidents;");
const htmlOv = run("renderOverview(stats())");
check("renderOverview coverage card + findings", htmlOv.includes("Coverage") && htmlOv.includes("Findings in range") && htmlOv.includes("kind-measured"));
const htmlMods = run("renderMods(stats())");
check("renderMods startup/mixin/entity columns when present", htmlMods.includes("startup ms") && htmlMods.includes("mixin transforms"));
run("state.events = __spans;");

// --- nav / routing: every page renders without throwing ---
check("PARTIAL_PAGES empty", run("PARTIAL_PAGES.size") === 0);
check("PAGES has Timeline + Performance/Comparison", run("PAGES.includes('Timeline') && PAGES.includes('Performance/Comparison') && PAGES.length") === 17);
let routed = true;
try {
  run("PAGES.forEach((p) => { state.page = p; render(); });");
} catch (e) { routed = false; console.log("routing error:", e.message); }
check("render() routes all 17 pages without throwing", routed);

// --- empty-session honesty for every page ---
run("state.events = []; state.compareEvents = null; state.labReport = null; state.bisectPlan = null; state.bisectRuns = null;");
const emptyChecks = [
  ["Overview", "not measured"], ["Frame Inspector", "No data in the selected range"],
  ["Timeline", "not measured"], ["CPU/Threads", "not measured"],
  ["Mods", "No mod data"], ["Memory", "not measured"],
  ["Worldgen", "not measured"], ["Entities/Ticks", "not measured"],
  ["GPU/Render", "not measured"], ["Network/I/O", "not measured"],
  ["Startup", "not measured"], ["Mixins/Events", "not measured"],
  ["Incidents", "not measured"], ["Benchmark Lab", "not measured"],
  ["Performance/Comparison", "not measured"], ["Bisect", "not measured"],
];
emptyChecks.forEach(([page, needle]) => {
  run(`state.page = ${JSON.stringify(page)};`);
  let html = "";
  try { html = run("state.page === 'Overview' ? renderOverview(stats()) : state.page === 'Frame Inspector' ? renderFrames(stats()) : state.page === 'Timeline' ? renderTimeline(stats()) : state.page === 'CPU/Threads' ? renderCpu(stats()) : state.page === 'Mods' ? renderMods(stats()) : state.page === 'Memory' ? renderMemory(stats()) : state.page === 'Worldgen' ? renderWorldgen(stats()) : state.page === 'Entities/Ticks' ? renderEntities(stats()) : state.page === 'GPU/Render' ? renderGpu(stats()) : state.page === 'Network/I/O' ? renderNetwork(stats()) : state.page === 'Startup' ? renderStartup(stats()) : state.page === 'Mixins/Events' ? renderMixins(stats()) : state.page === 'Incidents' ? renderIncidents(stats()) : state.page === 'Benchmark Lab' ? renderLab(stats()) : state.page === 'Performance/Comparison' ? renderCompare(stats()) : state.page === 'Bisect' ? renderBisect(stats()) : renderSettings(stats())"); } catch (e) { html = "THREW: " + e.message; }
  check(`empty ${page} honest state`, html.includes(needle), html.slice(0, 120));
});
// Settings renders with an empty session (it is config, not session data).
check("empty Settings still renders profiles", run("renderSettings(stats())").includes("Collection profile"));

console.log(`\n${pass} passed, ${fail} failed`);
process.exit(fail ? 1 : 0);

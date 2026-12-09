// M7 E2E harness — DOM-level dashboard checks (no browser on this VM).
//
// Method: serves dashboard/ over HTTP on 127.0.0.1, fetches index.html /
// app.js / styles.css and asserts they load, then executes app.js in a
// Node vm with a minimal DOM stub and renders ALL 17 dashboard pages
// against the real example sessions, asserting each renders without a
// JS error and carries its expected heading / honest not-measured state.
// The comparison flow (Performance/Comparison + Startup cold-vs-warm),
// the flamegraph (CPU/Threads, spans session, top-down + bottom-up),
// the Lab/Bisect artefact loaders and the empty-session states are all
// exercised. This is NOT a real browser E2E run: no layout, no real
// file-picker clicks, no keyboard navigation, no screenshots. Real
// Playwright E2E is still pending (no browser installed on this VM —
// see docs/TEST_PLAN.md §E2E).
//
// Usage: node scripts/e2e-dom-harness.js   (run from the repo root)
// Exit 0 = all checks pass; exit 1 = any FAIL.
"use strict";
const fs = require("fs");
const http = require("http");
const vm = require("vm");
const { spawn } = require("child_process");

const PORT = 8973;
const PAGES = ["Overview", "Frame Inspector", "Timeline", "CPU/Threads", "Mods", "Memory",
  "Worldgen", "Entities/Ticks", "GPU/Render", "Network/I/O", "Startup",
  "Mixins/Events", "Incidents", "Benchmark Lab", "Performance/Comparison",
  "Bisect", "Settings"];

let pass = 0, fail = 0, blocked = 0;
const errors = [];
const check = (name, cond, extra = "") => {
  if (cond) { pass++; console.log(`PASS ${name}`); }
  else { fail++; console.log(`FAIL ${name} ${extra}`); errors.push(name); }
};
const block = (name, reason) => { blocked++; console.log(`BLOCKED ${name} — ${reason}`); };

const get = (path) => new Promise((resolve, reject) => {
  http.get({ host: "127.0.0.1", port: PORT, path }, (res) => {
    let body = "";
    res.on("data", (c) => { body += c; });
    res.on("end", () => resolve({ status: res.statusCode, body }));
  }).on("error", reject);
});

const loadJsonl = (p) => fs.readFileSync(p, "utf-8").split("\n")
  .filter(Boolean).map((l) => JSON.parse(l));

// --- minimal DOM stub (richer than the M6 one: render() needs
// querySelector to return a real element for chart hosts) ---
const canvasCtx = () => new Proxy({}, {
  get: (t, k) => (k in t ? t[k] : (() => {})),
  set: (t, k, v) => { t[k] = v; return true; },
});
const makeEl = (tag) => {
  const el = {
    tagName: (tag || "div").toUpperCase(), style: {}, dataset: {},
    children: [], innerHTML: "", textContent: "", value: "",
    width: 0, height: 0, className: "",
    _qs: new Map(),
    classList: { add() {}, remove() {}, contains() { return false; }, toggle() {} },
    getContext: () => canvasCtx(),
    appendChild(c) { el.children.push(c); return c; },
    addEventListener() {}, removeEventListener() {},
    querySelector(sel) {
      if (!el._qs.has(sel)) el._qs.set(sel, makeEl("div"));
      return el._qs.get(sel);
    },
    querySelectorAll() { return []; },
    closest() { return null; },
    get parentElement() { return null; },
  };
  return el;
};
const pageEl = makeEl("div");
const documentStub = {
  getElementById: (id) => (id === "page" ? pageEl : makeEl("div")),
  createElement: (t) => makeEl(t),
  addEventListener() {},
  querySelectorAll: () => [],
};
const consoleErrors = [];
const sandboxConsole = {
  log: (...a) => console.log(...a),
  error: (...a) => { consoleErrors.push(a.map(String).join(" ")); },
  warn: (...a) => {},
  info: (...a) => {},
};
const sandbox = {
  document: documentStub, window: {},
  console: sandboxConsole, alert: () => {},
  sessionStorage: { getItem: () => null, setItem() {}, removeItem() {} },
  Blob: class { constructor(parts) { this.parts = parts; } },
  URL: { createObjectURL: () => "blob:stub", revokeObjectURL() {} },
};
vm.createContext(sandbox);
const run = (expr) => vm.runInContext(expr, sandbox);

function loadSession(file) {
  const evs = loadJsonl(file);
  sandbox.__evs = evs;
  run("state.events = __evs; state.t0 = __evs.length ? __evs[0].ts_ns : 0; "
    + "state.sessionId = __evs.length ? __evs[0].session_id : null; "
    + "state.synthetic = true; state.rangeFrom = 0; state.rangeTo = 60; "
    + "state.compareEvents = null; state.compareId = null; "
    + "state.labReport = null; state.bisectPlan = null; state.bisectRuns = null;");
  return evs;
}
function renderPage(page) {
  sandbox.__page = page;
  run("state.page = __page;");
  run("render();");
  return run("$('page').innerHTML");
}

async function main() {
  const server = spawn("python3", ["-m", "http.server", String(PORT), "--bind", "127.0.0.1"],
    { cwd: "dashboard", stdio: "ignore" });
  try {
    await new Promise((r) => setTimeout(r, 800));

    // --- 1. Served files ---
    const idx = await get("/index.html");
    check("serve index.html 200", idx.status === 200, `got ${idx.status}`);
    check("index.html has page mount", idx.body.includes('id="page"'));
    const app = await get("/app.js");
    check("serve app.js 200", app.status === 200, `got ${app.status}`);
    check("served app.js == disk app.js",
      app.body === fs.readFileSync("dashboard/app.js", "utf-8"));
    const css = await get("/styles.css");
    check("serve styles.css 200", css.status === 200, `got ${css.status}`);
    const missing = await get("/no-such-file.html");
    check("serve missing file 404", missing.status === 404, `got ${missing.status}`);

    // --- 2. Load app.js in the vm (syntax + top-level execution) ---
    try {
      vm.runInContext(fs.readFileSync("dashboard/app.js", "utf-8"), sandbox);
      check("app.js evaluates without error", true);
    } catch (e) {
      check("app.js evaluates without error", false, String(e));
    }
    check("17 pages defined", run("PAGES.length") === 17, `got ${run("PAGES.length")}`);
    check("no page is marked partial", run("PARTIAL_PAGES.size") === 0);

    // --- 3. All pages × the incidents session (the richest example) ---
    loadSession("examples/session-synthetic-incidents.jsonl");
    const markers = {
      "Overview": ["KPIs", "Worst frames"],
      "Frame Inspector": ["Frametime series", "Percentiles"],
      "Timeline": ["Timeline"],
      "CPU/Threads": ["not measured", "span"],
      "Mods": ["Mods — ranking"],
      "Memory": ["Memory"],
      "Worldgen": ["not measured", "Worldgen"],
      "Entities/Ticks": ["Entity rankings"],
      "GPU/Render": ["GPU"],
      "Network/I/O": ["Network"],
      "Startup": ["Startup waterfall"],
      "Mixins/Events": ["Mixin"],
      "Incidents": ["Incidents"],
      "Benchmark Lab": ["Scenario presets"],
      "Performance/Comparison": ["no candidate session", "not measured"],
      "Bisect": ["Bisect", "ddmin"],
      "Settings": ["frame budget"],
    };
    for (const page of PAGES) {
      let html = "";
      let threw = null;
      try { html = renderPage(page); } catch (e) { threw = e; }
      check(`render ${page} (incidents) without throw`, threw === null, threw ? String(threw) : "");
      check(`render ${page} (incidents) non-empty`, html.length > 50, `len=${html.length}`);
      const want = markers[page] || [];
      check(`render ${page} (incidents) has expected content`,
        want.some((m) => html.includes(m)), `missing any of ${JSON.stringify(want)}`);
    }

    // --- 4. Flamegraph: spans session, top-down + bottom-up ---
    loadSession("examples/session-synthetic-spans.jsonl");
    let cpu = renderPage("CPU/Threads");
    check("flamegraph renders an SVG (spans, top-down)", cpu.includes("<svg"),
      cpu.slice(0, 120));
    check("flamegraph heading names RenderFrame", cpu.includes("RenderFrame"));
    check("flamegraph bottom-up view renders", (() => {
      run("state.cpuView = 'bottomup';");
      const h = renderPage("CPU/Threads");
      run("state.cpuView = 'topdown';");
      return h.includes("Bottom-up") || h.includes("bottom-up");
    })());
    check("flamegraph lock/wait graph present (spans session has cpu.lock)",
      cpu.includes("Lock / wait graph"));

    // --- 5. Other sessions on their home pages ---
    loadSession("examples/session-synthetic-worldgen.jsonl");
    let wg = renderPage("Worldgen");
    check("worldgen page renders real data", wg.includes("Worldgen") && !wg.includes("no <code>worldgen"),
      wg.slice(0, 100));
    loadSession("examples/session-synthetic-memory.jsonl");
    let mem = renderPage("Memory");
    check("memory page renders real data", mem.includes("Heap") && mem.includes("samples"));
    loadSession("examples/session-synthetic-t01.jsonl");
    let t01mem = renderPage("Memory");
    check("memory page on T01 is honest not-measured", t01mem.includes("not measured"));
    let t01cpu = renderPage("CPU/Threads");
    check("CPU page on T01 is honest not-measured", t01cpu.includes("not measured"));

    // --- 6. Comparison flow ---
    loadSession("examples/session-synthetic-incidents.jsonl");
    sandbox.__cand = loadJsonl("examples/session-synthetic-worldgen.jsonl");
    run("state.compareEvents = __cand; state.compareId = 'worldgen.jsonl';");
    const cmp = renderPage("Performance/Comparison");
    check("comparison page shows baseline + candidate", cmp.includes("Baseline:") && cmp.includes("Candidate:"));
    check("comparison page shows a verdict", /verdict (PASS|FAIL)/.test(cmp));
    check("comparison page shows regression gates", cmp.includes("Regression gates"));
    const scmp = renderPage("Startup");
    check("startup compare shows cold-vs-warm card", scmp.includes("Cold vs warm"));
    // Self-compare: identical sessions must PASS.
    sandbox.__self = loadJsonl("examples/session-synthetic-incidents.jsonl");
    run("state.compareEvents = __self; state.compareId = 'self.jsonl';");
    const selfCmp = renderPage("Startup");
    check("startup self-compare verdict PASS", selfCmp.includes("Cold vs warm — PASS"));

    // --- 7. Lab / Bisect artefact loaders ---
    // The comparison/plan artefacts are generated fixture outputs; they
    // are not shipped in the release bundle, so regenerate them here
    // when they are missing instead of failing on a clean checkout.
    const { execSync } = require("child_process");
    if (!fs.existsSync("fixtures/out-t30-comparison.json"))
      execSync("python3 fixtures/T30_baseline_candidate.py", { stdio: "inherit" });
    if (!fs.existsSync("fixtures/out-t29-plan.json"))
      execSync("python3 fixtures/T29_bisect_dependency.py", { stdio: "inherit" });
    const rep = JSON.parse(fs.readFileSync("fixtures/out-t30-comparison.json", "utf-8"));
    sandbox.__rep = rep;
    run("state.labReport = __rep;");
    const lab = renderPage("Benchmark Lab");
    check("lab page renders a loaded report", lab.includes("B03") || lab.includes("overall") || lab.includes("FAIL"));
    const plan = JSON.parse(fs.readFileSync("fixtures/out-t29-plan.json", "utf-8"));
    sandbox.__plan = plan;
    run("state.bisectPlan = __plan;");
    const bis = renderPage("Bisect");
    check("bisect page renders a loaded plan", bis.includes("examplemod-b") || bis.includes("INVALID"));

    // --- 8. Empty session: every page must render an honest empty state, never throw ---
    run("state.events = []; state.t0 = 0; state.sessionId = null; state.synthetic = false; "
      + "state.compareEvents = null; state.labReport = null; state.bisectPlan = null;");
    for (const page of PAGES) {
      let threw = null, html = "";
      try { html = renderPage(page); } catch (e) { threw = e; }
      check(`render ${page} (empty) without throw`, threw === null, threw ? String(threw) : "");
      check(`render ${page} (empty) non-empty`, html.length > 20, `len=${html.length}`);
    }

    // --- 9. No console errors during any render ---
    check("zero console errors across all renders", consoleErrors.length === 0,
      consoleErrors.slice(0, 3).join(" | "));

    // --- 10. Real browser E2E: blocked (documented, not faked) ---
    block("real browser E2E (Playwright/Chromium/Firefox)",
      "no browser installed on this VM; DOM harness above is the substitute — "
      + "see docs/TEST_PLAN.md §E2E for the exact pending steps");
  } finally {
    server.kill();
  }
  console.log(`\nE2E DOM harness: ${pass} PASS, ${fail} FAIL, ${blocked} BLOCKED (real-browser)`);
  process.exit(fail ? 1 : 0);
}

main().catch((e) => { console.error("harness crashed:", e); process.exit(2); });

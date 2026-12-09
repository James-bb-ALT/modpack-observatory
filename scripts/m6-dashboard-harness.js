// M6 dashboard harness: loads dashboard/app.js in a vm with a minimal
// DOM stub and checks the four new pages against the synthetic incidents
// example session. No browser available on this VM.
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
  width: 0, height: 0,
  getContext: () => canvasCtx(),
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

// Load the example session the same way parseSessionText does.
const events = fs.readFileSync("examples/session-synthetic-incidents.jsonl", "utf-8")
  .split("\n").filter(Boolean).map((l) => JSON.parse(l));
sandbox.__events = events;
// Warm session for the cold-vs-warm compare: the B17 candidate (warm
// start, same faults as the cold baseline). It used to be read from
// /tmp/m6-warm.jsonl, which does not survive a VM restart — regenerate
// it from fixtures/B17_sessions.py when it is missing instead.
const { execSync } = require("child_process");
const WARM = "fixtures/out-b17-candidate.jsonl";
if (!fs.existsSync(WARM)) execSync("python3 fixtures/B17_sessions.py", { stdio: "inherit" });
sandbox.__warm = fs.readFileSync(WARM, "utf-8")
  .split("\n").filter(Boolean).map((l) => JSON.parse(l));
run("state.events = __events; state.t0 = __events[0].ts_ns; state.sessionId = __events[0].session_id; state.synthetic = true; state.rangeFrom = 0; state.rangeTo = 60;");
const s = run("stats()");
let pass = 0, fail = 0;
const check = (name, cond, extra = "") => {
  if (cond) { pass++; console.log(`PASS ${name}`); }
  else { fail++; console.log(`FAIL ${name} ${extra}`); }
};

// --- stats helpers ---
const st = run("startupStats(stats().evs)");
check("startup phases=14", st.phases.length === 14, `got ${st.phases.length}`);
check("startup unobserved=2 (process_start, jvm_init)",
  st.unobserved.length === 2 && st.unobserved.includes("process_start") && st.unobserved.includes("jvm_init"),
  JSON.stringify(st.unobserved));
check("startup unobserved duration null",
  st.phases.filter((p) => p.unobserved).every((p) => p.duration_ms === null));
check("startup total=33216", st.total === 33216, `got ${st.total}`);
check("startup startKind cold", st.startKind === "cold", `got ${st.startKind}`);
check("startup firstPlayable phase", st.firstPlayable && st.firstPlayable.phase === "first_playable_frame");
check("startup warning phase", st.warnings.length === 1 && st.warnings[0].phase === "resource_reload");
check("startup byMod minecraft=30116", st.byMod.minecraft === 30116, JSON.stringify(st.byMod));

const net = run("networkStats(stats().evs)");
check("network channels=4", net.channels.length === 4, `got ${net.channels.length}`);
check("network spam only fixture:spam", net.spam.length === 1 && net.spam[0].channel === "fixture:spam");
check("network login not spam", !net.spam.some((c) => c.phase === "login"));
check("network io stalls confirmed=1 region", net.stalls.length === 1 && net.stalls[0].confirmed && net.stalls[0].subsystem === "region");
check("network async long not blamed=2", net.asyncLong.length === 2, `got ${net.asyncLong.length}`);
check("network log spam=1", net.logSpam.length === 1 && net.logSpam[0].fingerprint.includes("NullPointerException"));
check("network log redacted", net.markers[0].message_redacted.includes("[REDACTED]") && !net.markers[0].message_redacted.includes("tok-"));

const mx = run("mixinStats(stats().evs)");
check("mixin transforms=5", mx.transforms.length === 5);
check("mixin overlaps=2", mx.overlaps.length === 2);
check("mixin compatible overlap classified", mx.compatible.length === 1 && mx.compatible[0].classification.startsWith("compatible"));
check("mixin investigate overlap=1 redirect-vs-redirect",
  mx.investigate.length === 1 && mx.investigate[0].classification.startsWith("redirect-vs-redirect"));
check("mixin failed applies=1", mx.failed.length === 1 && mx.failed[0].injection === "@Overwrite");
check("mixin hot listeners=1", mx.hot.length === 1 && mx.hot[0].owner === "fixture");
check("mixin classification never claims a confirmed conflict",
  !mx.overlaps.some((o) => o.classification === "confirmed conflict" || o.classification.startsWith("confirmed")));

const inc = run("incidentStats(stats().evs)");
check("incidents=3", inc.incidents.length === 3);
check("incident crash probable", inc.incidents[0].kind === "crash" && inc.incidents[0].confidence === "probable");
check("incident oom suspected (partial evidence)", inc.incidents[1].kind === "oom" && inc.incidents[1].confidence === "suspected");
check("incident freeze probable", inc.incidents[2].kind === "freeze" && inc.incidents[2].confidence === "probable");
check("incident cause chain 2 + suppressed 1",
  inc.incidents[0].cause_chain.length === 2 && inc.incidents[0].suppressed.length === 1);
check("incident T-minus window non-empty", inc.incidents.every((i) => i.timeline_events > 1000));
check("incident exit normal", inc.exitKind === "normal");
check("incident deadlock cycle 2 threads", inc.deadlocks.length === 1 && inc.deadlocks[0].cycle.length === 2);
check("incident lock wait 320ms", inc.locks.length === 1 && inc.locks[0].wait_ms === 320);

// --- render functions return real HTML (not the placeholder) ---
const htmlStartup = run("renderStartup(stats())");
check("renderStartup waterfall host", htmlStartup.includes('id="startupWaterfall"'));
check("renderStartup unobserved label", htmlStartup.includes("unobserved"));
check("renderStartup first playable", htmlStartup.includes("first playable"));
check("renderStartup compare picker", htmlStartup.includes('id="comparePicker"'));
check("renderStartup no placeholder", !htmlStartup.includes("not implemented in this slice"));

const htmlNet = run("renderNetwork(stats())");
check("renderNetwork spam marked", htmlNet.includes("SPAM"));
check("renderNetwork stall table", htmlNet.includes("I/O-stall correlations"));
check("renderNetwork async not blamed", htmlNet.includes("NOT blamed"));
check("renderNetwork payload-free note", htmlNet.includes("no payload"));

const htmlMx = run("renderMixins(stats())");
check("renderMixins filters", htmlMx.includes('id="mxInjSel"') && htmlMx.includes('id="mxPriSel"'));
check("renderMixins compatible label", htmlMx.includes("compatible — not a confirmed conflict"));
check("renderMixins investigate label", htmlMx.includes("redirect-vs-redirect — investigate"));
check("renderMixins EventBus hot", htmlMx.includes("HOT"));

const htmlInc = run("renderIncidents(stats())");
check("renderIncidents severity+confidence columns", htmlInc.includes("severity") && htmlInc.includes("confidence"));
check("renderIncidents 3 rows", (htmlInc.match(/data-incident=/g) || []).length === 3);
run('state.selectedIncident = "INC-2468";');
const htmlIncSel = run("renderIncidents(stats())");
check("renderIncidents T-minus timeline", htmlIncSel.includes("T-minus timeline"));
check("renderIncidents cause tree", htmlIncSel.includes("Cause tree") && htmlIncSel.includes("RuntimeException"));
check("renderIncidents suppressed", htmlIncSel.includes("suppressed:"));
check("renderIncidents attachments manifest", htmlIncSel.includes("Attachments manifest"));
check("renderIncidents export button", htmlIncSel.includes('id="incidentExportBtn"'));
check("renderIncidents deadlock section", htmlIncSel.includes("Deadlocks"));
check("renderIncidents no placeholder", !htmlIncSel.includes("not implemented in this slice"));

// --- waterfall canvas draws without throwing ---
run("startupWaterfall(startupStats(stats().evs));");
check("startupWaterfall draws", true);

// --- empty-session honesty ---
run("state.events = []; state.selectedIncident = null;");
check("empty startup not measured", run("renderStartup(stats())").includes("not measured"));
check("empty network not measured", run("renderNetwork(stats())").includes("not measured"));
check("empty mixins not measured", run("renderMixins(stats())").includes("not measured"));
check("empty incidents not measured", run("renderIncidents(stats())").includes("not measured"));
run("state.events = __events;");

// --- cold vs warm compare in JS ---
const cst = run("startupStats(__warm)");
check("compare warm total < cold total", cst.total < st.total, `${cst.total} vs ${st.total}`);
check("compare warm phases all present",
  st.phases.filter((p) => !p.unobserved).every((p) => cst.phases.some((q) => q.phase === p.phase)));

// --- partial pages no longer list M6 pages ---
check("PARTIAL_PAGES excludes M6 pages",
  run("!PARTIAL_PAGES.has('Startup') && !PARTIAL_PAGES.has('Network/I/O') && !PARTIAL_PAGES.has('Mixins/Events') && !PARTIAL_PAGES.has('Incidents')"));
check("renderPartial no M6 lines",
  run("!renderPartial('CPU/Threads').includes('Network/I/O') && !renderPartial('CPU/Threads').includes('Startup')"));

// --- redaction helper ---
check("redactText token", run("redactText('token=abc123 user=x').includes('[REDACTED]') && !redactText('token=abc123').includes('abc123')"));
check("redactText email", run("redactText('mail a@b.com here').includes('[REDACTED-EMAIL]')"));
check("redactText ip", run("redactText('from 192.168.1.5').includes('[REDACTED-IP]')"));

console.log(`\n${pass} passed, ${fail} failed`);
process.exit(fail ? 1 : 0);

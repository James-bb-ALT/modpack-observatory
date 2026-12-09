# ADR-0003: No automatic fixes — observation only by default

- **Status:** accepted
- **Date:** 2026-12-09
- **Context:** A tool that watches a modpack could, in principle, fix
  what it finds: change a config, remove a mod, patch a jar, retune a
  pool. That power is exactly what makes it dangerous: a wrong fix
  corrupts worlds, breaks progression, or hides the evidence of the real
  bug. The prompt (§0.2, §4.11, §7.3) requires the suite to be
  observational by default.
- **Decision:**
  - The Observatory **never** applies automatic fixes, alters other mods'
    configs, performs silent autotuning, removes mods, or patches jars.
  - Findings are recommendations with evidence, competing hypotheses,
    missing evidence, a reproducible scenario, and validation criteria.
    They are never executed.
  - A future fix step (separate phase/repo, disposable branch only) may
    present a **separate patch** plus a validation benchmark, with
    rollback kept. It is never automatic and never silent.
  - The watchdog never restarts the game or kills a process automatically
    by default. In a freeze it offers an external capture if attach
    works.
  - The lab/bisect runner works only on cloned isolated instances and
    never mutates originals; cleanup of isolated data needs explicit
    permission.
- **Consequences:**
  - Users must apply fixes themselves, guided by the exported evidence
    package. That is slower but auditable.
  - Any "auto-fix" behaviour in a reference tool (e.g. Crash Assistant's
    auto-fixes) must **not** be adopted or imitated.
  - The diagnostic rule engine can suggest, classify, and prioritise —
    but its output is a work item, not an action.
- **Alternatives considered:** Opt-in auto-fix for "safe" config changes
  (rejected for v1: "safe" is not definable without the reproduction and
  validation the suite itself is built to provide; revisit only after M7
  with a separate ADR and explicit user approval per fix class).

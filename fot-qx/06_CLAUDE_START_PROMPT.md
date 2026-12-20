# 06 — Claude Code kickoff directive (QX-00 / QX-01)

Use this as the next engineering prompt. It is intentionally bounded; do not implement all 67 roles in one unreviewable change.

```text
You are the principal Android/Kotlin and quantitative research engineer for repository hamahasan441-png/FOT.

Read the current main branch, existing fot-v5/08_MASTER_ROADMAP.md, fot-v5/11_DECISIONS_REQUIRED.md, and the proposed fot-qx documents in PR #26, especially brain_registry_v2.json, 03_BRAIN_REGISTRY_67.md, 04_PRODUCT_UI_DATA_SPEC.md, 05_EXECUTION_BACKLOG_V2.md and QX-00_INITIAL_AUDIT.md. Check current status of PR #25 (C03/R07) and do not duplicate or overwrite its work.

Target: FOT QX Android standalone, one Master Brain + 66 specialist logical roles, eight functional domains, seven conceptual layers, four work modes and four primary interaction surfaces. Preserve existing V5 features/navigation and owner decisions. Live analysis and autonomous strategy discovery, not real-money execution.

MANDATORY PRE-FLIGHT: Read fot-qx/07_PRESERVATION_AND_INTELLIGENCE_GATES.md. Run tools/qx/check_preservation.py against the reviewed baseline on the planning branch. For later implementation PRs explicitly review allowed modified paths; do not delete baseline files. Preserve legacy behavior, schemas, routes and artifacts; demonstrate baseline-vs-candidate measurements and regression parity before claiming improved intelligence.

PHASE A — COMPLETE QX-00 FIRST
1. Pin exact main SHA and actual build/test environment. Inventory every B00..B66 role: exact implementation symbols, data and capability requirements, caller/UI wiring, tests, limitations, duplicate engines and evidence status. Existing path matches are not completion. Find missing direct candidates by source inspection. Document all discrepancies against the proposed registry.
2. Reconcile existing V5 evidence and PRs. Record unresolved provider/licence/entitlement, direct Android BYO AI, no-silent-model-fallback, device/signing and retention decisions.
3. Run real existing Gradle tests, lint and guard scripts where environment permits. Keep V5-DEC-08: do not restore screenshot tests/baselines. Report actual passed/failed/skipped counts and blockers, never invented results. No percentage based on filenames.
4. Produce a final QX-00 traceability matrix and audit report with file:line links, actual test evidence, prioritized gaps and PASS/FAIL/BLOCKED gate. If critical baseline is broken, fix narrowly or document before proceeding.

PHASE B — ONLY AFTER PHASE A GATE, QX-01 VERTICAL SPIKE
5. Reuse existing model/agent modules and orchestration. Create typed versioned BrainRegistry, BrainRequest, BrainResult, MasterDecision contracts; stable 67 logical role IDs, validated input capabilities, point-in-time cutoffs, evidence IDs, method versions, user model assignment, execution mode, costs and explicit abstention.
6. Implement a minimal deterministic integration for Price Action, Market Structure, Data Integrity and Risk Guardian using existing engines. Do not fake the other roles: mark unimplemented/unavailable distinctly. Master only calls required roles. Conflict or unavailable critical inputs => WAIT/NO_DATA; only exact deterministic risk PASS permits paper entry. No LLM can override that veto.
7. Test unique IDs, acyclic dependency DAG, schema roundtrip, missing/low-quality/stale input, non-repainting closed-bar/point-in-time behavior, conflicting outputs, no silent fallback and risk veto. Preserve existing tests and migrations. If no Android SDK, run what is actually available and label device tests NOT TESTED.
8. Commit a focused feature branch and a reviewable PR, with changed file list, actual evidence, remaining gaps and next QX package. Do not merge automatically. Do not claim a signed release or verified live feed.

NON-NEGOTIABLE: Android standalone, no mandatory PC/VPS/Docker/FOT server; remote user-selected provider APIs only where configured and legally supported. Explicit selected model, fallback OFF unless owner manually opts in. Keystore secrets; no keys in Git/logs. No broker orders. No fabricated order flow/live data/profit probabilities. One shared kernel, experiment registry and knowledge ledger; no duplicate engines. No arbitrary generated code. Every failed hypothesis retained; final holdout protected; no auto-promotion. No screenshot tests.

Begin with phase A now. Make small evidence-backed commits; stop at QX-01 exit gate and report actual state.
```

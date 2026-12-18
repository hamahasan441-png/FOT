# FOT V5 — Extended Master Directive: Audit, Roadmap and Implementation Prompt System

**Status: PLANNING DELIVERABLE FOR OWNER REVIEW. Implementation not authorized.**
**Audited commit:** `b61b08d` (`main`, merge of PR #13), 2026-12-18.

This folder answers the Extended Master Directive's final instruction: audit the product and its visual architecture first, identify what must be improved, redesigned, completed or added, then produce a dependency-aware roadmap and a complete implementation prompt system, **without starting uncontrolled implementation**. No production source, test, schema, dependency or CI file was changed. The only new executable is a standalone checker, `tools/v5/contrast_check.py`, which CI does not run.

## Headline findings

1. **Four navigation shells are stacked in one app** (P2 25-screen bottom bar, P2.1 chart terminal, P2.2 Quant OS chips, P2.3.1 Institutional Terminal), with **two incompatible token systems** (teal vs gold). Most real functionality lives in the two newest shells, which bypass tokens (427 literal font sizes, 407 of them below 11sp). See `01`.
2. **29 of the 30 target workspaces already exist in some form.** Only the Historical Intelligence Center is genuinely new. The work is consolidation, rebinding fixtures to engines, and design quality, not new screens. See `05 §2`.
3. **The research machinery is stronger than the directive assumes**: frozen hypotheses, an append-only hashed experiment store, a shared point-in-time kernel, 12 promotion gates and human-approved immutable versions. But it has **no real historical data path**, **no overfitting-aware statistics** (PBO, deflated Sharpe, purge/embargo, block bootstrap, tail and cost-stress metrics), and **no single tiered knowledge ledger**. See `02`.
4. **Chart defects visible in every shell**: the time axis prints day-index labels (`97d 06:00`), level labels overprint, raw enum names appear, and each label draw allocates a new `Paint`. No harness exists that could prove smoothness. See `03`.
5. **Duplicated engines** to consolidate before extending: two Monte Carlo engines, four walk-forward paths, three hypothesis models, four cost-model types, two dataset fingerprints. See `02 §5`.
6. **Governance gaps found and specified for repair**: the promotion confirmation phrase is supplied by code, not typed by the user, and rollback has no confirmation or UI; `candleOrNull()` turns missing volume into 0. See `02 §5.1`, `02 §6`.

## Documents

| # | Document | Contents |
|---|---|---|
| 00 | [Canonical state and method](00_CANONICAL_STATE_AND_METHOD.md) | Audited commit, code size, baseline guard results, evidence vocabulary, invariants |
| 01 | [Product and visual audit](01_PRODUCT_AND_VISUAL_AUDIT.md) | Shells, fixtures vs engines, duplication map, token audit, pixel findings V-01 to V-14, responsive, accessibility, motion, navigation |
| 02 | [Intelligence and research audit](02_INTELLIGENCE_AND_RESEARCH_AUDIT.md) | Directive §1–§2 capability inventory, 15-step loop, 7-tier mapping, duplication, adaptive learning, metrics |
| 03 | [Chart, performance and QA audit](03_CHART_PERFORMANCE_QA_AUDIT.md) | Chart capability inventory, rendering findings, performance evidence, CI and test coverage |
| 04 | [Directive traceability matrix](04_DIRECTIVE_TRACEABILITY_MATRIX.md) | Every directive requirement → status → evidence → package |
| 05 | [Target information architecture](05_TARGET_INFORMATION_ARCHITECTURE.md) | Groups, phone bar, 30 workspaces mapped to existing surfaces, route strategy, interaction model |
| 06 | [Design system specification](06_DESIGN_SYSTEM_SPEC.md) | FOT Obsidian tokens with measured contrast, type scale, window classes, components, state matrix, provenance, formatting, motion |
| 07 | [Historical intelligence architecture](07_HISTORICAL_INTELLIGENCE_ARCHITECTURE.md) | Dataset catalog, knowledge ledger (T1–T7), 15-step orchestrator, statistics suite, applicability interface, adaptive strategy design |
| 08 | [Master roadmap](08_MASTER_ROADMAP.md) | 39 packages in 8 tracks, dependency graph, waves with exit gates, critical path, risks |
| 09 | [Prompt standard](09_PROMPT_STANDARD.md) | 20-section template, Global Preamble, re-baselining, Evidence Report template |
| 10 | [QA framework](10_QA_FRAMEWORK.md) | Verification types, device matrix, per-workspace matrix, performance budgets, accessibility criteria, certification record |
| 11 | [Decisions required](11_DECISIONS_REQUIRED.md) | V5-DEC-01 to 07 with recommended defaults; D13 items touched and how packages stay neutral |
| — | [Prompt pack](prompts/README.md) | 39 implementation prompts (G, D, N, C, H, R, W, Q) |

## How to use this

1. **Owner review.** Read this page, `08` (roadmap) and `11` (decisions). Approve the roadmap or request changes, and answer the V5 decisions (each has a recommended default).
2. **Start Wave 0** (no decision needed): G01 (visual regression gate), G02 (performance harness), R01 (consolidate duplicate engines), H01 (dataset catalog and file import). Each runs in parallel.
3. **Issue one prompt at a time**: Global Preamble (`09 §3`) + the package prompt re-baselined on the day (`09 §4`) + the Evidence Report template (`09 §5`). One package, one pull request.
4. **Close each wave on its exit gate** (`08 §4`) before starting packages that depend on it.

## Verification of this deliverable

| Check | Result |
|---|---|
| Guard scans `tools/phase2…24/scan_*.py` and `verify_artifacts.py`, `fot-p1/tools/validate_p1.py` | Re-run after adding this folder; results in the delivery PR description |
| `python3 tools/v5/contrast_check.py` | PASS (all unified text roles ≥ 4.5:1; legacy failures listed) |
| Mermaid diagrams in `07` and `08` | Rendered without error |
| Code references | Each cited file and line was re-checked against `b61b08d` while writing. Prompts must still be re-baselined before issue (`09 §4`) |
| Gradle build and tests | NOT RUN: no code changed, and this container has no Android SDK |

## Product boundary (unchanged)

Research and simulated paper trading only; no live or brokerage execution. The deterministic Risk Engine has final veto (exact PASS only). Synthetic data is never labelled live. No promotion without explicit human approval. No probability of profit. All 20 D13 decisions remain UNDECIDED.

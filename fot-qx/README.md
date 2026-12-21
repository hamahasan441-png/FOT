# FOT QX — Autonomous Quantitative Intelligence System

**Status:** PARTIAL IMPLEMENTATION STARTED / BUILD AND DEVICE VERIFICATION PENDING. **Date:** 2026-12-20 (UTC). **Scope:** Android-standalone, research and paper-trading only. **Base:** `main` at the time this documentation branch was created.

## Source and owner intent

Source conversation: https://chatgpt.com/share/6b284dc1-7870-83eb-a9d0-f6ee7ab9273e

The user wants a chart-first Android app with a conversational Master Brain; manual provider/model selection; real, provenance-checked historical and live market data where legally and technically available; visual footprint/delta/volume profile/big trades; autonomous, evidence-based strategy/indicator/template discovery; reproducible scientific validation; persistent task state; no mandatory PC, Docker, VPS, or external FOT server.

**کورتە:** ئەم بەڵگەنامانە پلانی FOT QX ـن. مێشکەکان بە سیستەمی یەکگرتوو کار دەکەن، داتای ڕاستەقینە لە خەمڵاندن جیا دەکرێتەوە، ستراتیژییەکان بە بەڵگە تاقی دەکرێنەوە و هەموو قۆناغەکان لە Android پاشەکەوت دەبن.

## Mandatory preservation and quality gate

Read [07 — Preservation and intelligence gates](07_PRESERVATION_AND_INTELLIGENCE_GATES.md) before any changes. Run the additive [source-preservation guard](../tools/qx/check_preservation.py) on the reviewed baseline. Do not equate preservation with behavioral parity: existing and new tests must also pass.

## Current plan revision — 67 logical roles (v2)

The 67-role catalogue and expanded specifications below are authoritative for the QX target. One Master + 66 specialist roles; eight domain groupings and seven conceptual layers. QX-00 has started with a preliminary inventory, not completed. Earlier 01/02 are retained as foundational context. The exact historical 1–52 names were not available verbatim; 03 reconciles their recovered capabilities into stable IDs.

- [03 — 67-role registry](03_BRAIN_REGISTRY_67.md) and [machine-readable registry](brain_registry_v2.json)
- [04 — Product/UI/data specification](04_PRODUCT_UI_DATA_SPEC.md)
- [05 — Execution backlog v2 and gates](05_EXECUTION_BACKLOG_V2.md)
- [QX-00 initial audit evidence](QX-00_INITIAL_AUDIT.md)
- [06 — Claude Code kickoff directive](06_CLAUDE_START_PROMPT.md)

## Documents

1. [01_BRAIN_ARCHITECTURE_BLUEPRINT.md](01_BRAIN_ARCHITECTURE_BLUEPRINT.md) — Master Brain + 8 domain intelligences; strict data, decision and evidence contracts; Android operating model; module-reuse map.
2. [02_DELIVERY_ROADMAP.md](02_DELIVERY_ROADMAP.md) — dependency-ordered packages, acceptance tests, migration and release gates.

## Relationship to existing FOT

This is **an additive architecture and integration plan**, not a rewrite or a claim that the features are already implemented.

- Existing V5 plan: [fot-v5/08_MASTER_ROADMAP.md](../fot-v5/08_MASTER_ROADMAP.md). Preserve its working packages, engineering rules and decisions.
- Current built subsystems worth reusing: `core/autonomous`, `core/p23`, `core/strategy`, `core/charts`, `core/marketdata`, `core/database`, `core/security`, `feature/autonomous`, `feature/workspace`, `feature/settings`.
- V5 evidence: dataset catalog H01/H02, event-level replay H03, R01–R06 research/validation/evidence, unified terminal N03, layout restoration N05. These are **code/evidence claims**, not proof of deployed licensed live feeds.
- On 2026-12-20 PR #25 (C03/R07) was **open/draft**, not in `main` at the initial audit. Check its merge status before doing overlapping chart/strategy-governance work.
- The repository contains older `services/` helpers. FOT QX must **not require** running them: user-selected remote AI and market-data APIs may be contacted directly from Android where terms and security allow, and all research/checkpoint persistence must work locally.
- The README and historical planning documents may describe older phases; verify current code/commits before claiming completeness.

## Non-negotiable invariants

1. No live-money/broker order execution. Paper trading and research only; Risk Engine retains a deterministic veto.
2. No fabricated footprint, delta, DOM, liquidity, institutional flow, win probabilities or live data. The UI distinguishes `GENUINE`, `INFERRED`, `APPROXIMATED`, `SYNTHETIC`, `UNAVAILABLE` and `STALE`.
3. Never present uncalibrated model confidence as probability of trade success.
4. Untouched holdout; point-in-time controls; cost/spread/slippage treatment; multiple-testing records; reproducibility; fail-closed data gates.
5. The user chooses each active AI provider/model. No silent fallback, route change, promotion or strategy replacement.
6. APIs and credentials are BYO: no assumed provider keys, commercial entitlements or 100% tick coverage.
7. Runs survive activity recreation/process death from checkpoints. Android cannot guarantee an indefinitely running job while forcibly stopped; resume deterministically on next permitted launch.
8. Keep the existing V5 navigation, chart, store, test and accessibility framework. No duplicate engines.
9. Respect owner decision **V5-DEC-08**: do not reintroduce screenshot tests or baselines. Continue unit, integration, semantics, instrumentation and performance tests.
10. No completed-percentage claims without a verified requirement-to-code-to-test matrix and real device evidence.

## Initial runtime implementation

See [QX-01 initial runtime evidence](QX-01_INITIAL_RUNTIME_EVIDENCE.md). At the owner's request, an opt-in core/UI slice and a fixed-model gateway boundary were added to this draft branch. The full QX-00 audit and QX-01/QX-02 exit gates remain incomplete. No merge or release; verify CI and device tests before approving further runtime delivery.

## Consolidated master integration

See [08 — Master integration and acceptance](08_MASTER_INTEGRATION_ACCEPTANCE.md) for the current integrated branch scope, twenty engineering responsibilities and package-specific remaining gates. Earlier delivery documents are historical snapshots, not current completion claims.

# FOT — P1 Product Foundation, System Blueprint & Integration Master Plan

**Status: P1 COMPLETE FOR OWNER REVIEW — NOT APPROVED — PHASE 2 NOT AUTHORIZED**

FOT is an adaptive, AI-assisted quantitative market-intelligence and signal platform. It is **not** a live trading bot. No real-money order execution exists anywhere in the design. Broker mode and broker provider remain **UNDECIDED**.

## FOT 0.4.0 today

The app has three screens (Chart, Research, Settings), with Master AI as a sheet over each of them. It runs on the phone alone, does
research and paper trading only, and asks the AI provider of the owner directly. The plans and phases below are history.

| Read | For |
|---|---|
| [Three screens and live research](fot-qx/integration/PHASE11_THREE_SCREENS.md) and [conversation](fot-qx/integration/PHASE11_MASTER_AI_CONVERSATION.md) | What the owner sees |
| [Research mission](fot-qx/integration/PHASE08_RESEARCH_MISSION.md) and [validation design](fot-qx/integration/PHASE09_VALIDATION_DESIGN.md) | How a sentence becomes a tested rule |
| [Data sources](fot-qx/integration/PHASE04_SOURCE_DECISIONS.md) | Which data is used, and why |
| [A strategy that changes between tests](fot-qx/integration/PHASE09_EVOLVING_WALK_FORWARD.md) | How failures lead to changes, and what that brought on real prices |
| [JForex and binary options](fot-qx/integration/PHASE08_BROKER_COMPATIBILITY.md) | What was measured, and why neither is connected |
| [JForex bridge](services/jforex_bridge/README.md) | Live Dukascopy prices through Termux on the same phone, optional |
| [The 67 roles](fot-qx/integration/PHASE07_CAPABILITIES.md) | What stands behind each role |
| [Scenarios, weekly limit, strategy files](fot-qx/integration/PHASE14_SCENARIOS_AND_SAFETY.md) | The newest work, what it brought on real prices, and its limits |
| [The paper desk](fot-qx/integration/PHASE15_PAPER_DESK.md) | Ten strategies on one simulated account, also with the app closed |
| [Precision](fot-qx/integration/PHASE16_PRECISION.md) | What a result proves, when FOT says "I don't know", and the exam for Master AI |
| [School studies](fot-qx/integration/SCHOOL_STUDIES.md) | Choose a school, compare long and simulated short rules and explore variants in Master AI |
| [The researcher](fot-qx/integration/PHASE17_RESEARCHER.md) | How FOT chooses its own questions at night, its limits, and what it found on real prices |
| [The autopilot](docs/AUTOPILOT.md) | One idea and one permission for many nights of research, and the engines that FOT finds |
| [SNRZ on several bar sizes](docs/SNRZ.md) | The rules, the template, live signals that stay, and what eleven months of real prices said about them |
| [Signing with the owner's key](tools/signing/README.md) | How an update keeps the data, and how a backup carries it to a new installation |
| [Verification and release build](fot-qx/integration/PHASE13_VERIFICATION.md) | What is tested, and what is not |
| [Final acceptance](FOT_FINAL_ACCEPTANCE.md) | Which build was checked, how, and what is still open |
| [Evaluation of Master AI](FOT_AGENT_EVALUATION.md) and [integration evidence](FOT_INTEGRATION_EVIDENCE.md) | How the model uses tools; what came from ideas of other projects and what was measured |
| [Execution state](FOT_EXECUTION_STATE.json), [capabilities](FOT_CAPABILITY_MATRIX.json), [defects](FOT_DEFECT_REGISTER.json), [upstream audit](FOT_UPSTREAM_AUDIT.json) | The same facts for programs |

## Start here

| Document | Contents |
|---|---|
| [P1 handoff and index](fot-p1/16_P1_HANDOFF_AND_INDEX.md) | Executive summary, all deliverables, traceability, decisions, risks, unverified items, next action |
| [D15 — Independent completeness review](fot-p1/15_D15_Independent_Completeness_Review.md) | Review scorecard, closure log, 22-question final gate, verdict |
| [D01 — Product vision and scope](fot-p1/01_D01_Product_Vision_and_Scope.md) | Product boundary, users, outcomes, no-live rule, assumptions |
| [D02 — Requirements register](fot-p1/02_D02_Requirements_Register.md) | 245 requirements with status, owner, design/test/phase links |
| [D03 — System architecture](fot-p1/03_D03_System_Architecture.md) | Subsystems, interfaces, deployment, offline-first design |
| [D04 — AI cognitive architecture](fot-p1/04_D04_AI_Cognitive_Architecture.md) | 14 AI roles, routing, validation, critic, fallbacks |
| [D05 — Trading intelligence specification](fot-p1/05_D05_Trading_Intelligence_Specification.md) | Signal lifecycle, TradePlan, risk gates, virtual orders, replay |
| [D06 — Institutional chart specification](fot-p1/06_D06_Institutional_Chart_Specification.md) | 36 chart capabilities, renderer-neutral contracts |
| [D07 — UX/UI design specification](fot-p1/07_D07_UX_UI_Design_Specification.md) | 25 screen specs, navigation, states, accessibility, visual identity |
| [D08 — Integration master plan](fot-p1/08_D08_Integration_Master_Plan.md) | 33 integrations × 20 fields, provider research, licences |
| [D09 — Data architecture](fot-p1/09_D09_Data_Architecture.md) | 32 entities, provenance, retention, backup, replay |
| [D10 — Security and reliability](fot-p1/10_D10_Security_and_Reliability_Specification.md) | Six-layer no-live enforcement, credentials, egress, kill switches |
| [D11 — Testing and acceptance](fot-p1/11_D11_Testing_and_Acceptance_Plan.md) | 26 acceptance scenarios, test taxonomy, NFR targets |
| [D12 — Implementation roadmap](fot-p1/12_D12_Implementation_Roadmap.md) | 14 phases, exit gates, dependency order |
| [D13 — Unresolved decisions](fot-p1/13_D13_Unresolved_Decisions_Register.md) | 20 UNDECIDED items with options and recommendations (not approved) |
| [D14 — Traceability matrix](fot-p1/14_D14_Traceability_Matrix.md) | 245/245 requirements mapped; reverse coverage checks |

## Registers and diagrams

- [Requirements register](fot-p1/registers/requirements_register.csv) · [JSON](fot-p1/registers/requirements.json)
- [Traceability matrix](fot-p1/registers/traceability_matrix.csv)
- [Screens](fot-p1/registers/screens.json) · [Chart capabilities](fot-p1/registers/chart_capabilities.json) · [Entities](fot-p1/registers/entities.json) · [Integrations](fot-p1/registers/integration_inventory.json) · [Test scenarios](fot-p1/registers/test_scenarios.json) · [Decisions](fot-p1/registers/decision_register.json)
- [Register summary](fot-p1/registers/register_summary.md)
- [Diagram sources](fot-p1/diagrams/README.md) — 14 Mermaid files plus README

## Visual design

**FOT — UI System and Workspace Mockups** — [open design artifact](/#artifact=01a27c1a-f69e-7401-9e66-d3a5c83b3a44)

Nine editable boards: visual identity, components and states, phone SCR-01, tablet SCR-02, phone SCR-02 Plan tab, phone SCR-06, phone SCR-07, tablet SCR-17, tablet SCR-22. The other 19 screens have full written specifications in D07 but no artboards yet. The artifact was read structurally; it was **not rendered to an image** in P1, so visual quality and device fit are not verified.

## Counts at P1 closure

| Item | Count |
|---|---:|
| Requirements | 245 (CONFIRMED 234, RECOMMENDED 4, UNDECIDED 3, ASSUMPTION 2, EXTERNAL DEPENDENCY 1, BLOCKED 1) |
| Acceptance scenarios | 26 |
| Unresolved decisions | 20 (all UNDECIDED) |
| Screens | 25 |
| Chart capabilities | 36 |
| Data entities | 32 |
| Integrations | 33 × 20 fields |
| Roadmap phases | 14 |
| Traceability | 245/245 mapped; 0 invalid design-section references |

## Next action

The owner must review D01–D15, answer or explicitly defer the 20 D13 decisions, and provide the blocked ICT/pattern definitions. Phase 2 starts only after written approval. See the [handoff](fot-p1/16_P1_HANDOFF_AND_INDEX.md) for the review checklist and the full list of unverified items.

## Phase 2 — Android Foundation and Visual Design System (merged)

Phase 2 was executed on branch `feat/p2-android-foundation-design-system` from `main` at P1 merge `de9dbaf`. The PR is left open for owner review; Phase 3 has **not** been started. All 20 D13 decisions remain **UNDECIDED**.

| Phase 2 artifact | Location |
|---|---|
| Phase 2 index and status | [fot-p2/README.md](fot-p2/README.md) |
| Implementation report (files, decisions, tests, benchmarks, limitations, commit SHA) | [fot-p2/01_P2_IMPLEMENTATION_REPORT.md](fot-p2/01_P2_IMPLEMENTATION_REPORT.md) |
| Decision impact records (D13-05, D13-08, D13-09, D13-13, baseline, identity, signing) | [fot-p2/02_DECISION_IMPACT_RECORDS.md](fot-p2/02_DECISION_IMPACT_RECORDS.md) |
| Architecture and ADRs | [fot-p2/03_ARCHITECTURE_AND_ADRS.md](fot-p2/03_ARCHITECTURE_AND_ADRS.md) |
| Security foundation and threat model | [fot-p2/04_SECURITY_THREAT_MODEL.md](fot-p2/04_SECURITY_THREAT_MODEL.md) |
| Install identity and registration contract | [fot-p2/05_INSTALL_IDENTITY_AND_REGISTRATION_CONTRACT.md](fot-p2/05_INSTALL_IDENTITY_AND_REGISTRATION_CONTRACT.md) |
| Design system and 25-screen inventory | [fot-p2/06_DESIGN_SYSTEM_AND_SCREEN_INVENTORY.md](fot-p2/06_DESIGN_SYSTEM_AND_SCREEN_INVENTORY.md) |
| Chart renderer spike report | [fot-p2/07_CHART_RENDERER_SPIKE_REPORT.md](fot-p2/07_CHART_RENDERER_SPIKE_REPORT.md) |
| Test and verification report | [fot-p2/08_TEST_AND_VERIFICATION_REPORT.md](fot-p2/08_TEST_AND_VERIFICATION_REPORT.md) |
| Traceability matrix | [fot-p2/09_TRACEABILITY_MATRIX.md](fot-p2/09_TRACEABILITY_MATRIX.md) |
| Rendered UI screenshots (all 25 screens, phone + tablet), design boards, brand icons | [fot-p2/visual/](fot-p2/visual/) |
| Chart spike harness app (not shipped) | [spike/chartbench/](spike/chartbench/) |
| Phase 2 delivery guard scan | `python3 tools/phase2/scan_phase2.py` |
| CI workflow | [.github/workflows/android-ci.yml](.github/workflows/android-ci.yml) |

**Phase 2 summary:** 17-module Android/Kotlin/Compose foundation; design system with `OBSIDIAN_DARK` and `HIGH_CONTRAST` themes; all 25 canonical screens implemented and rendered as phone screenshots, 10 high-fidelity screens plus shell/extra variants at tablet size; Room v2 + migration harness, DataStore preferences, Keystore-backed install identity with `LOCAL_MOCK` registration adapter (`backend NOT_CONFIGURED`, `.invalid` placeholder, zero calls), idempotent outbox + WorkManager, TLS-only API client, redacted diagnostics; chart renderer spike harness built for Vico 3.2.3, MPAndroidChart v3.1.0 and Lightweight Charts 5.4.0. Synthetic data only; no live market data, broker connectivity, real-money execution, real AI decisioning or conventional login. On-device/emulator tests and on-device chart benchmarks were **not** performed (no emulator/device in the build environment) and are reported as NOT TESTED.

## Phase 2.1 — Chart-First Quant Terminal (merged)

Phase 2.1 was executed on branch `feat/p2-1-chart-first-quant-terminal` from `main` at `ca3d32b`. The app now starts on the chart-first **Focus / Workspace** terminal (no conventional login). All 20 D13 decisions remain **UNDECIDED**. Synthetic/demo data only: no live market data, broker connectivity, real-money execution, real AI decisioning or production backend.

| Phase 2.1 artifact | Location |
|---|---|
| Phase 2.1 index and status | [fot-p2.1/README.md](fot-p2.1/README.md) |
| Implementation report | [fot-p2.1/01_P21_IMPLEMENTATION_REPORT.md](fot-p2.1/01_P21_IMPLEMENTATION_REPORT.md) |
| Architecture and ADRs | [fot-p2.1/02_ARCHITECTURE_AND_ADRS.md](fot-p2.1/02_ARCHITECTURE_AND_ADRS.md) |
| Indicators and strategies report | [fot-p2.1/03_INDICATORS_AND_STRATEGIES_REPORT.md](fot-p2.1/03_INDICATORS_AND_STRATEGIES_REPORT.md) |
| Chart, AI, market data, templates, drawings and order flow report | [fot-p2.1/04_CHART_AI_MARKETDATA_TEMPLATES_REPORT.md](fot-p2.1/04_CHART_AI_MARKETDATA_TEMPLATES_REPORT.md) |
| Test and verification report | [fot-p2.1/05_TEST_AND_VERIFICATION_REPORT.md](fot-p2.1/05_TEST_AND_VERIFICATION_REPORT.md) |
| Traceability matrix | [fot-p2.1/06_TRACEABILITY_MATRIX.md](fot-p2.1/06_TRACEABILITY_MATRIX.md) |
| Known limitations and D13 status | [fot-p2.1/07_KNOWN_LIMITATIONS_AND_DECISIONS.md](fot-p2.1/07_KNOWN_LIMITATIONS_AND_DECISIONS.md) |
| Delivery record (git, PR, CI) | [fot-p2.1/08_DELIVERY_RECORD.md](fot-p2.1/08_DELIVERY_RECORD.md) |
| Rendered P2.1 screenshots (8 phone + 4 tablet + shell) | [fot-p2.1/visual/](fot-p2.1/visual/) |
| Phase 2.1 guard scan / artifact verifier | `python3 tools/phase21/scan_phase21.py` · `python3 tools/phase21/verify_artifacts.py` |

**Phase 2.1 summary:** 4 new pure-Kotlin core modules (`:core:indicators` 55 indicators, `:core:strategy` DSL/lifecycle/15-strategy catalog/backtest/walk-forward/SMC/builder, `:core:marketdata` synthetic provider + pipeline + service with strict LIVE-label gating, `:core:intelligence` 17 roles + deterministic local engine + validators); extended `:core:charts` (engine, 15-tool drawing editor, order-flow capabilities, versioned chart templates + session persistence); chart-first Compose Canvas terminal with Focus/Workspace modes, multi-pane layouts, indicators, layers, drawings, replay, table alternative, AI/SMC/order-flow panels, templates manager and visual strategy builder; all 25 canonical P2 screens preserved and reachable. Observed verification: 183 core JVM tests + 139 Android Robolectric tests (0 failures), 12 rendered P2.1 screenshots, debug APKs assemble, lint 0 errors / 29 warnings, guard scans PASS. On-device/emulator tests and on-device benchmarks were **NOT TESTED** (no emulator/device); live data, broker execution, real AI providers, external events and backend are **NOT CONFIGURED** by design.

## Phase 2.2 — Autonomous Quant Intelligence & Strategy Evolution (merged; P2.2.1 hardening in review)

Phase 2.2 was executed on branch `feat/p2-2-autonomous-quant-intelligence` from `main` at `967637ae2529bc972bece3e5ed36bddd96bfd3a5`. It was merged to `main` via PR #4 at merge commit `345c6a36c176e97bbbc50b44d35f283039329eca` (tree `6509c22335441e0f0c441a6da22ff3c8e8e10dff`); main CI run [49852742473](https://github.com/hamahasan441-png/FOT/actions/runs/49852742473) completed `success`. The historical P2.2 reports in `fot-p2.2/` are preserved; P2.2.1 adds clearly marked addenda and new reports in `fot-p2.2.1/`. All 20 D13 decisions remain **UNDECIDED**. Research and simulated paper trading only: no real-money trading, brokerage order execution, live market data, external AI provider or automatic live financial transactions. Synthetic data is never labelled LIVE.

| Phase 2.2 artifact | Location |
|---|---|
| Discovery report | [fot-p2.2/00_DISCOVERY_REPORT.md](fot-p2.2/00_DISCOVERY_REPORT.md) |
| Architecture | [fot-p2.2/01_ARCHITECTURE.md](fot-p2.2/01_ARCHITECTURE.md) |
| Implementation report | [fot-p2.2/02_IMPLEMENTATION_REPORT.md](fot-p2.2/02_IMPLEMENTATION_REPORT.md) |
| Backtest and walk-forward | [fot-p2.2/03_BACKTEST_AND_WALK_FORWARD.md](fot-p2.2/03_BACKTEST_AND_WALK_FORWARD.md) |
| AI learning and failure analysis | [fot-p2.2/04_AI_LEARNING_AND_FAILURE_ANALYSIS.md](fot-p2.2/04_AI_LEARNING_AND_FAILURE_ANALYSIS.md) |
| Template intelligence | [fot-p2.2/05_TEMPLATE_INTELLIGENCE.md](fot-p2.2/05_TEMPLATE_INTELLIGENCE.md) |
| Test and verification report | [fot-p2.2/06_TEST_AND_VERIFICATION_REPORT.md](fot-p2.2/06_TEST_AND_VERIFICATION_REPORT.md) |
| Traceability matrix | [fot-p2.2/07_TRACEABILITY_MATRIX.md](fot-p2.2/07_TRACEABILITY_MATRIX.md) |
| Known limitations | [fot-p2.2/08_KNOWN_LIMITATIONS.md](fot-p2.2/08_KNOWN_LIMITATIONS.md) |
| Delivery record (git, PR, CI) | [fot-p2.2/09_DELIVERY_RECORD.md](fot-p2.2/09_DELIVERY_RECORD.md) |
| Rendered P2.2 screenshots (9 phone + 4 tablet) | [fot-p2.2/visual/](fot-p2.2/visual/) |
| Phase 2.2 guard scan / artifact verifier | `python3 tools/phase22/scan_phase22.py` · `python3 tools/phase22/verify_artifacts.py` |

**Phase 2.2 summary:** new pure-Kotlin `:core:autonomous` module with shared execution kernel, point-in-time access, replay session, Backtest Lab, walk-forward optimizer, market observer, 11-template hypothesis engine, immutable hashed experiment store, failure/success intelligence, learning store, immutable strategy version store with human-approval promotion gate, continuous learning pipeline, 23 bounded deterministic AI roles, adversarial critic, deterministic risk engine, simulated paper trading engine and Template OS/intelligence; new `:feature:autonomous` Quant OS shell with 9 destinations (Live Chart, AI Intelligence, Backtest Lab, Strategy Lab, Template Studio, Learning Center, Paper Trading, History & Reports, Settings) and 4 modes (Focus, Workspace, Research, AI Command Center) sharing the existing chart state; entry button `terminal_open_quant_os` and route `quant-os`; app version `0.2.2-phase2.2-autonomous-quant`. Observed verification at P2.2 delivery: 402 tests (0 failures; 52 in `:core:autonomous`), 13 rendered P2.2 screenshots, debug APKs assemble, lint 0 errors / 29 warnings, Phase 2/2.1/2.2 guards and artifact verifiers PASS. On-device/emulator tests and performance benchmarks were **NOT TESTED** (no emulator/device); live data, broker execution, external AI provider, genuine order flow, macro/cross-asset feeds and backend are **NOT CONFIGURED** by design.

## Phase 2.2.1 — Post-Merge Hardening, Integration & Production-Readiness Audit (in review; PR #5)

Phase 2.2.1 is executed on branch `fix/p2-2-1-integration-hardening` from verified `main` at `345c6a36c176e97bbbc50b44d35f283039329eca`; PR [#5](https://github.com/hamahasan441-png/FOT/pull/5) is open and not auto-merged. It hardens the merged P2.2 implementation without starting P2.3, without live trading, without live data or an external AI provider, and without resolving any D13 decision. All 20 D13 decisions remain **UNDECIDED**.

| Phase 2.2.1 artifact | Location |
|---|---|
| Audit and hardening report | [fot-p2.2.1/00_AUDIT_AND_HARDENING_REPORT.md](fot-p2.2.1/00_AUDIT_AND_HARDENING_REPORT.md) |
| Test and verification report | [fot-p2.2.1/01_TEST_AND_VERIFICATION_REPORT.md](fot-p2.2.1/01_TEST_AND_VERIFICATION_REPORT.md) |
| Traceability matrix | [fot-p2.2.1/02_TRACEABILITY_MATRIX.md](fot-p2.2.1/02_TRACEABILITY_MATRIX.md) |
| Known limitations | [fot-p2.2.1/03_KNOWN_LIMITATIONS.md](fot-p2.2.1/03_KNOWN_LIMITATIONS.md) |
| Delivery record (git, PR, CI) | [fot-p2.2.1/04_DELIVERY_RECORD.md](fot-p2.2.1/04_DELIVERY_RECORD.md) |

**Phase 2.2.1 summary:** fixed risk-engine threshold validation and WARNING approval semantics (`allowWarningEntries` now defaults to `false`; policy versions `fot-risk-engine-2.2.1` and `fot-paper-risk-policy-2.2.1`), paper partial-fill stop/target remainder scheduling, bar-open point-in-time risk sizing, existing-exposure and cost-estimate checks, snapshot semantic validation and template/cost/policy matching (including account identities, high-water mark, daily-start equity, positive position quantity and exposure consistency), actual filled-quantity trade accounting, deterministic experiment IDs/timestamps and pipeline rerun idempotency (fingerprint includes engine/template/candidate strategies/datasets/initial equity/costs/WFO config), frozen-hypothesis enforcement, template import/save built-in/namespace hardening, atomic JSON writes, explicit controller mismatch/error reporting, and audit-follow-up version alignment (`fot-shared-execution-2.2.1`, `fot-walk-forward-2.2.1`, promoted snapshots use the shared risk policy version). Added 24 regression tests including cross-engine parity (Backtest Lab, Replay, Shared kernel, Paper Trading), replay/paper point-in-time checks, restart/corrupt-snapshot recovery and template preservation. Observed verification: 426 tests (0 failures; 74 in `:core:autonomous`), lint 0 errors / 29 warnings, debug APKs assemble, Phase 2/2.1/2.2 guards and artifact verifiers PASS. On-device/emulator tests and performance benchmarks remain **NOT TESTED**; live data, broker execution, external AI provider, genuine order flow, macro/cross-asset feeds and backend remain **NOT CONFIGURED** by design. PR [#5](https://github.com/hamahasan441-png/FOT/pull/5) CI run [49865297217](https://github.com/hamahasan441-png/FOT/actions/runs/49865297217) completed `success` on final code commit `49424c82a11291112d51a0e5fd15b13fe7551828`; human review and merge remain required. Verdict: **CONDITIONAL GO** (human review pending; device/performance validation not tested).

## Phase 2.3 — Quant Research, Multi-Agent Intelligence & Multi-Exchange Data Infrastructure (in review; PR #8)

Phase 2.3 is executed on branch `feat/p2-3-quant-ai-market-data-infrastructure` from verified `main` at `ad678c6ef0246329771e20c169286623e477367a` (PR #7 merged; post-merge main CI run `49982400577` succeeded). It preserves all P1–P2.2.2.1 functionality, screens, engines, records and D13 decisions (20/20 remain **UNDECIDED**). Research and simulated paper trading only: no live brokerage order submission, no real-money execution, no hidden credential collection, and the deterministic Risk Engine retains final veto.

| Phase 2.3 artifact | Location |
|---|---|
| Canonical state | [fot-p2.3/00_CANONICAL_STATE.md](fot-p2.3/00_CANONICAL_STATE.md) |
| Integration architecture | [fot-p2.3/01_INTEGRATION_ARCHITECTURE.md](fot-p2.3/01_INTEGRATION_ARCHITECTURE.md) |
| Vibe-Trading architecture review | [fot-p2.3/02_VIBE_TRADING_ARCHITECTURE_REVIEW.md](fot-p2.3/02_VIBE_TRADING_ARCHITECTURE_REVIEW.md) |
| VectorBT research adapter | [fot-p2.3/03_VECTORBT_RESEARCH_ADAPTER.md](fot-p2.3/03_VECTORBT_RESEARCH_ADAPTER.md) |
| Bitfinex Go adapter | [fot-p2.3/04_BITFINEX_GO_ADAPTER.md](fot-p2.3/04_BITFINEX_GO_ADAPTER.md) |
| OpenRouter gateway | [fot-p2.3/05_OPENROUTER_GATEWAY.md](fot-p2.3/05_OPENROUTER_GATEWAY.md) |
| Dukascopy integration | [fot-p2.3/06_DUKASCOPY_INTEGRATION.md](fot-p2.3/06_DUKASCOPY_INTEGRATION.md) |
| Shared market-data contract | [fot-p2.3/07_SHARED_MARKET_DATA_CONTRACT.md](fot-p2.3/07_SHARED_MARKET_DATA_CONTRACT.md) |
| Agent tool and skill registry | [fot-p2.3/08_AGENT_TOOL_AND_SKILL_REGISTRY.md](fot-p2.3/08_AGENT_TOOL_AND_SKILL_REGISTRY.md) |
| Security and integrity | [fot-p2.3/09_SECURITY_AND_INTEGRITY.md](fot-p2.3/09_SECURITY_AND_INTEGRITY.md) |
| Test and acceptance evidence | [fot-p2.3/10_TEST_AND_ACCEPTANCE_EVIDENCE.md](fot-p2.3/10_TEST_AND_ACCEPTANCE_EVIDENCE.md) |
| Limitations and NOT CONFIGURED | [fot-p2.3/11_LIMITATIONS_AND_NOT_CONFIGURED.md](fot-p2.3/11_LIMITATIONS_AND_NOT_CONFIGURED.md) |
| Delivery record (git, PR, CI) | [fot-p2.3/12_DELIVERY_RECORD.md](fot-p2.3/12_DELIVERY_RECORD.md) |
| Phase 2.3 guard scan / artifact verifier | `python3 tools/phase23/scan_phase23.py` · `python3 tools/phase23/verify_artifacts.py` |

PR [#8](https://github.com/hamahasan441-png/FOT/pull/8) targets `main` (open, no auto-merge). On code commit `474d9e3dd919b633b1fa00ccc09c952147823221`, PR CI run [49997971104](https://github.com/hamahasan441-png/FOT/actions/runs/49997971104) and push CI run [49997964020](https://github.com/hamahasan441-png/FOT/actions/runs/49997964020) completed `success`; an earlier run failed on a concrete placeholder URL in the UI guard scan and was fixed in that commit. Human review and merge remain owner-only.

**Phase 2.4 / V4 current-state addendum (2026-12-17):** V4 agent intelligence (PR #11) was first merged into `feat/v3-intelligence-evolution` at merge commit `cc392417922dc0827da91b280da35576477eae5f` (head `dc54f31`). PR #12 then merged `integration/v4-main-hardening` into `main` at merge commit `fb66eed2745b289f5d9856e1cffc39b33e7f88e4`, so V4 and the earlier freshness/byte-limit/allowlist hardening are now on `main`; main CI run [50124244093](https://github.com/hamahasan441-png/FOT/actions/runs/50124244093) completed `success` on that exact merge commit. Later post-merge hardening (final paper-entry risk gate, snapshot-bound Risk Audit, bounded ToolRegistry JSON serialization, caller/allowlist audit and CI governance review) is in PR [#13](https://github.com/hamahasan441-png/FOT/pull/13) on branch `freebuff/fe231914a2119a1df2e35e15` (code commit `81f2a0c`; not merged); PR CI run [50155521972](https://github.com/hamahasan441-png/FOT/actions/runs/50155521972) completed `success` on that commit with all workflow steps green. FOT remains research and paper simulation only; no live broker or real-money execution exists. See [fot-v4/12_CURRENT_STATE_ADDENDUM.md](fot-v4/12_CURRENT_STATE_ADDENDUM.md) for the earlier candidate state and [fot-v4/13_POST_MERGE_RISK_CLOSURE.md](fot-v4/13_POST_MERGE_RISK_CLOSURE.md) for this closure work.

**Phase 2.3 summary:** new `:core:p23` pure-Kotlin contracts and `:services:gateway` Kotlin/JVM server-side OpenRouter gateway (dynamic model discovery/capability routing, fail-closed privacy flags, structured output, bounded retries/fallback, request/cost budgets, token cost monitor, audit, HTTP auth and body bounds); shared canonical market-data contract/router/quality engine with synthetic bridge and explicit provider selection (no silent merge or fallback); offline Dukascopy BI5 ingestor (ticks `>IIIff`, candles `>IIIIIf`, chunked resume, SHA-256, UTC, JSON/CSV/optional Parquet, quality manifest, license-gated network BLOCKED); Bitfinex Go public-data-only adapter (official `bitfinex-api-go` REST + Gorilla WebSocket public WS v2, reconnect, book consistency, quality; live NOT CONFIGURED/NOT TESTED); optional VectorBT 1.2.2 isolated Python worker + Kotlin adapter/translator/parity comparator (mock verified, unsupported features UNSUPPORTED, real parity INCONCLUSIVE); Vibe-Trading-inspired 24-tool typed registry, 9 specialists, Run Cards, validated research memory, independent critic and Autonomous Master Trader with separate confidence dimensions and Risk Engine veto; embedded Integrity Guardian with atomic persistence, backups, quarantine and human-authorized rollback; Android Research & Data destination (10th destination) with honest provider status, data-source selection, gateway URL configuration (token memory-only, OpenRouter key server-side only), budget/model status, Master Trader report, Run Cards and warnings. Observed implementation-time verification: 23 `:core:p23` tests, 10 gateway tests, 11 Dukascopy Python tests, 7 VectorBT worker tests, 11 Bitfinex Go tests, 24 targeted Android P2.2/P2.3 tests (all 0 failures), Phase 2.2 guard PASS and Phase 2.3 scan/artifact verifier PASS. External providers remain honest: OpenRouter/gateway NOT CONFIGURED, Dukascopy network and JForex BLOCKED, Bitfinex live NOT CONFIGURED/NOT TESTED, VectorBT real parity INCONCLUSIVE, Android worker transport NOT CONFIGURED. Device/emulator tests and performance measurements are **NOT TESTED**. PR link, commit SHAs and GitHub CI result are recorded in [fot-p2.3/12_DELIVERY_RECORD.md](fot-p2.3/12_DELIVERY_RECORD.md).

## V5 — Extended Master Directive: audit, roadmap and implementation prompt system (planning; for owner review)

**Current state note (2026-12-18):** PR [#13](https://github.com/hamahasan441-png/FOT/pull/13) has since been merged into `main` (merge commit `b61b08d`). The Phase 2.4 paragraph above, which says "not merged", describes the state on 2026-12-17 and is kept as a historical record.

V5 audits the whole product (four navigation shells, two token systems, research engines, charts, QA) against the Extended Master Directive. It maps the directive's 30 target workspaces onto existing surfaces (29 exist in some form; only the Historical Intelligence Center is new) and defines a 39-package dependency-aware roadmap with one 20-section implementation prompt per package. The audit changed no product code.

**V5 implementation status (2026-12-18):** the owner approved starting Wave 0 and accepted all recommended defaults in `11_DECISIONS_REQUIRED.md` (V5-DEC-01 to 07 are now DECIDED; the 20 D13 decisions remain UNDECIDED). Wave 0 package **G01 (visual regression gate)** was merged via PR #15 (`main` at `cc9b585`): Roborazzi baselines are committed under `app/src/test/screenshots/` (741 PNGs, 17-entry window/font matrix on the terminal, Quant OS and Institutional screenshot tests), CI runs `verifyRoborazziDebug` instead of recording, failure uploads diff images, and a manual `workflow_dispatch` input `record_baselines=true` records baselines as an artifact without pushing. Wave 0 package **G02 (performance measurement harness)** is implemented on the Review branch: new `:benchmark` Macrobenchmark module (cold/warm start, terminal pan/zoom 100 gestures, workspace switch, Backtest Lab run-to-result), baseline-profile generator, report-only JVM chart-layer micro-benchmark at 600 bars (time, allocated bytes, allocation count), gated `androidx.tracing` sections (`FotChartDraw`, `FotChartLayerBuild`, `FotReplayStep`; debug and benchmark build types only), debug-only JankStats logcat reporting (tag `FotJankStats`), Gradle Managed Device `pixel6Api35` configuration, and `tools/v5/perf_report.py` reading `tools/v5/perf_budgets.json` (values from `10 §4`) in report-only mode. CI builds `:benchmark` and runs the JVM micro-benchmark; the device smoke is an optional manual dispatch labelled **EMULATOR — NOT ACCEPTANCE**. Emulator chart pan/zoom, Backtest Lab and workspace-switch numbers are labelled **EMULATOR — NOT ACCEPTANCE**; physical-device acceptance remains Q02 and V5-DEC-05. See [fot-v5/delivery/G02_PERFORMANCE_HARNESS.md](fot-v5/delivery/G02_PERFORMANCE_HARNESS.md) and the G02 draft PR. No performance fixes were made. Later packages start only after G02 is reviewed and merged.

| Document | Link |
|---|---|
| Index and headline findings | [fot-v5/README.md](fot-v5/README.md) |
| Product and visual audit | [fot-v5/01_PRODUCT_AND_VISUAL_AUDIT.md](fot-v5/01_PRODUCT_AND_VISUAL_AUDIT.md) |
| Intelligence and research audit | [fot-v5/02_INTELLIGENCE_AND_RESEARCH_AUDIT.md](fot-v5/02_INTELLIGENCE_AND_RESEARCH_AUDIT.md) |
| Directive traceability matrix | [fot-v5/04_DIRECTIVE_TRACEABILITY_MATRIX.md](fot-v5/04_DIRECTIVE_TRACEABILITY_MATRIX.md) |
| Master roadmap | [fot-v5/08_MASTER_ROADMAP.md](fot-v5/08_MASTER_ROADMAP.md) |
| Prompt standard and prompt pack | [fot-v5/09_PROMPT_STANDARD.md](fot-v5/09_PROMPT_STANDARD.md) · [fot-v5/prompts/](fot-v5/prompts/README.md) |
| QA framework | [fot-v5/10_QA_FRAMEWORK.md](fot-v5/10_QA_FRAMEWORK.md) |
| Decisions required | [fot-v5/11_DECISIONS_REQUIRED.md](fot-v5/11_DECISIONS_REQUIRED.md) |
| G01 delivery record (visual regression gate) | [fot-v5/delivery/G01_VISUAL_REGRESSION_GATE.md](fot-v5/delivery/G01_VISUAL_REGRESSION_GATE.md) |
| G02 delivery record and evidence (performance measurement harness) | [fot-v5/delivery/G02_PERFORMANCE_HARNESS.md](fot-v5/delivery/G02_PERFORMANCE_HARNESS.md) · [fot-v5/delivery/evidence/G02/](fot-v5/delivery/evidence/G02/) |
| Contrast checker | `python3 tools/v5/contrast_check.py` |

**Importing a historical file (V5 H01):** Research → Data → "Import historical file". Choose the licence and data kind (both required, no default), then pick a CSV (timestamp + OHLC, optional volume; or bid/ask quotes; or trades). The import is checked, quality-reported, fingerprinted and stored under the app's private `files/fot/datasets/v1/`. Re-importing the same content returns the existing dataset. See [fot-v5/delivery/H01_EVIDENCE.md](fot-v5/delivery/H01_EVIDENCE.md).

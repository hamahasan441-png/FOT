# FOT — Phase 2.1: Chart-First Quant Terminal

**Status: PHASE 2.1 COMPLETE FOR OWNER REVIEW — PR OPEN — NOT MERGED — D13 DECISIONS REMAIN UNDECIDED**

Phase 2.1 turns the Phase 2 Android foundation into a chart-first quant terminal. The app opens directly on the shared **Focus / Workspace** chart terminal (no conventional login). Every analytical surface is labelled **SYNTHETIC DEMO** and unavailable integrations are marked **NOT CONFIGURED**.

**Scope boundary:** synthetic/demo data only. No live market data, broker connectivity, real-money execution, real AI decisioning, or production backend. All 20 D13 decisions remain **UNDECIDED**.

## Phase 2.1 artifact index

| Artifact | Location |
|---|---|
| Implementation report | [01_P21_IMPLEMENTATION_REPORT.md](01_P21_IMPLEMENTATION_REPORT.md) |
| Architecture and ADRs | [02_ARCHITECTURE_AND_ADRS.md](02_ARCHITECTURE_AND_ADRS.md) |
| Indicators and strategies report | [03_INDICATORS_AND_STRATEGIES_REPORT.md](03_INDICATORS_AND_STRATEGIES_REPORT.md) |
| Chart, AI, market data, templates, drawings and order flow report | [04_CHART_AI_MARKETDATA_TEMPLATES_REPORT.md](04_CHART_AI_MARKETDATA_TEMPLATES_REPORT.md) |
| Test and verification report | [05_TEST_AND_VERIFICATION_REPORT.md](05_TEST_AND_VERIFICATION_REPORT.md) |
| Traceability matrix | [06_TRACEABILITY_MATRIX.md](06_TRACEABILITY_MATRIX.md) |
| Known limitations and decision register status | [07_KNOWN_LIMITATIONS_AND_DECISIONS.md](07_KNOWN_LIMITATIONS_AND_DECISIONS.md) |
| Delivery record (git, PR, CI) | [08_DELIVERY_RECORD.md](08_DELIVERY_RECORD.md) |
| Rendered P2.1 screenshots (phone + tablet) | [visual/](visual/) |
| Phase 2.1 guard scan | `python3 tools/phase21/scan_phase21.py` |
| Phase 2.1 artifact verifier | `python3 tools/phase21/verify_artifacts.py` |
| CI workflow | [.github/workflows/android-ci.yml](../.github/workflows/android-ci.yml) |

P1 artifacts remain in [fot-p1/](../fot-p1/) and P2 artifacts remain in [fot-p2/](../fot-p2/); both are preserved unchanged in content.

## What Phase 2.1 adds

- **Four new pure-Kotlin/JVM core modules:** `:core:indicators` (55 causal indicators), `:core:strategy` (typed DSL, lifecycle guard, 15-strategy catalog, backtest engine, walk-forward, SMC evidence, visual builder model), `:core:marketdata` (synthetic provider, not-configured live provider, normalization/quality, pipeline, service, file candle store), `:core:intelligence` (17 role contracts, deterministic local engine, structured-output validator).
- **Extended `:core:charts`:** chart engine (chart types, layouts, panes, transformations, saved layouts, inspection), drawing system (15 tools, editor with undo/redo, lock/hide, labels, colour tokens), order-flow capability model (OHLCV approximation vs NOT AVAILABLE vs NOT CONFIGURED), template system (5 built-in examples, validation, schema migration, export/import, user template protection, session persistence).
- **Chart-first terminal UI:** `TerminalController`, Canvas `ChartPaneView`, `ChartTerminalScreen` (global header, toolbar, layers panel, drawing toolbar, Focus mode, Workspace mode with dockable panels, immersive mode, table alternative), 10 terminal panels, `ChartTemplatesScreen`, `StrategyBuilderScreen`.
- **Navigation:** `terminal` is the start destination; bottom bar / rail “Workspace” opens it in Workspace mode. All 25 canonical P2 screens stay reachable (preserved `workspace`/`chart` routes plus More catalogue). New routes `chart-templates` and `strategy-builder`.
- **Tests and artifacts:** core module tests, controller/UI/navigation tests, 12 rendered P2.1 screenshots, guard scripts, CI workflow update and these docs.

See [01_P21_IMPLEMENTATION_REPORT.md](01_P21_IMPLEMENTATION_REPORT.md) for details and [08_DELIVERY_RECORD.md](08_DELIVERY_RECORD.md) for the exact commit/PR/CI status.

# FOT P2.2 — Known Limitations

## 1. Data and providers (NOT CONFIGURED)

- Live market data: NOT CONFIGURED. Only synthetic demo fixtures and caller-supplied historical OHLCV are supported. Synthetic data is never labelled LIVE.
- Brokerage and real-money execution: DISABLED BY DESIGN. No brokerage SDK, order routing, credentials or live execution path exists.
- External AI provider: NOT CONFIGURED. All 23 roles are deterministic rule-based engines; no external model is called and no credentials exist in the app or repository.
- Genuine order-flow, tick, order-book, macro, external-event and cross-asset live feeds: NOT CONFIGURED. OTC Forex volume/order-book data is not fabricated.
- Backend and cloud sync: NOT CONFIGURED. All P2.2 stores are local JSON files under `files/fot/p2.2/`.
- Tick replay: not implemented; only candle replay exists.

## 2. Research and statistics

- Synthetic series are short (240 H1 bars by default). Walk-forward and hypothesis experiments often return `INCONCLUSIVE` or `REJECTED`; this is honest, not a defect.
- Metrics are diagnostic on synthetic data. Sharpe/Sortino/Calmar annualization on short synthetic series is approximate. OHLC bars cannot prove intrabar order; stop-first ambiguity is flagged.
- Regime classification, readability score, resource units and template compatibility are deterministic heuristics, not measured market facts or device benchmarks.
- Failure and success intelligence are rule-based heuristics. Root cause can be `ROOT_CAUSE_UNKNOWN`; correlation is not presented as causation.
- Hypothesis templates are 11 pre-registered questions; free-form hypothesis generation is not implemented.
- Monte Carlo is a deterministic bootstrap of OOS trade R multiples; it is not a full path simulation.

## 3. Strategy evolution and approval

- The continuous learning pipeline stops at `PAPER_FORWARD_TESTED` and never promotes. Human approval and promotion require explicit UI actions and the exact confirmation phrase in the version store.
- Strategy Lab UI supports creating draft versions, submitting candidates, rejecting, recording human approval and promoting approved versions. It does not provide manual forms to attach arbitrary backtest/WFO/OOS/paper evidence; evidence is recorded by the pipeline and core store.
- Rollback history is stored, but automatic rollback of the active strategy pointer is only available through the core store API, not a dedicated UI action.

## 4. Template OS

- Template Studio UI covers library, apply, history, undo/rollback, restore defaults, evaluation, comparison, recommendations, AI drafts and apply/discard. Create/edit/duplicate/delete/import/export remain in the preserved P2.1 `ChartTemplatesScreen` (linked as "Template editor").
- Template evaluation measures the supplied strategy on the supplied series; templates configure visuals/layout only and do not change strategy rules.
- Readability and resource consumption are heuristic proxies, not measured FPS, memory or battery.

## 5. Paper trading

- Simulated only. Fills, partial fills, costs and P&L are simulated on synthetic data; they are not broker-confirmed.
- Risk policy values are defaults in the engine; there is no user-editable risk policy form in the UI.
- Paper sessions are bound to symbol/timeframe/strategy; a restored session that does not match the active chart state starts fresh with a warning.

## 6. UI and performance

- Research actions (observation, hypothesis experiments, learning cycle, Backtest Lab, walk-forward, template evaluation, AI roles) are bounded but run synchronously from the button handler in this build. Off-main-thread execution is not implemented.
- No emulator, device or system images were available: on-device tests, accessibility device checks and real-device UI review are NOT TESTED.
- Performance benchmarks (chart FPS, startup time, chart loading, replay performance, memory, CPU, battery, touch responsiveness, zoom/pan, multi-chart, large datasets) were NOT TESTED. No performance target is claimed as passed.
- Screenshots are Robolectric-rendered phone/tablet captures; they are not real-device captures.
- Some long evidence strings wrap densely on phone widths; horizontal action rows scroll.

## 7. Persistence and security

- Local JSON files only; no encryption at rest for P2.2 research/paper stores (they contain synthetic research data, no secrets).
- Corrupt or newer-schema files fall back safely with a warning; data in an unsupported file is not migrated automatically.
- No secrets are stored in the repository or APK. No arbitrary user-supplied code is executed; strategies are bounded typed definitions.

## 8. Decisions

- All 20 D13 decisions remain UNDECIDED. No decision was silently resolved by this phase.

## P2.2.1 addendum (2026-12-16)

- Paper risk policy now defaults to `allowWarningEntries = false`; WARNING entries require explicit opt-in. `maxExposurePct = 1000.0` remains the documented single-symbol simulated default.
- Paper snapshots now validate template/data source/cost model/position management/risk policy and semantic integrity; mismatched or corrupt snapshots start fresh with a warning. Snapshots written before P2.2.1 restore with current engine assumptions.
- On-device/emulator tests and performance benchmarks remain NOT TESTED. Live data, brokerage, external AI, order flow, macro, cross-asset and backend remain NOT CONFIGURED.
- Full updated list: `fot-p2.2.1/03_KNOWN_LIMITATIONS.md`.

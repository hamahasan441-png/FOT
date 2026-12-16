# FOT P2.2.1 — Known Limitations

## Testing and device
- No emulator, device or system images were available. On-device phone/tablet layout tests, accessibility device checks, FPS, memory, chart rendering, scrolling and interaction latency are **NOT TESTED**. No performance target is claimed as passed.
- Screenshots are Robolectric-rendered, not real-device captures.

## Data and providers
- Live market data, brokerage/real-money execution, external AI provider, genuine order-flow feed, macro/external events, cross-asset live feed and backend are **NOT CONFIGURED** by design.
- Synthetic data is always labelled synthetic; historical data is not labelled live. No fake ticks, order book or exchange volume are generated.
- Tick replay does not exist; only candle replay is available.

## Execution and risk
- OHLC candles only: intrabar ordering is ambiguous; stop-first is assumed and flagged. Tick-level accuracy is not claimed.
- Paper trading is simulated only. Fills, partial fills, costs and P&L are model assumptions, not broker-confirmed.
- `PaperRiskPolicy` defaults are explicit and versioned, but there is no user-editable risk policy form in the UI. Default `maxExposurePct` is 1000% for a single-symbol simulated research session; callers can set tighter limits.
- WARNING entries are blocked by default (`allowWarningEntries = false`) and require explicit opt-in.
- `PaperRiskPolicy.version` must equal the current policy version; custom thresholds are persisted in the snapshot and compared on restore. A custom policy cannot claim an old or arbitrary version label.
- Paper sessions are bound to symbol/timeframe/strategy/template/data source/cost model/position management/risk policy. A mismatched or semantically corrupt snapshot starts a fresh session with a warning; the old file is not migrated.
- Snapshots written before P2.2.1 do not contain `riskPolicy`, `costs` or `positionManagement`; they restore with the current engine assumptions.

## Research and learning
- Hypothesis/learning intelligence is deterministic and rule-based, not an LLM or free-form autonomous discovery. External AI remains `NOT CONFIGURED`.
- Failure/success findings are associations, not proof of causation.
- Research actions run synchronously from the UI button handler; off-main-thread execution is not implemented.
- Strategy Lab UI does not provide manual forms to attach arbitrary backtest/WFO/OOS/paper evidence; evidence is recorded by the pipeline and core store.
- Automatic rollback of the active strategy pointer is available through the core store API, not a dedicated UI action.

## Template OS
- Template Studio UI covers library, apply, history, undo/rollback, restore defaults, evaluation, comparison, recommendations, AI drafts and apply/discard. Create/edit/duplicate/delete/import/export remain in the preserved P2.1 `ChartTemplatesScreen` (linked as "Template editor").
- Template evaluation measures the supplied strategy on the supplied series; templates configure visuals/layout only and do not change strategy rules. Readability/resource scores are heuristic proxies, not measured FPS/memory/battery.

## Persistence and security
- Local JSON files only; no encryption at rest for P2.2 research/paper stores (synthetic research data only, no secrets).
- Corrupt or newer-schema files fall back safely with a warning; unsupported files are not migrated automatically.
- No secrets are stored in the repository or APK. No arbitrary user-supplied code is executed; strategies are bounded typed definitions.

## Decisions
- All 20 D13 decisions remain UNDECIDED. No decision was resolved by this phase.

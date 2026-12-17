# 10 — Cross-Engine Intelligence

Implemented in `core/p23/src/main/kotlin/com/fot/core/p23/v3/CrossEngineIntelligence.kt` and `IntelligenceCoordinator.kt` (commit `d5ae520`). Consumes existing P2.3.1 engine outputs; creates no duplicate engine.

## 1. Coordinated evidence flow

`CrossEngineAggregator.evaluate(step: ReplayStepReport, decision: StrategyDecision?, dataQualityOverride, engineVersions = EngineVersions.all)` builds one `CrossEngineResult` from the existing replay step:

- **Dual HVN / Profile A/B**: POC/VAH/VAL/window/version/approximation for A and B; confluence score/overlap/divergence/adaptive transition.
- **Footprint**: `approximationUsed` → missing evidence ("OHLCV volume approximation only; verified delta/aggressor flow unavailable") rather than pretending genuine flow; genuine footprint adds accepted/duplicate/invalid/gap counts and quality.
- **Order flow**: UNAVAILABLE classification goes to missing evidence; otherwise session/cumulative/net delta, dominant side, divergence; ESTIMATED/proxy flags add missing evidence.
- **Big Trade**: `VERIFIED_TRADE_MODE` adds counts/net delta and checks true-trade flag; `FOREX_PROXY_MODE` adds missing evidence ("broker tick/bar volume proxy only, not centralized Forex volume or institutional identity"); `UNAVAILABLE_MODE` adds missing evidence.
- **Market structure**: bias, BOS/CHoCH/MSS/sweeps/MTF/HTF; UNKNOWN bias missing; contradictions when Big Trade/order-flow net delta opposes structure bias; Profile divergence contradiction.
- **DOM / heatmap**: unavailable without captured synchronized book snapshot/events → missing evidence (never reconstructed from candles).

## 2. Explicit outcomes and Risk Engine veto

`CrossEngineOutcome`: `ENTER_PAPER`, `WAIT`, `REJECT`, `NO_DECISION`, `BLOCKED`, `UNKNOWN`.

Decision table:

| Condition | Outcome |
|---|---|
| `decision.riskStatus == RiskState.BLOCKED` | `BLOCKED`; `riskVetoApplied = true` regardless of other evidence |
| `decision == null` and data quality UNAVAILABLE/UNKNOWN | `UNKNOWN` |
| `decision == null` otherwise | `NO_DECISION` |
| action `ENTER_PAPER`, risk `PASS`, quality usable | `ENTER_PAPER` (simulated paper only) |
| action `ENTER_PAPER`, risk `BLOCKED` | `BLOCKED` |
| action `ENTER_PAPER`, risk `UNKNOWN` | `UNKNOWN` |
| action `ENTER_PAPER`, other risk | `WAIT` |
| action `WAIT` or `EXIT_PAPER` | `WAIT` |
| action `ABSTAIN` | `NO_DECISION` |
| action `CANCEL` | `REJECT` |

No engine can override a Risk `BLOCKED`; aggregator never upgrades a strategy action to `ENTER_PAPER`.

## 3. Result traceability

`CrossEngineResult` includes supporting evidence, contradictory evidence, missing evidence, data quality, engine versions map, timestamp (`step.asOfMs`), invalidation conditions (from strategy decision + structure flip + profile VAL/VAH break + any risk/data degradation), risk decision string citing canonical `RiskEngine` and `EngineVersions.RISK`, risk status, veto flag, explanation, source action, decision ID, confidence semantics ("Deterministic evidence aggregation; no probability of profit is produced.").

## 4. 20-layer coordinator

`IntelligenceLayer` defines 20 ordered layers (Market Data Engine … Reporting and Audit). `IntelligenceCoordinator.buildTrace(...)` returns `IntelligenceTrace` with contract version, coordinator engine version, as-of timestamp, symbol/timeframe/market, stream state, data quality, exactly 20 `LayerTrace` entries, optional cross-engine/profile/structure snapshots, template count, memory count, research verdict and honest note. `IntelligenceTrace.allLayersCovered` asserts set equality with all 20 enums.

Layer states use `IMPLEMENTED`, `VERIFIED`, `DEGRADED`, `UNAVAILABLE`, `NOT_CONFIGURED`, `NOT_TESTED`, `BLOCKED` based on actual data (e.g. synthetic market/data = DEGRADED, external AI = NOT_CONFIGURED, no DOM/heatmap = UNAVAILABLE, missing memory = NOT_TESTED/UNAVAILABLE). No layer is labelled VERIFIED without evidence.

## 5. Test evidence

`V3IntelligenceTest.crossEngineOutcomeRiskVetoIsAbsoluteAndCoordinatorCoversAllTwentyLayers` (core, pass):
- constructs real replay step/strategy decision from existing engine;
- asserts Risk `BLOCKED` yields `BLOCKED` with `riskVetoApplied = true` even with strategy evidence;
- asserts missing decision with unknown data yields `UNKNOWN`/`NO_DECISION` honestly;
- asserts trace covers all 20 layers, engine versions non-empty, missing DOM/heatmap evidence and profile approximation limitations are recorded;
- asserts no probability-of-profit claim in result semantics.

Full `:core:p23:test --offline`: 60 tests pass.

## 6. Limits

- Cross-engine result and 20-layer trace currently have no dedicated UI panel; they are exercised through controller/core paths and tests. Template Studio runs cross-engine datasets inside V3 research.
- Demo data has no genuine trade events or book snapshots, so footprint is labelled OHLCV approximation, Big Trade is proxy/unavailable, order-flow is proxy/estimated, DOM/heatmap missing. It remains INCONCLUSIVE for edge.
- Output outcome is not an order instruction; `ENTER_PAPER` only represents simulated paper decision semantics.

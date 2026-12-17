# FOT P2.3 — VectorBT Research Adapter

Reference: `https://github.com/polakowo/vectorbt` and documentation `https://vectorbt.dev/`.

## 1. Research findings

| Item | Finding | Status |
|---|---|---|
| Package | Community `vectorbt` | Inspected and tested locally at version 1.2.2 in an optional virtual environment |
| License | Apache License 2.0 with Commons Clause (community VectorBT). Commons Clause restricts selling the software; it is not a fully permissive OSI license. | Documented; no code copied into FOT |
| VectorBT PRO | Commercial/proprietary separate product | NOT USED, NOT ASSUMED, NOT AVAILABLE |
| Runtime | Optional Python package; worker runs on Python 3.12.3 with standard library in mock mode | Mock IMPLEMENTED; real mode optional |
| Standard package sufficiency | Sufficient only for supported-case research comparison using `Portfolio.from_signals`-style translation | Real comparison marked INCONCLUSIVE for FOT parity |
| Execution semantics | VectorBT signal/portfolio semantics do not reproduce FOT dynamic equity-compounded risk sizing, exact risk-engine gating, partial/trailing strategies and FOT cost/point-in-time rules | Never claim parity for unsupported behavior |

VectorBT does not replace FOT's `SharedExecutionEngine` or Backtest Lab. It is an optional comparative research engine behind FOT-owned contracts.

## 2. Architecture implemented

- `services/vectorbt_worker/vectorbt_worker/worker.py`: isolated Python worker. CLI: `python3 -m vectorbt_worker.worker --mode mock|real|auto`. It reads one JSON request from stdin and writes one JSON response to stdout with bounded structure. Modes: `mock` uses a deterministic FOT reference engine; `real` imports `vectorbt`; `auto` prefers real when installed and falls back to mock with explicit provenance (or fails honestly when real import fails).
- `core/p23/src/main/kotlin/com/fot/core/p23/research/ResearchContracts.kt`: provider-independent contracts (`QuantResearchProvider`, `ResearchDataset`, `ResearchConfiguration`, `ResearchExecutionRequest`, `ResearchExecutionResult`, `ResearchMetrics`, `ResearchArtifact`, `ResearchRunManifest`), `VectorBtTranslator`, `VectorBtAdapter`, `VectorBtWorkerProvider`, and `VectorBtParityComparator`.
- FOT owns canonical strategy definitions, risk policy and datasets. Translation is deterministic: FOT strategy/config → validated research configuration → VectorBT adapter/worker → normalized results → independent comparison → Hypothesis Engine.
- Run manifests become immutable, hash-verified Run Cards. `ResearchMemoryStore` refuses VERIFIED findings without a stored completed Run Card and evidence refs.

## 3. Supported and unsupported cases

Supported translation cases:
- Fixed-fractional risk sizing.
- Bar stop and target as fractional price distances from entry.
- Explicit fees/commissions and slippage assumptions supplied in the request.
- Long/short entries/exits derived from FOT strategy signals on aligned point-in-time candles.

Unsupported execution features (flagged UNSUPPORTED, not approximated silently):
- Partial exits and multiple scale-out targets.
- Trailing stops and breakeven moves.
- Time-based exits beyond translated signals.
- Latency modeling, swap/financing and partial fills.
- Spread mapping where the dataset/provider does not supply bid/ask.
- Any feature where FOT's execution semantics cannot be represented by the translation.

When unsupported features exist, the adapter returns `ResearchStatus.UNSUPPORTED` and the parity comparator does not claim parity. When real VectorBT runs, dynamic FOT risk sizing is not reproduced; parities are marked INCONCLUSIVE until independent parity and point-in-time tests pass. VectorBT results are never trusted promotion evidence.

## 4. Parity comparison

`VectorBtParityComparator` compares FOT shared-engine results with research results on identical datasets and supported cases: entry/exit timestamps, direction, quantity, prices, stop/target, fees/commissions, spread/slippage assumptions, net P&L, R multiple, drawdown, trade count, exposure and return metrics. Differences beyond tolerances yield FAILED or INCONCLUSIVE with explicit reasons. No tolerance is hidden.

## 5. Verification and status

- Python worker tests: 7 tests pass offline (`cd services/vectorbt_worker && python3 -m unittest discover -s tests`), covering mock determinism, request validation, unsupported feature handling, malformed input, real-mode availability behavior and structured result normalization.
- Core tests in `core/p23/src/test/kotlin/com/fot/core/p23/ResearchContractsTest.kt` cover translator contracts, dataset fingerprints, unsupported translation gates and parity behavior as part of the 23 `:core:p23:test` tests.
- Status: VectorBT adapter/worker IMPLEMENTED and mock-tested. Real VectorBT 1.2.2 optional runtime was exercised locally; parity is INCONCLUSIVE. Android-to-worker process transport is NOT CONFIGURED. No live provider is required and no promotion is automated.

# VectorBT Parity Report (P2.3.1)

Components: `services/vectorbt_worker/vectorbt_worker/worker.py`, `core/p23/src/main/kotlin/com/fot/core/p23/research/ResearchContracts.kt`.

## Shared execution semantics

- FOT shared execution (`SharedExecutionEngine` / `BacktestLabEngine`) remains the authoritative engine. The worker translates signals into vectorbt with explicit fees, spread, slippage, position sizing and fill timing.
- Translation records unsupported features (e.g. trailing stops not represented, intrabar ambiguity policies) and returns `UNSUPPORTED` instead of approximating silently. If the worker is missing/unavailable or results are malformed/timeout, status is `INCONCLUSIVE` or explicit error; parity is never claimed.
- `VectorBtParityComparator` compares trades (entry/exit index, entry/exit price, quantity, net PnL, R multiple, fees, slippage cost, spread cost, stop/target, fill timing strictly after signal bar), metrics and drawdown with explicit tolerances; without matching trade data it returns `INCONCLUSIVE`.

## Verification

- Python worker unit tests: 7 tests pass offline (`python3 -m unittest discover -s tests`, no real vectorbt package required; dependency absence is handled honestly).
- `ResearchContractsTest` passes: deterministic translation, worker provider OK/malformed/timeout/unsupported/NOT_CONFIGURED handling, parity MATCH, MISMATCH detection on tampered trade, UNSUPPORTED for unrepresented features, INCONCLUSIVE for INCONCLUSIVE/FAILED research runs.

## Status

| Item | Status |
|---|---|
| Shared execution parity comparator | IMPLEMENTED + unit verified |
| Honest UNSUPPORTED / INCONCLUSIVE handling | IMPLEMENTED + unit verified |
| Real VectorBT library run on live/historical dataset | NOT TESTED — Python vectorbt dependency NOT CONFIGURED in this environment |
| Demonstrated numerical parity against real VectorBT | INCONCLUSIVE (no real worker run in this phase; no parity claimed) |

Limitations: intrabar stop/target ambiguity cannot be fully resolved from OHLCV alone and is reported; funding/swap and venue-specific queue priority are not represented. No claim of production parity is made without explicit evidence.

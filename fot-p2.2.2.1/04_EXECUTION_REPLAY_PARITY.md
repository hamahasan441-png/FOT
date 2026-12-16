# FOT P2.2.2.1 — Execution and Replay Parity

Date: 2026-12-16
Branch: `audit/p2-2-2-1-final-acceptance`
Base: `bf39abff9f984775a1483019c0848ae1ec69974d`

## 1. Shared execution kernel

| Surface | Engine entry point | Status | Evidence |
|---|---|---|---|
| Backtest Lab | `SharedExecutionEngine` through `BacktestLabEngine.run` | VERIFIED | `BacktestLabEngine` calls `SharedExecutionEngine`. Device run on synthetic EURUSD 1H (240 bars) returned `status=OK, trades=4` (`device_evidence/28_backtest_lab_result.png`). |
| Walk-forward | `WalkForwardOptimizer` over `BacktestLabEngine` / `SharedExecutionEngine` | VERIFIED | `WalkForwardTest`. Device run returned `INCONCLUSIVE` because folds/trades did not meet sample rules; the UI did not claim acceptance (`device_evidence/29_walkforward_result.png`). |
| Live Chart backtest | `SharedBacktestAdapter` -> shared kernel | FIXED AND TESTED | P2221 mapping check. `TerminalControllerTest.terminalBacktestAndWalkForwardUseSharedExecutionKernel` verifies mapped trade fields, `tradeCount`, `exposurePct`, `totalReturnPct`, and `sampleSize == barsEvaluated`. |
| Strategy Replay core | `ReplayStrategySession` -> `SharedExecutionEngine` | VERIFIED | `CrossEngineParityTest.replay_step_seek_and_prefix_match_backtest_prefix`, `replay_never_sees_future_candles`; `SharedKernelTest.replay_prefix_matches_shared_engine_and_has_no_future_data`. |
| Paper Trading | `PaperTradingEngine` (separate state machine, shared evaluator, indicators, regime and `RiskEngine`) | VERIFIED with intentional differences | `CrossEngineParityTest.backtest_replay_and_paper_agree_on_closed_trade_economics`; `CrossEngineParityTest.paper_engine_is_point_in_time_and_ignores_future_candle_changes`; `PaperHardeningTest` partial-fill parity tests. |
| Chart Replay UI | Chart viewport and `TerminalController` as-of slice | VERIFIED on device; accepted limitations | Device: banner `REPLAY 215/240 · future bars hidden`; forward to `216/240`; back to `215/240`; exit restores `240` bars. Screenshots `30`–`32`. |
| Decision Replay screen | Static Phase 13 placeholder | NOT IMPLEMENTED (out of scope) | `RiskLearningReplayScreens.kt` states Phase 13. No P2.3 work was added. |

## 2. Parity checks verified

1. **Closed-trade economics:** Backtest Lab, `ReplayStrategySession` and `PaperTradingEngine` produce the same gross PnL, commissions, spread, slippage, swap, net PnL, R multiple, exit reason, ambiguous-intrabar flag, duration, entry regime and partial-exit flag for the shared partial-exit fixture (`CrossEngineParityTest.backtest_replay_and_paper_agree_on_closed_trade_economics`).
2. **Replay step/seek/prefix:** Replay step backward, step forward, seek and a truncated-prefix run match the shared kernel on the same prefix and match the full backtest when the trade closes before the end (`CrossEngineParityTest.replay_step_seek_and_prefix_match_backtest_prefix`).
3. **No future-candle leakage in the core:** Mutating candle 8 does not change replay or paper artifacts produced through bar 7 (`replay_never_sees_future_candles`, `paper_engine_is_point_in_time_and_ignores_future_candle_changes`).
4. **Paper partial-fill parity:** Paper partial-stop, partial-target and partial-fill remainder economics match the shared kernel (`PaperHardeningTest` tests listed in `02_RISK_AND_PAPER_ACCEPTANCE.md`).
5. **Paper exposure and risk gates:** Partial-fill remainder checks use total quantity and single-position exposure. `BLOCKED` and `UNKNOWN` take precedence over `WARNING` and `PASS`.
6. **Mapping correction:** `SharedBacktestAdapter` still sets `sampleSize = barsEvaluated`, now with a source comment that states the intentional difference from `trades.size`. No duplicate engine was added.

## 3. Intentional differences and limits

- **Paper vs shared engine:** Paper Trading uses a separate state machine. It has stricter OHLC validation, stricter risk caps (5% per-trade cap), pending-order/restart handling, and explicit risk policy persistence. Allowed cases match shared economics; unsupported cases are rejected or flagged, not silently approximated.
- **Chart Replay UI vs core replay:** The chart Replay control hides future candles and labels through `ChartInteraction.asOfWindow`, but chart indicators are computed on the full series. The chart Replay UI is therefore not claimed to be look-ahead-free for indicator inputs. The core `ReplayStrategySession` is look-ahead-free in its strategy/fill path.
- **Higher-timeframe series:** Higher-timeframe candles are loaded as a separate synthetic series. Missing source bars are not flagged. This is an accepted limitation.
- **SMC:** SMC data is chart evidence only and is not part of the Strategy DSL.
- **Decision Replay:** The canonical screen remains a Phase 13 placeholder. Replay links from signals and memory records do not reconstruct stored artifacts in this phase.

## 4. Parity defects

No new execution/replay/paper economic parity defect was found in this review. The button/workspace and chart rendering defects found on device (P2221-09, P2221-10) did not change execution economics. Previous paper persistence, migration, risk-amount and session-switch defects are recorded in `09_FIXES_AND_REGRESSION_EVIDENCE.md`.

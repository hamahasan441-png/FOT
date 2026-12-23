# Research Dossier — hyp-stop-loss-model-expectancy-v1

> Simulated research only. No promotion. No statistic here is a probability of profit.

| Field | Value |
|---|---|
| Run | r04-bbc30f6c2e9a0526-e5 |
| Status | COMPLETE |
| Protocol | fot-research-protocol-1 |
| Spec hash | bbc30f6c2e9a0526f2c32c3fec1f8219e2425a4ca478d9a822a0b40f996b132f |
| Strategy | research.base.trend_pullback@1.0.0 |
| Statistical policy | fot-stat-policy-0.1-PROVISIONAL |
| Seed | 20261220 |
| Dataset | EURUSD 1H · fot-r04-fixture · ds-ff2eee73e2def098ff866103aeab8d9e · licence PUBLIC_TERMS · fp fp2:3f245a17601e · SYNTHETIC |
| Dataset fingerprint | fp2:3f245a17601e00a703819c4bb19d3040180ad9cdc228d54c13d0e9379f5392c8 |
| Tier cap | T4_BACKTEST_RESULT |
| Tier outcome | T4_BACKTEST_RESULT |
| Experiment | r04-exp-bbc30f6c2e9a0526-e5 |
| Run Card | 52362a949d23a9f11708428e9aef89c0e2d39d467ac3ca5ddede3534c21747e0 |
| Draft version | research.base.trend_pullback@1.0.0-r04-bbc30f6c |
| Dossier hash | acf6949f4a8f1fb04e60b4fe0720e91f263df7516ec4b78dae1bb3457ca8f568 |

## Summary

Hypothesis hyp-stop-loss-model-expectancy-v1 ("Does a wider ATR stop-loss model improve expectancy?") on EURUSD 1H · fot-r04-fixture · ds-ff2eee73e2def098ff866103aeab8d9e · licence PUBLIC_TERMS · fp fp2:3f245a17601e · SYNTHETIC. All 15 steps recorded. Full period: 28 trades. Walk-forward: INCONCLUSIVE. 1 of 9 checks passed. Finding held at T4_BACKTEST_RESULT (capped at T4_BACKTEST_RESULT). Simulated research only; no promotion; no statistic here is a probability of profit.

## Research question

Does a wider ATR stop-loss model improve expectancy?

## Steps

| # | Step | Status | Reason | Record hash |
|---|---|---|---|---|
| 1 | Hypothesis | DONE | Frozen hypothesis with 5 acceptance and 3 rejection criteria. | `0c0a53d58472` |
| 2 | Dataset selection | DONE | Dataset EURUSD 1H · fot-r04-fixture · ds-ff2eee73e2def098ff866103aeab8d9e · licence PUBLIC_TERMS · fp fp2:3f245a17601e · SYNTHETIC; 1200 bars; 3 planned folds; capabilities VOLUME. | `b8b8e2fdf875` |
| 3 | Experiment definition | DONE | Experiment spec bbc30f6c2e9a0526: 4 configuration(s), seed 20261220, policy fot-stat-policy-0.1-PROVISIONAL. | `f528a6d2f74e` |
| 4 | Execute | DONE | Executed; 28 closed trades, net -0.90%, expectancy -0.061 R. | `04c8cdeab774` |
| 5 | Trade analysis | DONE | 70 failure finding(s), 3 success pattern(s); root cause: Evidence-supported contributing factor(s): Excessive Costs. Deterministic checks describe the recorded data only; other  | `e901f53e47dd` |
| 6 | Conditions | DONE | Entry conditions (regime/direction): RANGE/LONG 16, TRANSITION/LONG 2, TRENDING_UP/LONG 10. | `aa0feaf234bb` |
| 7 | Regime comparison | DONE | Model fot-adx-ema@1; 158 regime changes; transitional Insufficient sample (n = 19, minimum 30); stable Insufficient sample (n = 9, minimum 30). Too few trades to compare the states. | `5eded2ab318b` |
| 8 | Overfitting and leakage | DONE | LOOK_AHEAD PASS; PBO FAIL; DEFLATED_SHARPE INCONCLUSIVE; PURGE_EMBARGO INCONCLUSIVE; TRIAL_COUNT RECORDED | `85061528d4d2` |
| 9 | Walk-forward | INCONCLUSIVE | Verdict INCONCLUSIVE; ratio 70% train / 30% validation; 1 of 3 test windows evaluated (too few folds). | `0d2cfb3087bc` |
| 10 | Out-of-sample | DONE | OOS 6 trades, expectancy -0.124 R, compounded -0.38%, worst drawdown 1.08%. | `211dc59fd663` |
| 11 | Monte Carlo and sensitivity | DONE | BLOCK_BOOTSTRAP INCONCLUSIVE; PARAMETER_STABILITY FAIL; COST_STRESS INCONCLUSIVE | `81719a9d98f3` |
| 12 | Record | DONE | Experiment r04-exp-bbc30f6c2e9a0526-e5 (INCONCLUSIVE) and its Run Card stored. | `14d90e1b9dd8` |
| 13 | Compare | DONE | 0 related claim(s); 0 contradiction(s). | `ca8200b44372` |
| 14 | Finding | DONE | Claim recorded at Backtest result (experiment verdict INCONCLUSIVE; gates not met: PBO, DEFLATED_SHARPE, PURGE_EMBARGO, WFO_CONSISTENCY, BLOCK_BOOTSTRAP, COST_STRESS; capped at T4_BACKTEST_RESULT). | `aefb144db991` |
| 15 | Improvement proposal | DONE | Draft candidate research.base.trend_pullback@1.0.0-r04-bbc30f6c (state DRAFT; never promoted by the protocol): Investigate DATA_QUALITY_FAILURE (28 finding(s)). Investigate OVERTRADING (18 finding(s)). Investigate EXCESSIVE_COSTS (10 finding(s)). Address PBO failure: Probability of backtest overfitting above 0.2 over 12870 splits: the in-sample winner often ranks at or below median out Address PARAMETER_STABILITY failure: FRAGILE: chosen point beats its neighbourhood median by more than 0.25 (relative). | `28a722c95b15` |

## Verdicts

| Step | Check | Outcome | Value | n | Policy | Reason |
|---|---|---|---|---|---|---|
| 8 | LOOK_AHEAD | PASS | — | — | fot-point-in-time-guard | Point-in-time guard found no look-ahead in 4 configuration(s). |
| 8 | PBO | FAIL | 0.2156 | 1149 | fot-stat-policy-0.1-PROVISIONAL | Probability of backtest overfitting above 0.2 over 12870 splits: the in-sample winner often ranks at or below median out-of-sample. |
| 8 | DEFLATED_SHARPE | INCONCLUSIVE | 0.1284 | 6 | fot-stat-policy-0.1-PROVISIONAL | Fewer than 30 observations. |
| 8 | PURGE_EMBARGO | INCONCLUSIVE | — | 3 | fot-stat-policy-0.1-PROVISIONAL | Max holding period unknown (no time exit configured); purge cannot be guaranteed. |
| 8 | TRIAL_COUNT | RECORDED | 4.0000 | — | fot-stat-policy-0.1-PROVISIONAL | Trial registry family research.base.trend_pullback#hyp-stop-loss-model-expectancy-v1: 4 configuration(s). |
| 9 | WALK_FORWARD | INCONCLUSIVE | 1.0000 | 3 | fot-stat-policy-0.1-PROVISIONAL | Not enough folds/trades met the minimum sample rules to accept or reject the candidate. More data or a different window configuration is required.; Walk-forward research is synthetic-only. Out-of-sample support does not prove future performance and never promotes a strategy automatically. |
| 9 | WFO_CONSISTENCY | INCONCLUSIVE | 0.0000 | 1 | fot-stat-policy-0.1-PROVISIONAL | Fewer than 3 folds. |
| 11 | BLOCK_BOOTSTRAP | INCONCLUSIVE | — | 6 | fot-stat-policy-0.1-PROVISIONAL | Fewer than 30 observations. |
| 11 | PARAMETER_STABILITY | FAIL | 3.1251 | 2 | fot-stat-policy-0.1-PROVISIONAL | FRAGILE: chosen point beats its neighbourhood median by more than 0.25 (relative). |
| 11 | COST_STRESS | INCONCLUSIVE | 0.5000 | 28 | fot-stat-policy-0.1-PROVISIONAL | Fewer than 30 trades. |

## Regimes

| Regime | Trades | Avg R | Note |
|---|---|---|---|
| TRENDING_UP | 10 | insufficient sample | Insufficient sample (n = 10, minimum 30) |
| RANGE | 16 | insufficient sample | Insufficient sample (n = 16, minimum 30) |
| TRANSITION | 2 | insufficient sample | Insufficient sample (n = 2, minimum 30) |

## Attribution

- failure:BAD_ENTRY: 7
- failure:DATA_QUALITY_FAILURE: 28
- failure:DELAYED_EXIT: 3
- failure:EXCESSIVE_COSTS: 10
- failure:OVERTRADING: 18
- failure:POOR_STOP_PLACEMENT: 2
- failure:PREMATURE_EXIT: 2
- success:CONFIRMATION: 1
- success:ENTRY_PATTERN: 1
- success:EXIT_LOGIC: 1

## Comparison with the knowledge ledger

No related claims.

## Stop reasons

None.

## Downgrade reasons

- Synthetic dataset: any finding is capped at T4.
- Finding stays at T4_BACKTEST_RESULT: experiment verdict INCONCLUSIVE; gates not met: PBO, DEFLATED_SHARPE, PURGE_EMBARGO, WFO_CONSISTENCY, BLOCK_BOOTSTRAP, COST_STRESS; capped at T4_BACKTEST_RESULT.

## Limitations

- Synthetic deterministic OHLC data only; no live market-data, broker, macro or order-flow provider is configured.
- Single synthetic dataset, small sample; no statistical significance test or multiple-testing correction is claimed.
- ICT/SMC concepts are represented by transparent indicator proxies because the strategy DSL cannot express discretionary pattern judgement.
- Wider stops reduce position size under fixed fractional risk; R multiples remain comparable but currency PnL is not.
- Simulated research on historical or synthetic data; past results do not predict future results.
- Synthetic dataset: never market evidence.


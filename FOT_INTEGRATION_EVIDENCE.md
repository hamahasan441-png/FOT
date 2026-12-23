# Integration evidence

What came from ideas of other projects, where it runs in FOT, and what was measured. The full list of 57
repositories with commits, licences and decisions is in [FOT_UPSTREAM_AUDIT.json](FOT_UPSTREAM_AUDIT.json).

No upstream code was copied or run in this work. A link or an entry in a list is no integration.

## What runs in FOT

| Idea | Seen in | In FOT | Reached from | Tests |
|---|---|---|---|---|
| Event time and arrival time, order states, matching engine | NautilusTrader `8a5c0ad` | `core/autonomous/.../event/` | Tool `SimulateExecution` | `ExchangeTest`, `EventEngineTest` |
| Place in the waiting line | HftBacktest `5f3ec40` | `event/Exchange.kt` | Tests with invented books | `ExchangeTest` |
| Matrix profile, repeated and unusual shapes | STUMPY `7f7c771` | `core/p23/.../quant/pattern/Shapes.kt` | Tool `StudyPatterns` | `PatternStudyTest` |
| Time warping inside a band | Definition; tslearn `1123728` listed | `Shapes.kt` | Tool `StudyPatterns` | `PatternStudyTest` |
| Exact change points | ruptures `c68032c` | `VolatilityShifts.kt` | Tool `StudyPatterns` | `PatternStudyTest` |
| Look-ahead check by cutting the data | freqtrade `edb4f27` | `agent/factory/Artifacts.kt` | Tool `SaveFormula` | `ArtifactFactoryTest` |
| Second reader before the answer; tools shown on demand | deepagents `e3f3b85` | `agent/loop/AgentRunner.kt` | Master AI | `AgentRunnerTest` |
| State saved after every step | LangGraph `2d0dc8c` listed | `agent/loop/AgentTask.kt` | Master AI | `AgentRunnerTest`, `MasterAiTaskTest` |
| Limits of turns and approvals | openai-agents `7a9ba33` | `agent/loop/AgentRunner.kt` | Master AI | `AgentRunnerTest` |

Built before this work and still compared with upstream numbers: 434 formulas of Vibe-Trading, Qlib and
Alpha101 (`FactorLibraryTest`), and the archives of Binance (`BinanceArchiveTest`).

## Where FOT is stricter on purpose

- **Matrix profile:** STUMPY compares a window with all others. FOT compares it with earlier ones only.
- **Change points:** the usual result names the bar of the change. FOT also names the bar at which it could first be
  known, and that is often many bars later.
- **Swings:** smart-money-concepts and trendln mark a swing at its own bar, although later bars confirm it. FOT keeps
  the time of the confirmation. Both were rejected for this reason.
- **Search with feedback:** RD-Agent feeds results of its test period back into the next idea. FOT keeps a last part of the
  data untouched and counts every trial.

## Measured on real data

All runs used the code of the app on the build machine, on 23 December 2026.

**Single trades** (`gradlew :core:p23:realDataCheck --steps=ticks`): BTCUSDT, three days from 18 December 2026,
3,419,864 trades.

- The archive had no hole in its trade numbers.
- 864 of 864 five-minute bars built from the trades equal the bars of the exchange.
- Candle engine and event core made the same number of trades for every strategy, except one with 15 against 14.
- The books of device and exchange never differed, and the capital followed from the fills.
- On average, fills were 0.014 to 0.028 percent better than the costs that the candle engine assumes. All strategies that traded
  lost money in these three days in both engines.

**Patterns without a name** (`--steps=patterns`): BTC, ETH, XRP, SOL and PAXG against USDT, one-hour and four-hour bars,
9,988 bars each, 60 studies, 3 to 6 seconds for a market.

- Similar earlier times held in 3 of 60 studies. Chance alone gives about 3.
- 2 of 100 repeating shapes held. That is no more than chance.
- A change of volatility was known 50 bars after it happened, as the middle value.

The honest result: these patterns gave no usable signal on these markets.

## Not verified

- No provider key was available, so no real model has used the tools.
- Fills from an order book were tested with invented books only.
- No upstream program was run for a comparison of speed or results.

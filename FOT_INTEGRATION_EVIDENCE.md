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
| Groups of shapes, telling shapes | Definition; tslearn `1123728` listed | `ShapeGroups.kt`, `PatternStudy.kt` | Tool `StudyPatterns`, Research, missions | `PatternStudyTest`, `QxShapeResearchTest` |
| Different solutions kept alive in a search | OpenEvolve `fd12748` | `quant/factor/FormulaSearch.kt` | Tool `SearchFormulas`, Research | `FormulaSearchTest` |
| A range that follows its own misses | MAPIE `10765e4` | `quant/PriceRange.kt` | Tool `DrawOnChart` | `PriceRangeTest` |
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

- Similar earlier times held in 1 of 60 studies. Chance alone gives about 3.
- 4 of 100 repeating shapes held, where chance gives about 3.
- None of 90 tests of the eight groups held, alone, by market state or by strength of the moves. None of 150 shapes that were
  chosen by what came after them held later.
- A change of volatility was known 50 bars after it happened, as the middle value.

**Patterns with a name** (`--steps=named`): 22 patterns in 13 markets, one-hour and four-hour bars. With all markets together none
of 203 tests held. In single markets 5 of 676 held, and those that could be read in other years did not hold there. The table is in
[PHASE05_ALGORITHM_FAMILIES.md](fot-qx/integration/PHASE05_ALGORITHM_FAMILIES.md).

The honest result: these patterns gave no usable signal on these markets.

**Range of uncertainty** (`--steps=range`): the same five markets, 80 percent asked, 1 to 200 bars ahead. It held in 76.7 to 80.8 percent
of the one-hour cases, and in 72.5 to 79.4 percent of the four-hour cases. The first rule held in 73 to 77 percent of the one-hour
cases one bar ahead. The check found that before any release.

**Pool of formulas**: on 16 real series a weighted pool predicted worse than the best single formula (0.0212 to 0.0244 against 0.0248),
and nothing held later. The rule for adding it was fixed before the measurement, so it is not in the app.

**Perpetual futures** (`--steps=futures`): October and November 2026 of LTCUSDT, one-hour bars, through the importer of the app. A
script that shares no code with it joined October once more from the raw files: 744 bars, 93 payments and six values for each bar,
no difference. The payment at the end of the last bar was not published yet, and the bar says so. Of 15 trades a paper session and
the backtest gave the same results with funding. In 361 monthly files of five markets a long that was always open paid 80 percent
of its value on BTCUSDT in 6.9 years, and 1.9 percent on SOLUSDT in 6.2.

**Chances of the next bars** (`--steps=scenarios`): made on BTC, ETH and XRP, then run once on seven other markets, 84 tests. Better than
the usual chances in 84, clearly in 69, by 0.007 to 0.030 nats. The direction was clearly better in 2 and clearly worse in 5, so it is
no edge. The table is in [PHASE14](fot-qx/integration/PHASE14_SCENARIOS_AND_SAFETY.md).

## Not verified

- The nine formulas for perpetuals were not tested on real markets. The plan: BTCUSDT, ETHUSDT, SOLUSDT, DOGEUSDT, XRPUSDT and
  BNBUSDT, one-hour bars from 2024-12 to 2026-11, the split of the app, 12 bars ahead, one look, a correction for nine formulas.
- No provider key was available, so no real model has used the tools.
- Fills from an order book were tested with invented books only.
- No upstream program was run for a comparison of speed or results.

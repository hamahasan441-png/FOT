# Phase 13: what is verified, and what is not

The list of the instruction ends at "Restart". This file covers the kinds that it names, and performance and
security from phase 12.

## Test kinds

| Kind | Where | What it shows |
|---|---|---|
| Unit | 15 modules, about 1,400 tests on the JVM and with Robolectric | Every calculation, store and screen |
| Regression | The test of each repaired fault | For example `aBarThatTheNextOneCutsShortIsLeftOut`, `aPlanOfAnEarlierVersionOfTheAppRunsAgainAndItsOldRecordStays` |
| Integration | `MissionRunnerTest`, `StrategyEvolutionTest`, `MissionUiTest`, `H02DatasetControllerTest`, `LiveDataTest`, `realDataCheck` | From one sentence to the report; from a file to the chart, research and paper trading |
| Golden numbers | `FactorLibraryTest` (values of the upstream code), `R01P23ParityTest`, `MonteCarloParityTest`, `FoldPlanParityTest`, `DatasetCatalogTest` (hashes from Python), `ResearchProtocolTest`, `QxValidationDesignTest` | The same input gives the same numbers as the reference |
| Properties on random input | `ExecutionPropertiesTest`, `UntrustedInputPropertiesTest`, `JsonFileStoreCrashTest`, `StoreCrashTest`, `IndicatorQualityTest`, `FactorLibraryTest` | See below |
| Persistence | The stores of missions, plans, experiments, versions, conversation, datasets, live candles, layouts | Written, read again, damaged, newer version |
| Restart | `MissionRestartDeviceTest`, `QxDevicePersistenceTest`, `tools/device/app_start.sh` on an Android 15 emulator | One mission in two processes ends with the same plan; the key and the budget stay; the app starts |
| Performance | `PHASE12_POWER_STORAGE_SECURITY.md` | Memory and processor time of a mission over a year of five-minute bars, on the build machine |
| Security | `GatewayTransportSafetyTest`, `QxOpenRouterHttpTest`, `ToolRegistryHardeningTest`, `BoundedZipExtractorTest`, scans | Redirects, sizes, secrets, paths, permissions |

## Properties on random input

These tests were added in this phase. Each case can be built again from its number.

**Trades** (400 cases with gaps, costs, stops, targets and position management)

1. What a trade earned follows from its fills, and the capital from its trades.
2. No order is filled before its signal can be known, and positions do not overlap.
3. Every fill has a price that its bar traded at.
4. Later bars change nothing that happened before.
5. Higher fees never help.
6. The unit of the price does not matter.
7. Long and short are treated alike.
8. Paper trading makes the trades of the backtest, also when the session is saved and opened again on the way.

**Input from outside** (400 to 8,000 cases each): damaged CSV, ZIP and BI5 files, answers of the exchange,
answers of an AI model, knowledge packs, formulas and sentences. FOT refuses them with a reason or keeps only
what is valid.

**Files**: a stored file is cut at every byte, and in the stores with a hash every byte is also changed.

## Faults that these tests found

| Fault | Effect | Repair |
|---|---|---|
| A planned partial exit was filled at its level when the bar opened beyond it | A fill at a price that the bar never had. It made results slightly too low in the hypothesis tests that use partial exits | Filled at the open, in the backtest and in paper trading. Engine 2.3.1 |
| Experiments, versions, findings, templates and paper sessions had no earlier copy | A file damaged by a power loss gave an empty list. The damaged file was kept, but nothing read it | The state before the last save stays as `.bak` and is used, with a warning. Files reach the disk before they are renamed |
| A very large number in a research sentence | The app stopped | Read as "no period" |
| A candle of the exchange with a close outside its high and low | It was shown | The answer is refused as unreadable |

All tests of `core:p23`, `core:autonomous`, `core:common`, `core:indicators` and `core:strategy` pass, also on a
machine that writes numbers with Arabic digits, as a Kurdish phone does.

The first fault changes records, so the number of the protocol engine rose to 3. Old results stay, and their
plans run again.

A paper session that catches up on many bars now saves once at the end instead of once for each bar.

## Checked against the real services on 23 December 2026

`./gradlew :core:p23:realDataCheck` runs the code of the app. `--steps=live` follows the exchange,
`--steps=positions` loads the CFTC report, and `--steps=portfolio` tests the common risk of ten markets.

- Binance: the clock, an unknown symbol, all seven timeframes of BTCUSDT and PAXGUSDT with 999 finished
  candles each and no hole, and 2,500 missed minutes in one go. The feed then ran for 135 seconds
  with 13 requests, and every finished one-minute candle of both markets arrived.
- CFTC: all 21 markets, and the report that was public on a day of the late reports in 2025.
- Single trades: 273 finished bars of four markets, all equal to the candles of the exchange. See
  `PHASE04_TRADES_AND_BOOK.md`.
- Common risk: 200 portfolios in 70 windows since 2021. See `PHASE07_PORTFOLIO_RISK.md`.

## Release build

`./gradlew :app:assembleRelease` gives `app-release-unsigned.apk`: version 0.3.0 (code 5), 19.4 MB, not
debuggable, aligned. The app has one version now; the log and the identity read it from the build.

- Addresses in the code of the app: `data-api.binance.vision`, `data.binance.vision`,
  `publicreporting.cftc.gov` and `openrouter.ai`, besides links to terms and documentation. A search for keys
  of common services found none.
- Backups and transfers to another phone exclude all data of the app.
- The file is not signed, so a phone does not install it yet. The key belongs to the owner and must not be in
  the repository.
- Android does not install a release over a build with another signature. The old one must be removed first,
  and that deletes its research, versions and datasets. Choose the key before long research starts.

## Not verified

- No run on a real phone: heat, battery, frame times, keyboards, speech apps.
- No answer of a real AI model. All tests use stand-ins.
- No real Dukascopy file.
- The release file was built and inspected, but never started. The emulator starts the debug build.
- No screenshots, at the wish of the owner. The screens are tested through their semantics.
- Partial fills by volume exist in both engines, but the app never switches them on. They differ there: paper
  trading checks the risk again before each part.

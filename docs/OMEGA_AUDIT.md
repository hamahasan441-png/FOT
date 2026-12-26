# OMEGA audit

Audit of the repository against the OMEGA contract (2026-12-25), at commit `460320a5` (branch `claude/blissful-franklin-qwf8zq`, level with `main`, no local changes).
The state of every single requirement is in `OMEGA_TRACEABILITY.md`. Commands and exit codes are in `OMEGA_WORKLOG.md`.

## 1. The project

| Item | Value |
|---|---|
| App | `com.fot.app`, version 0.4.0 (6), minSdk 24, target 36 |
| Stack | Kotlin 2.2.21, AGP 8.13.2, Compose BOM 2025.12.01, Room 2.8.5, WorkManager 2.11.2, OkHttp 4.12 |
| Modules | `:app`, `:benchmark`, `:spike:chartbench`, `:services:gateway`, 14 `:core:*`, 3 `:feature:*` |
| Size | About 120,000 lines of main code and 58,000 lines of tests |
| CI | `android-ci.yml`, `qx-device.yml`, `signed-app.yml` |

The stack is sound and stays. There is no server that the app needs. `services/` holds optional tools for a computer.

## 2. What runs today

| Area | Entry point | Real path |
|---|---|---|
| Shell | `FotApp` | `terminal` route, Research sections by route, Settings as a panel, Master AI as a sheet |
| Chart | `UnifiedTerminalScreen` | `ChartPaneView` draws `TerminalController` state on a Compose canvas |
| Live prices | `LiveFeedController` | `LiveMarketFeed` with `BinanceSpotProvider`, or `JForexBridgeSource` |
| Research | `MissionPanel` | `AutonomousController.createMission` to `MissionRunner`, `QxResearchBridge`, `ResearchProtocol`, `SharedExecutionEngine` |
| Live research on the chart | `LiveResearch` | `ResearchProbe` events that the engines send |
| Rule versions | `StrategyEvolution` | Forward tests; only the owner promotes |
| Paper | `PaperDesk` | `PaperTradingEngine` with `RiskEngine`; goes on in the background |
| Master AI | `MasterAiSheet` | `AgentRunner`, `FotAgentTools`, `QxAgentSession`, `QxOpenRouterHttp` |

These parts are kept. OMEGA adds to them.

## 3. Parts without a caller

| Part | Finding | Plan |
|---|---|---|
| `OrderBookSequenceTracker` | Only a test uses it | Phase C |
| `StaleFeedPolicy` | Only a test uses it | Phase C, H |
| `EventEngine` | Production use only in `TradeExecutionStudy` | Phase C, G |
| Regime registry `RegimeModels.register` | Built for more models, holds one | Phase E |
| 53 of 67 roles in `QxBrainRegistry` | Not wired to the analysis of the visible chart | Phase E: 24 engines with one contract |

## 4. What the contract asks for and the code does not have

Checked with a search over all main code:

- **No match:** hidden Markov model, crossover, hypothesis graph, evidence graph, event bus, Myfxbook, Rithmic, futures roll, kill switch by that name, streaming of AI answers, Smart/Pro/X, app lock.
- **Partly there:**
  - A quality-diversity idea exists only inside `FormulaSearch`.
  - `InstrumentSpec` has a contract multiplier, but `RiskContext` refuses every value other than 1.
  - JankStats runs in debug builds and writes to the log only.
- **First start:** `FotApp` opens an instrument of `SyntheticFixtures`. The contract allows no synthetic data in production.
- **Mission:** no date range, no frozen baseline, long only, and refinement tries only one wider stop.

## 5. Problems found while reading

| ID | Finding | Place | Effect |
|---|---|---|---|
| OA-01 | **Fixed.** Layout and price scale are built again on every draw | `ChartPaneView` `buildPaneLayout` | Work in each frame |
| OA-02 | **Fixed.** The text for screen readers is built on every recomposition | `ChartPaneView` `description` | Garbage while panning |
| OA-03 | **Fixed.** The tap detector starts again on every move of the view, because `renderViewport` is a key | `ChartPaneView` `pointerInput` | A tap during a move can be lost |
| OA-04 | **Fixed.** Panning moves by whole bars | `TerminalController.panViewport` | Steps instead of a smooth move |
| OA-05 | **Fixed.** Many engine calls drop the error and return null | `V4IntelligenceCoordinator`, `MasterTrader` | A failed engine looks like missing data |
| OA-06 | **Fixed.** `AdxEmaRegimeModel` turns every exception into UNKNOWN | `RegimeModel.kt` | A defect cannot be told from warm-up |
| OA-07 | **Fixed.** The price that would refute a structure break came from the last opposite swing before the break, also when that swing was confirmed only by later bars | `SmcDetector.detectStructure` | Look ahead: the same break got another invalidation price once later bars came. Fixed, see `EngineTest` |

A search for TODO, FIXME, HACK and `NotImplementedError` in main Kotlin code found nothing. There is no `GlobalScope` and no `runBlocking`.

Older open defects stay in `FOT_DEFECT_REGISTER.json`: DEF-015 (book only as snapshots; the stream is built but was never connected to the exchange), DEF-016 (one live source without an account), DEF-048 (crash in Compose on the emulator; the likely cause is the test rule).

## 6. Data providers

| Provider | Finding | Evidence | State |
|---|---|---|---|
| Binance spot, public data | Works without an account | Code and tests. `data-api.binance.vision` answers here | In use |
| Dukascopy, direct tick files | The host refuses direct downloads | One request to `datafeed.dukascopy.com` on 2026-12-25 was answered with 429 and "For instructions, see: wiki.dukascopy.com/en/development/data-export". That page is not reachable from this environment. A web search describes it as a paid storage bucket where the reader pays | Not used. FOT does not go around it |
| Dukascopy, files of the owner | BI5, CSV and ZIP can be imported | `Bi5Bars`, `DatasetFileImporter` | In use |
| JForex SDK, demo account | Prices only | `JForexSdk`, V5-DEC-14 | Built. Needs the owner's account |
| Myfxbook | Documented interface with login, 100 free requests a day | https://www.myfxbook.com/api, read through a web search only | Built after two published clients of this interface (`myfxbook-api-client` 1.0.4 for Node.js, `myfxbook` 0.1 for Python), because the site answers this environment with a check for browsers (HTTP 403). Never tried with an account |
| Rithmic | The protocol files are given out by Rithmic only | https://rithmic.com/apis, read through a web search only | BLOCKED |
| XM sentiment | No public interface found | Web search | BLOCKED |
| CFTC positions | Public weekly data | `CftcPositions` and its test | In use |

## 7. Decisions of the owner that bind this work

`fot-v5/11_DECISIONS_REQUIRED.md` has the full list. These matter most:

- V5-DEC-08: no screenshot tests.
- V5-DEC-10: calm look, movement only from real events.
- V5-DEC-11: no path for orders with real money. V5-DEC-21 refines it for demo orders.
- V5-DEC-22: Anthropic, OpenAI and Gemini beside OpenRouter, one at a time (`docs/OMEGA_AI_PROVIDERS.md`).
- V5-DEC-23: Myfxbook as a source for the positions of small traders, only with the owner's own account. It changes the row "Not built" of `PHASE04_SOURCE_DECISIONS.md`, because the OMEGA contract asks for this source.
- V5-DEC-13 and 14: the bot check of the bank is not worked around.
- V5-DEC-15: the chart fills at least 70 % of a phone screen.

## 8. What cannot be checked here

There is no phone and no emulator (`/dev/kvm` is missing), no key of an AI provider, no broker account and no signing key. Results that need them are marked BLOCKED or open, never passed.

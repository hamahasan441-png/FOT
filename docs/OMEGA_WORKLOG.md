# OMEGA: work log

Newest entry last. Each entry says what was run, how it ended and what comes next, so that a new session can go on from here.
Numbers are copied from the output of the commands. What was not run is named.

**Next step:** see the end of the last entry.

## 2026-12-25, session 1

### Baseline of the unchanged code, commit `460320a5`

Machine: a container with 4 cores and 15 GB, JDK 21, Android SDK 36. No phone and no emulator.

| Command | Exit code | Result |
|---|---|---|
| `./gradlew testDebugUnitTest` and the `test` task of the 13 JVM modules, as in CI | 0 | 1,950 tests, 0 failed, 9 skipped, 19 min 51 s |
| `python3 tools/phase2/scan_phase2.py`, `phase21`, `phase22`, `phase23`, `phase24` and their `verify_artifacts.py` | 0 | No finding |
| `python3 fot-p1/tools/validate_p1.py` | 0 | |
| `tools/v5`: unit tests, `scan_tokens.py`, `contrast_check.py`, `scan_shell.py` | 0 | |
| Python tests of `dukascopy_ingestor`, `vectorbt_worker`, `jforex_bridge` | 0 | |
| `go test ./...` in `services/bitfinex_adapter` | 0 | |
| `./gradlew lintDebug :app:assembleDebug :app:assembleRelease :app:assembleBenchmark :benchmark:assembleBenchmark :spike:chartbench:assembleDebug` | 0 | Lint: 0 errors, 42 warnings. App APK: debug 37,697,508 bytes, release 27,057,853 bytes (unsigned), 20 min 46 s |

`python3 tools/omega/test_summary.py` adds up the results of all modules.

Not run: the benchmarks on a managed emulator (this container has none; CI runs them and calls them "not acceptance").

### Found on the way

- OA-07, look ahead in `SmcDetector.detectStructure`: fixed.
- The first version of the new volatility change detector gave a false change in 79 % of made markets with one volatility
  (900 bars, 120 markets). With another measure and limit it is 2 %, and a doubled volatility is found after 24 bars (median).
- The first `TradeTape` with the stream computed all finished bars again on every step. They are kept now.
- The largest check of the World Model on made prices without memory: 64 markets, 1,377 signals, mean +0.034 times the risk
  before costs, t 0.79. So the rules earn nothing where nothing can be earned. The test in the repository uses 12 markets.
- DEF-048: with the usual Compose test rule an effect goes on, and draws, on a worker thread after `withContext(Dispatchers.IO)`.
  A test showed it (expected the main thread, was `DefaultDispatcher-worker-1`). `MainThreadRule` resumes it on the main thread.
- A stop behind the structure was not the same in the two simulators, because it depended on the price of the fill. It is now
  fixed at the close of the signal bar. The amounts can still differ when the next bar opens away from that close.
- The strategy search on made prices: a weak effect that was built in is found, and its best rule has t 5.4 on the part that
  was searched and 4.6 on the later part. On pure chance the 42 finalists earn +0.194 R on the first part and -0.044 R later.
- `/x`, an empty folder outside the project, was made in the container by a command with an empty variable. It holds nothing.

### First regression of the changed code

| Command | Exit code | Result |
|---|---|---|
| `./gradlew --continue testDebugUnitTest`, the `test` tasks of the JVM modules, `:benchmark:compileBenchmarkKotlin` | 1 | 1,889 tests ran, 2 failed, 14 min 24 s. Modules without a change were up to date and are not in this number |
| `:core:strategy:test :core:autonomous:test`, 5 groups of `:core:p23:test`, `:app:compileDebugUnitTestKotlin`, after the repair | 0 | 0 failed |

Both failures were in `CatalogsTest`. One was the number of entries, which grew by a family of strategies, two algorithms and an
indicator that are new. The other was a defect: a strategy without a rule of its own for the exit was shown as "Exit: close below 0".

Not run on the changed code yet: lint, the APK builds, the scans of `tools/`, the benchmarks. CI runs them after the push.

### A failed check on the main branch after the merge of pull request 58

`TerminalUiTest.aPathTakesCornersUntilTheLastOneIsTappedAgain` failed in CI on `d08d0596`. The same files had passed twice on
`d92f9178`, so it was a matter of time. `C01ChartInstrumentTest.panningCreatesNoPaint` failed in the clean run here (10 paints before, 13 after).

- **Cause, proved:** a test that lets the first reading of the engines arrive between the third and the fourth tap gave 0 drawings and 3 new paints. With the reading there before the first tap it gave 1 drawing and 0 paints.
- **Repair in the app (DEF-053):** a reading that arrives while a drawing tool is chosen does not widen the price scale.
- **Repair in the tests:** tests that count paints or places wait for the first reading.
- The clean run was stopped for this and starts again from the repaired files.

| Command | Exit code | Result |
|---|---|---|
| Clean run over `3b85856b`, stopped by hand before lint and the APK files | - | `:app` tests: 1 failed (`panningCreatesNoPaint`) |
| Eight chart test classes of `:app` after the repair, with the new test `aReadingThatArrivesWhileTheOwnerDrawsDoesNotMoveTheChart` | 0 | 60 tests, 0 failed, 2 min 8 s |

### Next step

Phase G: put the search, the frozen baseline, the critique and the exact dates into `MissionRunner`, then the form and the Lab.

### Slice: missions with exact dates, search, baseline, form, Lab and export

What a person sees: Research has a form with market, first and last day, an optional idea and limits for time, tries, storage and AI
cost. "Start Backtest" opens the OMEGA Lab on the whole screen. It shows the chart, the queue, the claims with their false-when rule, the
strategies and their line of descent, the windows, the comparison with the frozen baseline, the rejected rules, the evidence and the use
of resources. A mission can be paused, continued, cancelled after a question, and saved as a ZIP that says whether a rerun gave the same.

| Command | Exit code | Result |
|---|---|---|
| `:core:model:test`, `LiveResearchTest`, `MissionExportTest`, `MissionRunnerTest`, `OmegaMissionTest`, `QxResearchBridgeTest`, `:feature:autonomous:testDebugUnitTest`, 62 tests of `:app` | 1 | 226 tests, 3 failed. Two did not know that the Lab has no bars, one clicked before the data was imported |
| The three repaired tests with the rest of their suites, and lint of the two feature modules | 1 | 1 failed: the Lab showed the demo market until the first event of the mission. That was a fault of the app and is repaired |
| `OmegaLabUiTest`, `MissionUiTest`, `LiveResearchUiTest`, `:feature:autonomous:lintDebug` | 0 | 0 failed, lint 0 errors |
| All scans in `tools/` and their 26 tests | 0 | |

CI on `50a065e4`: tests, scans and APK builds passed, lint failed with 4 `NewApi` errors in `:feature:autonomous`. `java.time` needs
library desugaring below Android 8, which only `:app` had. The module has it now.

DEF-049: a rule whose target was 1.5 to 1.87 times its risk could never be tested. Fixed.

Search on made prices: a weak effect that was built in is found. On pure chance 42 finalists earned +0.194 R on the searched part and
-0.044 R on the later part, so the later part is the one that counts.

Not run for this slice: the whole regression, the release build and the benchmarks. CI runs the first two after the push.

### Slice: Smart, Pro and X on the one chart

What a person sees: a small line above the chart says BUY, SELL, WAIT or NO TRADE, with the reason. A tap opens the whole reading: the
levels, what makes it wrong, the evidence for and against, what is not known, the saved signals and how they ended, and one line for each
of the 24 engines. Smart shows entry, stop and target. Pro adds levels and order flow. X adds the scenarios after the last bar. All three
show the same reading. A guess from the running bar carries a question mark and is never saved. A saved signal never changes.

The work runs on one background thread. On this computer, not on a phone, a first reading of 5,000 bars took 579 ms and the next bar 526 ms.

The series on the active chart is now asked for every 5 seconds and gets 2,000 bars, because the tested chances need 1,400.

| Command | Exit code | Result |
|---|---|---|
| `ChartReaderTest` and all tests of the live feed | 0 | 71 tests, 0 failed |
| 14 test classes of `:app` that touch the chart | 1 | 89 tests, 1 failed: it expected 499 bars, and the feed loads more now. The test was changed |
| Live data, readings, Lab, missions, lint of both feature modules, `:app:assembleDebug` | 0 | 109 tests, 0 failed, lint 0 errors |
| Live data, readings, replay, order flow, paper desk, `:core:autonomous:test`, `:core:charts:test` | 0 | 398 tests, 0 failed |
| All scans in `tools/` and their 26 tests | 0 | |

DEF-050: `java.nio.file` does not exist on Android 7. The library for older versions now brings it. The debug APK was read to check it.

Not run for this slice: the whole regression, the release build and the benchmarks. A notification of the phone for a new signal is not
built yet.

### Slice: smooth chart, frame times, profiles, notifications, storage and deletion

What a person sees:

- The chart follows the finger by parts of a bar and glides on after a flick. With "remove animations" on the phone it does not glide.
- Settings has a page with frame times: how many frames were shown, the middle, the slow ones (p95, p99) and the late ones, with a copy
  as text. The numbers are counted on the phone and go nowhere.
- Three profiles for research: Eco, Balanced and OMEGA. They change how much of the phone a mission may use, never a rule of validation.
- Notifications, off until the owner switches them on: a new confirmed signal of a chosen market, and the end of a mission. Android
  decides when an app that is not open gets time, so a signal can be told later than it was made. The text says when it was made.
- Storage: how much each part of the saved data needs, delete the lists of finished searches, or erase everything after writing DELETE.

What moving the chart costs, measured on this computer with drawing in software (before is `ae8fe3c1`):

| Step of the finger | Move, p50 before | Move, p50 after | Move, p95 before | Move, p95 after |
|---|---|---|---|---|
| 3 px | 0.67 to 0.90 ms | 1.02 to 1.25 ms | 2.08 to 2.88 ms | 2.35 to 2.66 ms |
| 30 px | 1.36 to 2.08 ms | 1.54 to 2.02 ms | - | - |

Drawing took 3.2 to 4.6 ms in both. So the chart is **not faster**. It is smoother, because it moves at every step, at about the same
cost. No phone was measured, so nothing is said about 60, 90 or 120 frames per second.

| Command | Exit code | Result |
|---|---|---|
| Unit tests of all modules with `lintDebug`, first time | 1 | 1,830 tests, 1 failed. Lint: 1 error in `DiagnosticsSection`, repaired |
| The same again | 1 | 1,830 tests, the same one failed: `TradeFlowUiTest` waited 60 s. Lint passed |
| `TradeFlowUiTest` after other classes in one process | - | With the new `MainActivityTest` before it 4 of 7 runs hung, without it 0 of 5, after the repair 0 of 8 (DEF-051) |
| `:app:testDebugUnitTest lintDebug --continue` on the final code | 0 | 362 tests of the app, 0 failed. Lint: 0 errors |
| `testDebugUnitTest` and the `test` tasks of the JVM modules on the final code | 0 | No result out of date, 0 failed |
| All scans in `tools/`, 26 tests of `tools/v5`, 6 of `tools/omega` | 0 | |

A run of the task `test` of all modules also started the tests of the benchmark build, and those of the screen failed at their start: the
empty screen for Compose tests is only in the debug build. CI does not run them. It is no fault of the app.

Found on the way: the watcher for signals believed that no bar had ended, because it used an old difference between the clocks of the phone
and the exchange. It asks for the time at each look now. The filter engine called a market with bars on weekends "closed". Both are repaired.

Not run for this slice: the release build, the benchmarks, the Python and Go tests of the services. A notification was not seen on a phone.

### Slice: the check before every order, the stop button, paper orders and the locked demo adapter

What a person sees:

- The page Paper trading begins with "Your paper orders": the account, what it lost today, this week and from its highest value, a stop
  button, a form, waiting orders, open positions, finished trades and a record. `docs/OMEGA_ORDERS.md` holds the rules.
- "Largest allowed size" counts the size from the limits. "Check" shows every check. Only an order that passed can be sent, for 30 seconds.
- Settings, Paper trading and risk: the limits, a new paper account, and where orders can go. Demo is locked, real money is not there.
- A reading of the live market with an idea has a button that takes its levels into the form. The size stays empty.
- The line at the bottom of every screen says PAPER, how much is open, and whether orders are stopped.

Found on the way by the new tests, all repaired:

| What was wrong | What it would have done |
|---|---|
| The clock of the phone was used while the exchange had not been asked | With a wrong clock a stop that was reached while FOT was closed would not have been seen |
| Without a network the page showed no open position | The owner would have thought that nothing was open |
| The bars up to now counted as looked at, also when the exchange had not finished the last one | One minute could have been skipped |

The names of the order interface were read from the SDK of the bank (version 2.13.99, SHA-256 as in `sdk.lock`): the amounts are told in
units and taken in millions, and the SDK itself says whether an account is a demo. No login was made and no order was sent.

| Command | Exit code | Result |
|---|---|---|
| All module tests with `lintDebug --continue` in one foreground run | 124 | Stopped after 10 minutes by the time limit. No result; run again in the background |
| The same again, to its end | 0 | 2,204 tests, 0 failed, 10 skipped. Lint passed |
| `OwnerOrdersTest`, `PaperDeskUiTest`, `P22UiTest` after the last change of `OrdersController` | 0 | 0 failed |
| `JForexDemoBrokerTest` with the API file of the bank in `FOT_JFOREX_SDK` | 0 | 8 tests, 0 failed, 0 skipped. Without the file one of them is skipped |
| Scans in `tools/`, `check_orders.py`, `check_traceability.py`, 12 tests of `tools/omega` | 0 | |

Not run for this slice: the release build, the benchmarks, the Python and Go tests of the services. No phone was used.

### Slice: the account in the simulator, the stress tests, fills at quotes and the choice of the method

What a person sees:

- The page of a tested rule has the section "With your account". It asks for the size of the account, its currency, the
  deposit and the risk of a trade, and counts the same trades again with units of a lot, the smallest order, the deposit, the stop out
  and the exchange rate of each bar. A trade that the account cannot hold is left out and named. The verdict of the rule does not change.
- "At the real bid and ask" on the same page fills the trades at saved quotes when tick files of these days were imported, and says what
  that costs.
- A mission has more tests before a rule is accepted: later fills, and bars that are missing. How a rule did in other states of the
  market is written down and decides nothing.
- A search begins with the methods that finished searches of this phone found useful. The return of a rule is never used for that choice.
- The panel of a reading has a part "What research found here": what was tried on this market, which formulas held, what did not work and why.

A mission that began before this version keeps its old set of tests. The design is part of the hash of the plan, and a test holds the hashes
of both designs fixed.

Known limits: trading hours are known only for currencies, metals and datasets with a calendar. The part "What research found here" was seen in tests of
its text and not on a phone.

| Command | Exit code | Result |
|---|---|---|
| Unit tests of all modules with `lintDebug --continue`, in the background | 0 | 2,230 tests, 0 failed, 10 skipped. Lint passed. 16 minutes |
| `RunReplayUiTest`, `MissionUiTest`, `ReadingUiTest`, `OwnerOrdersTest` before that | 0 | 0 failed |
| All scans in `tools/`, the five checks of artifacts, 26 tests of `tools/v5`, 12 of `tools/omega` | 0 | |

Of the 10 skipped tests 8 are benchmarks that run only on demand, and 2 need the SDK file of the bank (`FOT_JFOREX_SDK`). One of these two
ran with the file in the slice before.

Not run for this slice: the release build, the benchmarks, the Python and Go tests of the services. No phone was used.

### Slice: the AI provider is the choice of the owner

What a person sees in Settings, Master AI:

- One provider and one model at a time: OpenRouter as before, and now Anthropic, OpenAI and Gemini directly. Each has its own key, encrypted
  on the phone. A key is never shown again and can be deleted.
- OpenRouter tells its prices. The three others do not, so the owner writes down the price of the model and nothing is sent without it. Before
  each request the highest possible cost is reserved from the limit, and the tokens that the provider counted are shown afterwards.
- While an answer comes, the screen says how much of it has arrived. When a provider asks to wait, FOT waits that long or says that it did not.

The wire formats were written from the documentation of Anthropic and from the published schemas of OpenAI and Google, because the documentation
pages of these two cannot be reached from here. Every format is tested against recorded forms of answers on a local test server. **No request
went to a real provider**, so the first real answer of each one is still to be seen.

Found on the way: Gemini arguments that are no object were taken as an empty call. They are a broken answer now. The scan for network addresses
knows the new hosts by file and full address (V5-DEC-22).

| Command | Exit code | Result |
|---|---|---|
| Unit tests of all modules with `lintDebug --continue`, in the background | 0 | 2,250 tests, 0 failed, 10 skipped. Lint passed. 13 minutes |
| `AiSessionTest`, `AiModelUiTest`, `SavedFilesTest`, the tests of `:core:security` before that | 0 | 0 failed |
| All scans in `tools/`, the checks of artifacts, orders and the matrix | 0 | |

The 10 skipped tests are the same as before: 8 benchmarks on demand and 2 that need the SDK file of the bank.

Not run for this slice: the release build, the benchmarks, the Python and Go tests of the services. No phone was used.

### Slice: Master AI reads and plans with typed tools

What a person can ask for now, in the chat or in a task:

- which data is on the phone, what a mission found, and how several missions compare;
- all 24 engines in one call, with the engines that had no data and what they lack;
- a mission written down as a suggestion. Nothing starts before the owner presses the button;
- rules put together from fixed parts and tested with the same simulator as everything else;
- the last change that a task made to the chart, taken back.

There are 52 tools. No tool changes a risk limit, a rule of the tests or the untouched bars, and none reaches an order. Tests put hostile text
into file names, data, notes and answers: it stays text, and no permission grows from it.

Found on the way: the comparison of missions gave at most 2 records, so a third mission was refused. It takes 20 now.

| Command | Exit code | Result |
|---|---|---|
| Unit tests of all modules with `lintDebug --continue`, in the background | 0 | 2,265 tests, 0 failed, 10 skipped. Lint passed. 14 minutes |
| `ResearchToolsTest`, `ChartControlTest`, `AgentRunnerTest`, `AgentToolRegistryTest`, `MasterAiChartTest`, `AiProposalsUiTest` and 8 more before that | 0 | 0 failed after 4 repairs |
| All scans in `tools/`, the checks of orders and the matrix | 0 | |

Not run for this slice: the checks of artifacts, the release build, the benchmarks, the Python and Go tests of the services. No phone was used and
no request went to a real AI provider.

### Slice: all work in one list, and the microphone on every screen

- **Work** shows in one order what waits for the owner, what runs, what is planned and what ended: missions, tasks of Master AI, studies and
  downloads. Each line says what it needs next. Planned missions run one after the other. A hot phone, a low battery or little free storage
  holds the queue, and the list says so.
- The microphone is on the chart, in Research and in the Lab. The words are shown before they are sent, can be cancelled, and typing always works.

| Command | Exit code | Result |
|---|---|---|
| Unit tests of all modules with `lintDebug --continue`, together with the next slice, in the background | 1 | 2,293 tests, **1 failed**, 10 skipped. 14 minutes |
| `AiProposalsUiTest`, `MissionQueueTest`, `MissionUiTest`, `MissionPowerTest`, `VoiceUiTest`, `VoiceWideTest` after the repair | 0 | 0 failed |
| `lintDebug --continue` of all modules after the repair | 0 | |

The failure: the proposal of a mission stood twice on the screen, in its own panel and in the new list. The list leaves out the mission that the
panel shows. Only `WorkSection.kt` changed after the full run. The full run is repeated with the next slice.

### Slice: way back to an older model, handled errors, later bars, restart

- The registry of level models shows the calibration of every version and can go back to an older one.
- Errors that the app survives are kept (the newest ones, without prices, keys or texts of the owner) and are shown in Diagnostics.
- `LaterBarsTest` calculates all engines, formulas and indicators again with later bars added. Nothing that was known before changes.
- `check_secrets.py` looks for keys in every file, `check_dependencies.py` asks the open database of known problems about every library. Both run
  in CI.
- Forms, the mission and the chart survive a turned phone and a killed process. A full phone and a refused permission are said in words.

The checks are those of the table above. All scans in `tools/`, the checks of artifacts, orders, keys and the matrix ended with exit code 0, and
so did the 21 tests of these checks.

**Not proved:** `check_dependencies.py` was never run against the real database, because `api.osv.dev` is refused by the network of this session.
Its tests use made answers. Not run: the release build, the benchmarks, the Python and Go tests of the services. No phone was used, so the
microphone was tested only with a made recognizer.

### Slice: other markets beside the chart, a list of news, and small traders

- **Compare with other markets.** Up to three live markets, and every other chart on the screen with the same bar size, are read next to the
  chart: until when they go, how many bars they share, how alike they move, and since when their highs or lows disagree (SMT divergence).
  This is context. A test makes sure that it never changes the verdict.
- **Scheduled news.** The owner writes announcements down or reads them from a file. The news filter used to say "unknown" always, because no
  list existed. It still says so before the list starts and after its last entry.
- **Positions of small traders** from Myfxbook with the owner's own account. The password is sent once, as the site wants it, and is not kept.
  The session is encrypted. FOT asks at most every 15 minutes. A value older than 6 hours is not used.
- Errors of the engines in `V4IntelligenceCoordinator`, `MasterTrader` and `RegimeModel` are kept for Diagnostics (OA-05, OA-06).

The owner allowed two more hosts for this environment, so two checks ran for the first time:

| Command | Exit code | Result |
|---|---|---|
| `check_dependencies.py` on the libraries of the release, against `api.osv.dev` | 0 | 158 libraries, 0 known problems |
| The same with `log4j-core:2.14.1`, to see that it finds something | 1 | 8 known problems, as expected |
| One request to `https://www.myfxbook.com/api` | - | HTTP 403, a check for browsers. It was not worked around |
| `SwingSplitsTest`, `CrossMarketsTest`, `NewsListTest`, `MyfxbookOutlookTest`, `WorldModelTest`, `ChartReaderTest`, `LaterBarsTest`, `:core:security` | 0 | 0 failed |
| `ReadingUiTest`, `NewsUiTest`, `CrowdUiTest`, `SourcesUiTest`, `PositionsUiTest`, `DiagnosticsUiTest`, `MainActivityTest`, `TerminalControllerTest`, `LiveDataTest` | 0 | 0 failed |

The full run of all modules comes with the next slice. **No sign-in at Myfxbook was made.** The form of its answers comes from two published
clients, so the first real one is still to be seen.

### Slice: files of the version before OMEGA

The unchanged tests of commit `460320a5` ran once more and kept the 1,321 folders and names that they wrote. The new code then read them.

| Command | Exit code | Result |
|---|---|---|
| Tests of the old version (`:app:testDebugUnitTest :core:p23:test :core:autonomous:test`), folders kept | 0 | 19 minutes |
| `OldFilesTest` over all its app folders: 1,540 records of 26 kinds, among them 9 missions, 10 frozen plans and 1,316 tries | 0 | Every value of the old text is in the new one. All 10 plans were prepared again from their data and gave the hash that they were saved with. No file was put aside |
| A wider look, also over the files of the core tests: 5,804 records, among them 81 plans | - | No value was lost. Used once, not kept as a test |
| `OldFilesTest` with `app/src/test/resources/old_files.zip`, six small folders of the same run | 0 | Runs with every test run |

Left out: the folders of `AppBackupTest`, which hold letters instead of records, and one in which a test damages a file on purpose. The files are
those of tests, so their content is made up. No file of a real phone was read.

### Slice: two markets side by side

A bar can carry the high, low and close of a second market with the same open time. `SideBySide` makes such a dataset from two saved ones, and
only when their times are exactly the same, at least 95 % of the bars have a partner, and neither is made up while the other is real.

- Four starting formulas and two parts of a strategy read the second market: a new extreme that it does not make (SMT), and which market moved further.
- The reserved bars stay reserved: a pair and its two parts share bars, so the smallest limit of them counts for all (`sameBars`).
- A rule that needs the second market gets no paper slot, because live bars do not have it. It says so.
- Fingerprints of data without a second market did not change.

| Command | Exit code | Result |
|---|---|---|
| All modules (`testDebugUnitTest`, the `test` tasks, `lintDebug`) | 1 | 2,329 tests, 1 failed, 10 skipped, 15 min 37 s. The failed one, `LaterBarsTest`, made markets without a second one |
| `LaterBarsTest` after the repair, now also with the formulas that compare two markets | 0 | 0 failed |
| Every scan of `tools/`, the Python tests, `go test ./...`, the JForex bridge test, as in CI | 0 | No finding |

In the made market with a built-in lead the mission found it. The report still says that no rule passed every test.

### Slice I2: gaps found by the second reading of the contract

| Sentence of the contract | What was missing | Now |
|---|---|---|
| §8 report: Sharpe, Sortino, turnover, exposure, tail losses, intervals | The numbers of a tested rule named only a part of them | `RunNumbers`: on the page of the rule, in the report (`mission-report-4`) and as `numbers.csv` in the export |
| §3 instruments from the provider, search, favorites | A pair had to be typed | "Show all pairs" reads the list of the exchange; the watchlist can be searched |
| §4 follow live, autoscale, reset, haptics | No way back to the newest bar, and a reset kept the stretched prices | A button, a full reset, a light touch when the crosshair is set |
| §7 "validate dimensions" | A formula could add a price to a volume | `FactorUnits`: such a formula is not searched, proposed or stored |

- **A defect found by a new test:** the mean of the worst 5 % (`TailMetrics.cvar`) counted 6 of 100 results because of rounding. Repaired, with its own test.
- 12 of the 443 published formulas mix units (alpha101_001, 018, 028, 084; gtja191_010, 017, 026, 054, 154, 173, 180, 191). They stay readable and say so.
- The list of the exchange was read once for real: 1,389 pairs, 388 KB.

| Command | Exit code | Result |
|---|---|---|
| Nine test classes of this slice | 0 | 0 failed, 5 min 43 s |
| All modules (`testDebugUnitTest`, the `test` tasks, `lintDebug`) | 0 | 2,338 tests, 0 failed, 10 skipped, 24 min 24 s. Lint: 0 errors; 28 warnings in `:app` |
| Every scan of `tools/`, as in CI | 0 | 19 commands, no finding |

### Slice I3: the second pass over the contract

Every sentence of sections 3 to 11 was compared with the code once more. Four things were missing:

| Sentence of the contract | Now |
|---|---|
| §10 "Secure backups" | A password can lock the backup file: PBKDF2-HMAC-SHA-256 with 600,000 rounds, then AES-256-GCM in pieces of 64 KB. A cut, moved or changed piece is noticed. The password is never stored |
| §5 "performance measurements" of each engine | The runtime keeps the time of the last calculation of each engine, and the page of a reading names the three slowest |
| §9 "user memory" | The owner can write up to 400 letters that go with every task of Master AI. The offer of a task says so. A key that is pasted there is taken out before it is stored |
| §8 "Separate signal time, confirmation time, order submission, fill and exit" | The engine kept them apart; the exported trades now have one column for each |

Keys of Google (`AIza…`) are now also taken out of logs and left out of backups.

| Command | Exit code | Result |
|---|---|---|
| `LogRedactorTest`, `BackupLockTest`, `AppBackupTest`, `WorldModelTest`, `ChartReaderTest`, `MissionExportTest`, `ConversationStoreTest`, `AgentRunnerTest` | 1 | 65 tests of `:core:p23`, 1 failed: a small file has one piece only, so a cut looks like a wrong password. The test now uses a longer file, and the text on the screen names both causes |
| `AppBackupTest`, `BackupLockTest` after that | 0 | 0 failed |
| Six test classes of `:app` | 1 | 28 tests, 1 failed: the test looked for a button that is hidden while an offer waits |
| `MasterAiTaskTest` after the repair of the test | 0 | 0 failed |

## Release phase, 26 December 2026

The code is the commit `6a359f94`. The owner merged pull request 59, so `main` holds the same files (`286072d7`).

| Command | Exit code | Result |
|---|---|---|
| Clean build with all tests, `lintDebug` and five app files (`final.sh` of the session; the command stands in the final report) | 0 | 2,333 tests, 0 failed, 10 skipped, 23 min 15 s. Lint: 0 errors, 42 warnings, 19 hints |
| `./gradlew :core:network:test` | 0 | 14 tests, 0 failed. The list of the clean build had left this module out; together 2,347, as many as stand in the source files |
| `./gradlew :core:p23:chartLayerBenchmark` | 0 | 600 bars: p50 0.50 ms, p95 3.1 ms. A computer, not a phone |
| 23 scans and service tests | 0 | 0 failed |

Sizes, SHA-256 and signing state of the files: `OMEGA_FINAL_REPORT.md`, section 10. The checks on GitHub were not waited for.

## 2026-12-26, session 2: the directive "Autonomous Scientific Market Intelligence"

The directive was compared with the code section by section. Most of it was already built by the OMEGA sessions before.
The matrix of its 27 sections and 18 scenarios is `docs/OMEGA_SCIENCE_MATRIX.md`. This session built what was missing
and could be built without a phone, an account or a key.

### Slice S1: what comes before large moves

| Requirement | Now |
|---|---|
| §10 "Conditions before major price movements", "negative examples and control groups" | `MoveStudy`: one sample in every horizon, so no two samples share a future. A sample whose next horizon holds one of the largest moves is a case; ordinary samples of the same hour are its controls. Up against down is a second contrast |
| §13 "Multiple-testing correction" | `MultipleTesting`: the earlier half finds with Benjamini-Hochberg, the later half confirms with Holm. Checked against statsmodels and scipy |
| §6 B, the example "conditions that precede major Gold M5 movements" | A mission with this text gets the topic "Conditions before large moves"; Master AI gets the tool `StudyMoves`. Both stop before the reserved bars, count every condition as a trial and store the answer, also when nothing held |

- **A defect of the first design, found by its own test:** it took the first bar of each large move as the case. On a random walk the body of that bar then "predicted" the side, because the bar was chosen by its neighbour. The sampling on a fixed grid replaced it.
- Null check on made prices: 20 random walks of 30,000 bars, 20 tests each, 400 tests. Found on the earlier half: 0. Held: 0. A planted condition (quiet bars before a burst) is found and held.

### Slice S2: the opposite claim, Parquet, the name of the button

| Requirement | Now |
|---|---|
| §6 B "opposite hypotheses", §6 C "Test the opposite hypothesis" | `against` in the rule language: it sells where the rule buys. It is a trial of its own; the fast screen and the backtest give the same trades for it |
| §7 "Parquet" | `ParquetFile` reads flat files: no compression, Snappy or Gzip; pages of version 1 and 2; dictionaries; INT96 times. One page of each column is held at a time. Zstandard, LZ4, Brotli, decimals and nested columns are refused by name. The rows then pass the checks of every CSV. The picker of the import offers Parquet files |
| §8 "START RESEARCH" | The button that was named Start Backtest is named Start Research |

- The test files of Parquet were written by pyarrow 27 (`tools/omega/make_parquet_fixtures.py`), and so was the CSV that each must give. Their prices are made up. pyarrow was removed from this machine afterwards, because a test of `services/dukascopy_ingestor` passes only without it (its check of the notes matches the note of the missing pyarrow).
- A damaged byte at 900 random places ends with a refusal or a read, never with a crash.
- A finding of this session that was wrong and was taken back: the drift alarm `DegradationMonitor` seemed to be called by no production code. It is called through `StrategyReviewSignals` in the same file. Row 9.4 names it again, now together with the test of a rule on new prices.

| Command | Exit code | Result |
|---|---|---|
| `MultipleTestingTest`, `MoveStudyTest`, `MoveResearchTest`, `ResearchGoalTest` | 1, then 0 | The first design failed the random walk with seed 2; after the redesign 8 + 8 + 3 + 5 tests, 0 failed |
| `CatalogsTest`, `V4AgentIntelligenceTest` and the other tests that count tools | 1, then 0 | They expected 52 tools and 84 algorithms; now 53 and 85 |
| `ParquetFileTest`, `StrategyDnaTest`, `DatasetFileImporterTest` | 0 | 13 + 12 + 9 tests, 0 failed |
| `./gradlew testDebugUnitTest test --continue` | 1 | Every task that CI runs: 2,382 tests, 0 failed, 10 skipped, 23 min 3 s. Failed: `:app:testReleaseUnitTest` and `:app:testBenchmarkUnitTest`, which CI does not run: 318 of 542 and of 397 tests, all because Robolectric finds no `ComponentActivity` in the manifest of those variants. Not caused by this work |
| Every scan of `tools/`, the Python tests and both services, as in CI | 1, then 0 | `scan_phase2.py` took a link in a comment of `ParquetFile` for an endpoint; the comment names the file without the link now |
| `ResearchToolsTest`, `ParquetFileTest`, then `:feature:autonomous` and `:app` (`testDebugUnitTest`) and `lintDebug`, after the last changes to the import screen | 0 | 13 + 13 tests of `:core:p23`, 30 of `:feature:autonomous`, 397 of `:app`, 0 failed. Lint: 0 errors, 43 warnings; those of `:app` all name newer versions of libraries |

Not run here: `go test ./...` (no Go code changed), the benchmarks on an emulator, anything on a phone.

### Next step

From `docs/OMEGA_SCIENCE_MATRIX.md`: an approved rule draws its signals on the live chart as a layer of its own, with its
version, and stops when the version is rejected (§18). Then a message of the owner during a mission becomes a new branch
of its graph (§6 C).

## Next level, 26 December 2026

The owner asked for it after the release: judge the engines on real prices, then volatility, then trust in a signal. A part stays only when it helps on
data that it has not seen. Numbers and methods: `ENGINE_EXAM.md`.

| Part | Result | In the app |
|---|---|---|
| N1, exam of the engines | No engine and no signal rule has proof on ten markets. On 1H the signals of all five markets lose after costs | "Do the engines help?" in Research. Buy and Sell say "not tested", "unproven" or "held in the past", also in alerts and for Master AI. Proven wrong-way engines are silent. The owner can let only proven engines speak (V5-DEC-24, open) |
| N2, volatility forecast | GARCH and HAR together were better than the old rule in 20 of 20 measurements | Width of the scenarios, and the usual move of the next 20 bars in X mode |
| N3, trust in a signal | Looked clear on ten markets, failed on five new ones | Nothing. The measurement stays in the test code |

The page of a reading also says what the costs of its plan take from the risk.

- **Found by a measurement:** one trade at a wild price (LINK, 12 March 2020) spoiled a forecast for years. A bar counts as ten usual moves at most.
- **Found by a new test:** the lower limit of a bar's size used later bars. Repaired before anything was shipped, and measured again.
- V5-DEC-23 was missing in the decision register. It stands there now.

| Command | Exit code | Result |
|---|---|---|
| `realDataCheck`, steps `exam`, `window`, `fan`, `trust` | 0 | Tables in `ENGINE_EXAM.md` |
| `VolatilityForecastTest` with two stricter tests | 1 | The leak above: 0.76335 against 0.76327 |
| `VolatilityForecastTest`, `EngineTest` after the repair | 0 | 0 failed |
| `ExamUiTest`, `ReadingUiTest`, `ScenarioUiTest`, `OwnerAlertsTest`, `OldFilesTest`, `ExamDeskTest`, `SignalTrustTest` | 0 | 0 failed |
| Clean build with all tests (now with `:core:network:test`), `lintDebug` and five app files | 0 | 2,374 tests, 0 failed, 10 skipped, 33 min 32 s. Lint: 0 errors, 41 warnings, 20 hints |
| 23 scans and service tests | 0 | 0 failed |

### The merge with main and the failed check of pull request 60

Pull request 61 (session 2 above) went into `main` first. `main` was merged into this branch; only `OMEGA_TRACEABILITY.md` and this file had conflicts,
and the rows and sections of both sides are kept.

One of the two check runs over commit `9a12cb43` failed, and the other one passed. Two tests of the chart waited 60 s for a reading of the engines and got none.

- **Cause (DEF-054):** Compose tells the screen about a changed state with a message on the main thread. All app tests run in one process, and between
  two of them Robolectric throws waiting messages away. When this message is among them, Compose takes it for sent and never sends another one. A test
  that switches the engines on and then only waits sees no new picture, and nobody asks for a reading. An app on a phone keeps its main thread, so the
  app itself does not have this defect.
- **Proof:** with the message of Compose switched off for the whole run (`GlobalSnapshotManager` replaced on the class path, outside the project), the
  same two tests of 19 failed, and no other one of these two classes. The log of the failed run does not show the lost message itself, so this is
  the best explanation and not an observation of that run.
- **Repair:** `mainTurn` in the app tests gives the notice at each turn of the wait. No test was left out.
- **Found by running all app tests with the message switched off:** 4 of 399 failed after this first repair, and both causes are repaired.
  - `MainActivityTest` (3 tests) proves that it leaves the message of Compose alive. It would have blamed itself for a loss in an earlier test. It
    now asks before it opens the screen, too. The first try asked while the screen was open and was wrong: an open screen gives the notice itself.
  - `ResearcherUiTest.theOwnerAsksForOneQuestionAndSwitchesItOnAndOff` runs a whole mission over six years of prices. The work takes 42 to 45 s alone on
    this machine, and the wait ended at 60 s. This one wait may now take 240 s, like the one of `ExamUiTest`. All other waits are as long as before.
- **Looked at and not the cause:** the reader of the chart (5,512 readings in a loop, none lost), memory, class loading, shared state of the engines.

| Command | Exit code | Result |
|---|---|---|
| `:app:testDebugUnitTest` of the merged tree in one process, as in CI, before the repair | 0 | 0 failed, 18 min 22 s. The failure comes only now and then |
| `ReadingUiTest`, `TerminalUiTest` with the message switched off, before the repair | 1 | 19 tests, 2 failed: the two of the check |
| 19 quick scans of `tools/`, with orders, keys and traceability | 0 | 0 failed |
| All app tests with the message switched off, after the first repair | 1 | 399 tests, 4 failed: the two causes above |
| The same after the second repair | 1 | 399 tests, 3 failed: only `MainActivityTest`, whose question came too late. The mission of `ResearcherUiTest` took 42 s |
| `MainActivityTest` after the third repair, as usual and with the message switched off | 0 | 3 tests each, 0 failed. Compose was heard before in the first run and not in the second, as it must be |
| `OmegaMissionTest`, `MissionRunnerTest` after the repair of DEF-055 | 0 | 0 failed, 4 min 57 s with the build |

**A second test failed on GitHub over the first repair, `47e32980` (DEF-055).** `OmegaMissionTest.aSearchThatIsStoppedGoesOnWithItsTrials` sent its first
stop 60 ms after the search began, and on that machine the search was over by then. It had failed once before, over `418005a0`. The stop now comes after a
number of trials, and the test demands three stops inside the search. `MissionRunnerTest` stops a study by the clock, too. Its first stop comes after 40 ms
and the study takes more than a second here, so it stays as it is.

Over the merged code with all repairs, commit `d41f41fa`:

| Command | Exit code | Result |
|---|---|---|
| Clean build with all tests, `lintDebug` and five app files | 1 | 2,409 tests, 0 failed, 10 skipped, 31 min 13 s. Lint: 0 errors, 42 warnings, 20 hints. One step failed: `:app:packageDebug`, which puts the debug app into its file |
| `:app:assembleDebug` again, then all five app files from a clean state | 0 | Both passed, 11 s and 2 min 8 s |
| 23 scans and service tests, as in CI | 0 | 0 failed |

Why the packaging step failed once is not known: Gradle printed no cause, and it did not come back. If it does, run it with `--stacktrace`.

### Next step

The owner chose that all engines keep their voice (V5-DEC-24). Open: the two steps named in session 2 above, and the candidates of the next level: funding, open interest and long/short ratio of futures, and lead and lag between markets.

## 2026-12-26, session 3: live data of the brokers, their pairs, Rithmic

The owner asked why the demo of Dukascopy showed no live data after the login, for every pair of each broker in a list, for Rithmic, and that research
and backtests work.

- **DEF-056, no live data after the login of Dukascopy.** The login worked, but nothing was added and nothing opened by itself: the owner had to add a
  market and tap *Show on chart*, so the chart kept the made-up prices. Now the main pairs of the broker (`Brokers.MAIN`, the ones the bank offers)
  are added, and the first one replaces the made-up prices of the active chart. A chart that shows a dataset or a replay is left alone. The same for
  Binance once it is switched on.
- **DEF-057, the list of followed markets was full at 20.** `JForexEngine` and the Termux bridge refused a 21st market. Both now drop the market asked
  for longest ago; the app first drops the oldest one that no chart shows, and says which one.
- **DEF-058, research could not use the bars of the bank.** Missions and backtests read saved datasets only. `BrokerHistory` asks the connected
  source for the past bars, page by page, and saves them through `CsvDatasetImporter`, with all its checks (*Keep past bars for research*).
- An empty list of instruments right after the login is asked for again five times, three seconds apart, and then said instead of shown as nothing.
- The watchlist lists every pair of each connected broker; while one is connected, only its pairs and saved datasets can be chosen.
- Rithmic stays BLOCKED: R|Protocol needs protocol files, a test login and Rithmic's conformance test. The settings list its 34 CME Group futures
  and say what is missing. `jforex.live` is NOT TESTED now: built, never tried with an account.
- 61 declarations of the main code are named nowhere else in it (mostly parts of the design system and contracts with their own tests). None was
  wired: none would change what the owner sees.

| Command | Exit code | Result |
|---|---|---|
| `:app:testDebugUnitTest` of 31 classes of research, backtests, live data and the terminal, `:feature:autonomous`, `:feature:workspace`, `:core:p23`, `:core:autonomous`, `:core:strategy` tests, with `--continue` | 0 | 1,760 tests, 0 failed, 10 skipped, 14 min 14 s |
| 23 scans and service tests, as in CI | 0 | 0 failed |
| `JForexMarket.java` compiled against JForex-API 2.13.99 and DDS2-jClient-JForex 3.6.51, checksums of `sdk.lock` | 0 | Compiled; nothing ran against the bank |

Not run here: the whole `testDebugUnitTest` of all modules, lint and the app files. Nothing was tried with a real account of Dukascopy or on a phone.

## 2026-12-26, session 3, part 2: the approved rule on the live chart

The owner asked for the first step of the next work: an approved rule that draws its signals on the live chart (§18 of
`docs/OMEGA_SCIENCE_MATRIX.md`).

- `ApprovedRuleLayer` (core/p23) runs the approved version of a market on the finished bars of its live chart, in `BacktestLabEngine`, with
  the costs of its plan and the warm-up of its tests. Only signals on bars after `knownToMs`, the last bar its research read, are kept: older
  ones helped make the rule and prove nothing. A trade that the bars end in is shown as open.
- It stops, and its chip says why, when the version is not the approved one any more (after a rollback), when its last decided test on new
  bars was worse, or while the CUSUM alarm on its paper trades stands. A promoted version cannot be rejected or changed (`PROMOTED_IMMUTABLE`),
  so these are the ways it stops. An undecided test after a worse one does not bring it back; a better one does.
- The chart draws it as its own layer (`RuleLayer`): a dashed line where the new bars begin, and its trades through the same
  `TradeOverlaySpec` as backtest and paper trades, with the new source *Approved rule*. A chip under the chart names the rule and its version
  and what it does now (*Long now*, *Out of the market*, *Stopped*). A tap shows the whole sentence and a switch that hides its signals. Only a
  live chart shows it: a dataset, the made-up prices or a replay do not.
- The rule runs on its own background thread, and only when the version, its tests or the bars change. Until then the chart draws the last
  answer.
- No order is sent, and the chip says so.

| Command | Exit code | Result |
|---|---|---|
| `:app:testDebugUnitTest` of 16 classes (the new `RuleLayerUiTest`, governance, rule versions, terminal, live data, trade overlays, replay, paper desk), `:feature:autonomous`, `:feature:workspace`, `:core:p23`, `:core:charts`, `:core:autonomous` tests, with `--continue` | 0 | 1,774 tests, 0 failed, 10 skipped, 14 min 10 s |
| `RuleLayerUiTest`, `TerminalUiTest`, `LiveDataTest` again after the chip took design tokens | 0 | 24 tests, 0 failed |
| The guard scans, V5 and OMEGA checks with their unit tests, as in CI | 0 | 0 failed. `scan_tokens` first failed on three `dp` values in `RuleLayer.kt`; they are tokens now |

Not run here: the whole `testDebugUnitTest` of all modules, lint and the app files. Nothing was seen on a phone. No real approved rule exists on
this machine: the tests make one, on the prices of a test exchange.

## 2026-12-26, session 4: the Dukascopy SDK on the phone

The owner sent a picture of Settings after the demo login inside FOT: *This phone lacks a part of Java that the SDK needs
(NoClassDefFoundError: Failed resolution of: Ljava/lang/management/ManagementFactory;)*.

- Cause: once the login server answers, the SDK builds its transport client, and `TransportClient.init` registers statistics of itself with
  `java.lang.management`. Android has no such package. The catch block there catches `Exception`, not the `Error` of a missing class, so
  the login ended. A Java image made here with `jlink` without `java.management`, `java.naming` and `java.rmi` gives the same error at
  the same line.
- `SdkRewriter` (core/p23) now changes, before D8, the names of five desktop packages in the class files of the SDK to stand-ins of FOT:
  `java.lang.management`, `javax.management`, `javax.naming`, `java.rmi`, `sun.security.action`. Only names in the constant pool change, so
  every other byte stays. 26 class files in 8 of the 49 files of the SDK change. The stand-ins (`jforex/shim`) have exactly the members
  that the SDK calls; a scan of every call into them found each one with its exact signature. Statistics are kept in memory and read by
  nobody, a lookup of a naming service finds nothing, and the heap is the one of Android.
- `JForexDexer` rewrites each file before D8, and its stamp holds the version of the rewriting, so a phone that turned the SDK into Android
  code before does it again once.

| Command | Exit code | Result |
|---|---|---|
| `SdkRewriterTest`: a class that calls the desktop parts, unchanged and rewritten, loaded where those parts are missing | 0 | 6 tests, 0 failed. The unchanged class fails as on the phone; the rewritten one runs on the stand-ins |
| `SdkRewriterSdkCheck` with the real SDK (`FOT_JFOREX_SDK`, 46 of its 49 files; three libraries of Maven Central answered 429) | 0 | The unchanged SDK fails to build its transport client with the error of the phone; the rewritten SDK builds it |
| `JForexDexer` over the real SDK, then a scan of the Android code | 0 | 46 files in 50 s here; no name of the five packages is left; a second call takes 3 ms |
| The login of `JForexEngine` with the rewritten SDK on a Java without those modules | — | It reaches the first network call, as before; the login server is not reachable from this machine |
| `:core:p23:test`, `:feature:autonomous:testDebugUnitTest`, `DukascopyTest` | 0 | 1,234 tests, 0 failed, 10 skipped |
| The guard scans, V5 and OMEGA checks, as in CI | 0 | 0 failed |

Not tested: the login on a phone, and every step of the SDK after the answer of the login server. A desktop part that only such a step
needs would show the same kind of message, with its name.

## 2026-12-26, session 4, part 2: past bars that tests download by themselves

The owner asked that the download of forex data be automatic, with its sources set up before, so that a backtest or walk-forward of any
pair gets its data directly (V5-DEC-25).

- `AutoHistory` (core/p23) plans what a test needs: stored bars when they cover 90 % of the days and end at most three days ago, else a
  download from the source of the market (Dukascopy with the owner's login for forex, metals, indices and commodities; Binance for crypto),
  or a sentence that says which login is missing. The days follow the bar: 30 of 1m up to 10 years of 1D, at most 250,000 bars.
- Backtest Lab and walk-forward on a live chart run on that long history and say so in their message ("On the stored history of BTCUSDT
  1H: <bars> bars, <from> to <to>."). A picked dataset and a replay keep their bars. When the source is not logged in, the test runs on
  the chart and the note says what to do.
- A research mission that stops with "No dataset" downloads its market and goes on, once per mission; when the source logs in later, the
  first waiting mission of that source goes on by itself.
- Research data has a data center: every pair by group, what is stored of it at 15m, 1H, 4H or 1D, a button per pair and one for the
  list, and the switch for the automatic download.
- One clock: the Binance source of the controller read the clock of the computer, while the terminal reads its own clock, which a test
  sets. The source measured an offset of 18 days to the test exchange and handed it to the terminal, and the import of downloaded bars,
  which refuses rows more than one day after its clock, cut the end of each download. The source now starts from
  `TerminalController.phoneNowMs()` and the import takes `realNowMs()`, the time of the exchange, like the plan of a download. On a phone
  both clocks were already the same. `PaperDeskUiTest` read the wake-up alarm against the clock of the computer; it now reads it against
  the clock of the test, which is the clock of the phone there.
- The fake exchange of the tests sent every bar from the start time at once. Binance sends at most `limit`, and the provider refuses an
  answer above its size limit, so the fake now sends at most `limit` bars, as the exchange does.

| Command | Exit code | Result |
|---|---|---|
| `AutoHistoryTest` (core/p23) | 0 | 5 tests: stored or downloaded, the 90 % rule, old and short history, the limit of 250,000 bars, sources and the reasons of a refusal, the market of an instruction |
| `AutoHistoryUiTest` (Robolectric, semantics only) | 0 | 4 tests: a backtest of a live BTCUSDT 1H chart downloads three years of hours once and a walk-forward reuses them; switched off, the chart keeps its bars; a mission without bars downloads six months and goes on; a forex mission without the login says what to do and downloads nothing; the data center lists the groups, downloads BTCUSDT 4H and says why EURUSD waits |
| `:app:testDebugUnitTest` | 0 | 409 tests in 93 classes, 0 failed |
| `:core:p23:test` | 0 | 1,202 tests, 0 failed, 10 skipped |
| `:feature:autonomous`, `:feature:workspace`, `:core:database`, `:core:designsystem`, `:core:security` (`testDebugUnitTest`), `:services:gateway:test` | 0 | 159 tests, 0 failed |
| The guard scans, V5 and OMEGA checks and `validate_p1`, as in CI | 0 | 17 of 17 passed |

Not run: the tests of the JVM modules that do not depend on core/p23, lint, the app files, and anything on a phone. For Dukascopy, only
the plan (`AutoHistoryTest`) and the shared download with the fake bridge (`DukascopyTest`) are tested; no automatic download of bank bars
runs in a test, and no login of the bank is reachable from this machine.

Not done: the free data feed of Dukascopy is still not used (its terms). The app named by the owner as the model for the look of the pairs
and of the data ("foxtrader") could not be identified; the owner was asked which one it is.

## 2026-12-27, session 4, part 3: pairs and older bars as in FoxTrader

The owner pointed to their own app, `hamahasan441-png/Foxtrader`, as the model for Dukascopy data, pairs and how data comes in
(V5-DEC-26). It was read at `ada632b`; nothing was changed there.

- What FoxTrader does for Dukascopy prices: it asks `jetta.dukascopy.com/v1/candles/...` with an `aws-waf-token` cookie that a hidden
  WebView collects by solving the bot check of the bank, with a browser `Origin`, `Referer` and `User-Agent`, and falls back on the
  `.bi5` files of `datafeed.dukascopy.com`. FOT does not copy that: it goes around a block that the bank puts against apps, which
  V5-DEC-13 already rejected, and the free feed is the one that Phase 04 and V5-DEC-25 rejected. FoxTrader's own comments say that jetta
  has answered plain clients with the bot check since October 2026 and that the `.bi5` host now hangs after the handshake.
- What FOT takes from it:
  - `Brokers.DUKASCOPY_DIRECTORY`: the 38 instruments of `DukascopyInstrumentCatalog` (28 crosses, gold, silver, 8 indices) with their
    names and the names traders use. `Brokers.dukascopy()` reads any spelling. `AutoHistory` sends every index to the bank, asks it with
    the spelling of the SDK (`USATECH.IDXUSD`), finds a stored history under any name of the same index, and names it as traders do
    in its sentences (NAS100). `ResearchGoal.matches` takes NAS100, US100 and USATECH.IDXUSD as one index, so a mission about NAS100
    downloads the right bars.
  - The data center: a search by symbol, name or trader's name with "N / M pairs", as in FoxTrader's symbol picker; one row per pair with
    its name and what is stored, and a tap to download or update; at most 60 rows at once. The catalog is read once per change, not once
    per row.
  - Older bars on a live chart, as FoxTrader's `loadOlderHistory`: at the first bar the chart asks its source (the bank after the login,
    else Binance) for the 999 bars before it on a thread of its own; the bar in view stays where it was, no bar comes twice, an empty
    page ends the history, at most 50,000 older bars per chart. The bars that the live window lets go stay on the chart; a window that no
    longer meets the one before takes the older bars away, so no hole opens. A failed page says why, and only its button asks again.

| Command | Exit code | Result |
|---|---|---|
| `AutoHistoryTest` (core/p23) | 0 | 6 tests; new: the 38 instruments of the directory by group, every spelling of an index, the bank asked with its own name, a sentence with NAS100, and a mission about NAS100 that takes USATECH.IDXUSD and no other index |
| `AutoHistoryUiTest` (Robolectric, semantics only) | 0 | 4 tests; the data center shows Forex (28) and Indices (8), rows with their names, a tap downloads, and the search for "nas", "gold" and a name that no pair has, with its count |
| `OlderBarsUiTest` (Robolectric, semantics only) | 0 | 2 tests: pages of older bars before a live BTCUSDT 1H chart down to the listing of the pair, the bar in view stays, no gap and no bar twice, nothing asked after the start of the history, and the bar that the live window lets go stays; a failed page says why, more drags ask nothing, and the button loads it |
| All tests of `:app`, `:core:p23`, `:feature:autonomous`, `:feature:workspace`, `:core:database`, `:core:designsystem`, `:core:security` and `:services:gateway`, with `--continue` | 1 | app 411 tests in 94 classes, 0 failed; the others 159 tests, 0 failed; core/p23 1,203 tests, 1 failed: `BrokersTest` holds that FOT invents no pair list for a broker that sends its own, and `Brokers.known(DUKASCOPY)` had begun to return the directory. It returns nothing again; the directory only names and finds pairs. Then the button and the full-chart note were changed (below) |
| `:core:p23:test` on the final code | 0 | 1,203 tests, 0 failed, 10 skipped |
| On the final code: `OlderBarsUiTest`, `AutoHistoryUiTest`, `RuleLayerUiTest`, `ReplayTimeTest`, `LiveDataTest`, `:feature:workspace`, `:feature:autonomous` | 0 | 87 tests, 0 failed |
| The guard scans, V5 and OMEGA checks and `validate_p1`, as in CI, on the final code | 0 | 17 of 17 passed |

After the first full run, a failed page no longer asks again with each drag at the start (only its button does), and a chart that holds
50,000 older bars says so without a button that could do nothing.

Not run: the whole `:app:testDebugUnitTest` again on the final code (its affected classes were), the tests of the JVM modules that do
not depend on core/p23, lint, the app files, and anything on a phone. No page of older bank bars is asked in a test, and no login of
the bank is reachable from this machine; the older bars of the bank go through the same `lastBars` of the bridge source as the live
bars.

## 2026-12-27, session 5: the red check of main, and a risk plan

The owner asked for the strongest next step and accepted this one: repair CI, then turn the forecast of the move into something that a trade uses.

- **DEF-056.** `OmegaLabUiTest` failed on main because it looked at the rejected rules before they were read. The test waits now.
- **The rules came first.** `docs/RISK_PLAN.md` was committed (`733d079a`) before the first number, and its second question (`8f14f781`) before the markets of
  that question were read.
- **What failed:** the volatility forecast alone as a stop. It was nearer in only 6 of 16 series (t -1.8), so it is not offered.
- **What passed:** the even stop, the geometric mean of the forecast and of two average ranges (15 of 16 series, t 3.2, the second and last try); the curve that says
  how often ordinary movement reaches a stop; and a limit of 20 % for costs against the risk (V5-DEC-27, a provisional number).
- **What it does not do:** earn. The signals within the limit still lose 0.10 times their risk after costs.

| Command | Exit code | Result |
|---|---|---|
| `realDataCheck --steps=risk`, parts `stops`, `even`, `costs` (its main class run directly) | 0 | 26 markets of Binance spot, 1H and 4H; 2 min 19 s, 74 s, 18 min 34 s. Tables in `docs/RISK_PLAN.md` |
| `:core:p23:test`, the whole module | 0 | 1,227 tests, 0 failed, 10 skipped |
| `OmegaLabUiTest`, `OwnerOrdersTest`, `ReadingUiTest`, `P22*`, `P23*`, `LiveDataTest`, `V4IntelligenceTest` | 0 | 0 failed, after two fixtures of `OwnerOrdersTest` were changed: their stops were so near that the new limit rightly stopped them |
| The guard scans, V5 and OMEGA checks with their tests, and `validate_p1`, as in CI | 0 | 19 of 19 passed |

Not run here: the other tests of `:app` and of the other modules, lint, the app files, and anything on a phone. CI runs the first three after the push.

**Next step:** the owner still has to say whether the Dukascopy login works on the phone, and has to make the key of the signed app (`tools/signing/make_key.sh`).

## 2026-12-27, session 6: SNRZ on several bar sizes

The owner gave a course book about supports and resistances (SNRZ) and asked for the whole system on several bar sizes, with signals, as a template. Later they
asked that it reads the live market, tells nothing that is not true, and that old signals stay.

- **The rules** are in `docs/SNRZ.md` in our own words, with what the book leaves open and how FOT decided it. The book is not in the repository.
- **The measurement was written down first** (`4c5eaf72`), then run: 6,464 signals on six markets, January to November 2026. **It does not show a gain.** Before costs
  +0.024 times the risk (t 1.62, which can be luck), after 0.02 % -0.209, after 0.10 % -1.143. The order of strength of the book did not separate good from bad trades.
  No constant was changed because of this. The page of SNRZ, the messages of the phone and the tool of Master AI say it.
- **Built:** `SnrzEngine` (zones, topics, six pairs, signals), `SnrzReader`, `SnrzLedger` (a written signal never changes and stays), the layer "SNRZ", its pill and page, the
  template "SNRZ Multi-Timeframe", messages of the phone for chosen pairs, and the tool `ReadSnrz`. The buttons lead to the paper order form that was there before.
- **A trap on the way:** a new chart layer made every older saved template and session invalid, because their order of layers lacked it. They would have been dropped at the
  next start. `LayerSettings.complete()` adds what is missing, with a test that reads such an old file.

| Command | Exit code | Result |
|---|---|---|
| `realDataCheck --steps=snrz` | 0 | Tables in `docs/SNRZ.md`. Gold and BTC were run again on the final engine and gave the same numbers |
| `realDataCheck --steps=snrzlive`, 12 and 25 minutes | 0 | Real bars of up to ten markets. Three new signals, 4 to 5 seconds after their bar ended. No older signal changed or went |
| `:core:p23:test`, `:core:charts:test`, `:core:autonomous:test`, `:feature:workspace` and `:feature:autonomous` | 0 | 1,253, 101, 318 and 72 tests, 0 failed |
| `:app:testDebugUnitTest`, the whole module | 1, then 0 | 422 tests, 1 failed: it listed the names of five templates, now six. That class passed after the change; the whole module was not run again |
| The guard scans and OMEGA checks | 0 | All passed |

One earlier run of the app tests did not start, because the live check rebuilt `p23.jar` while the compiler read it. Do not run two Gradle builds of this project at once.

Not run here: lint, the app files, and anything on a phone. No gold account of a broker was read; gold came from the public markets of Binance.

## 2026-12-27, session 7: a model on the phone behind Master AI

The owner wants a model of their own behind Master AI. It must not be in the repository: they import the file after the app is installed, and FOT runs it. They also asked to
read the repositories that this needs and to work with them (V5-DEC-28, rules in `docs/OMEGA_AI_PROVIDERS.md`).

- **`:core:phonemodel`** (Java) runs a `.litertlm` file with Google's LiteRT-LM 0.19.1 in the process `:phonemodel`: one engine for each question, the next one made while tools run,
  a stop, an end after three minutes without a sign of life, and words for a process that died.
- **`core/p23`:** the fifth provider `PHONE`; `PromptRoom`, which fits a request into 4,096 tokens; a reader for the calls of LFM3; and the store that copies and checks the file.
- **The app:** Settings, AI model, "This phone": import, facts of the file, test, graphics chip or processor, delete. Answers, tasks and the exam of Master AI go to it without a price.
- **Found on the way and repaired for every provider:** a request that failed, for example at a busy server, counted as "the model brought nothing new" and could end a task early.
- **Library version:** 0.20 and later are built for Java 25, and the JDK 21 of this build cannot read them. The wrapper is Java because the Kotlin 2.2 of this build cannot read the
  Kotlin 2.4 of the library. Its own Kotlin and coroutines are left out, so the versions of the app stay as they were.

| Command | Exit code | Result |
|---|---|---|
| `testDebugUnitTest :core:p23:test --continue` | 1 | app 423 tests, core/p23 1,246 (10 skipped), phonemodel 5, the other modules 156: 0 failed. The exit code comes from `:spike:chartbench`, whose library MPAndroidChart could not be fetched here. After this run only the import changed: it refuses files made for the AI chip of another phone |
| The tests of `:app`, `:core:p23`, `:core:phonemodel`, `:feature:autonomous` and `:feature:workspace` on the final code, together with SNRZ of the main branch | 0 | app 428, core/p23 1,264 (10 skipped), the others 77: 0 failed |
| `lintDebug` of `:app`, `:core:phonemodel` and `:feature:autonomous` | 0 | 0 errors |
| `:app:assembleDebug`, `:app:assembleBenchmark` | 0 | the debug APK has 62.8 MB, 22.7 MB of it are the library for 64-bit ARM |
| The guard scans, V5 and OMEGA checks with their tests, and `validate_p1`, as in CI; the check of known library problems | 0 | all passed, 161 libraries without a known problem |

**The real model, on 2026-12-28.** The owner opened `huggingface.co`, and the file ran here on the processor through the runner of the app. With the first form of the
requests the model did not finish even the first question of the exam. What was found and repaired:

- **For every provider:** the digits behind the point of a price could be read as a time ("205.2031-08-14 04:47 UTC"). A formula that held was reported as "1 held", which left open what held. "Too few
  periods" for the split by regimes read as if the study had failed. A calm market was "wilder than 2 %" and is now "calmer than 98 %". "50 %" counted as an invented number when the goal said "half". An
  answer that begins with yes and ends with no goes back.
- **For the phone:** calls that ran stand in the request as calls with results; a repeated look had shown only 60 tokens of a result. Notes of FOT never arrived before the first call. Plain text is an answer.
  FOT runs `StudyFormula` itself when the goal asks whether a named formula predicts. The estimate of tokens was far too high and is now 1.1 to 1.7 times the real count.
- **Marks:** 12, 10 and 10 of 12 on three seeds that were never used before, so one of three exams passed. The table and the limits are in `docs/OMEGA_AI_PROVIDERS.md`.

| Command on the final code | Exit code | Result |
|---|---|---|
| The tests of `:app`, `:core:p23`, `:core:phonemodel`, `:feature:autonomous` and `:feature:workspace` | 0 | app 428, core/p23 1,273 (10 skipped), the others 77: 0 failed |
| `lintDebug` of `:app`, `:core:phonemodel` and `:feature:autonomous`, and `:app:assembleDebug` | 0 | 0 errors, the debug APK is built |
| The guard scans, V5 and OMEGA checks with their tests, and `validate_p1`, as in CI | 0 | all passed |

**Not run:** the model on a phone. Speed, memory and the marks on the graphics chip are open. The model file is not in the repository.

**Next step:** the owner imports the file, presses "Test it" and starts the exam.

## 2026-12-29 • Master AI preservation and the first price-level study

The supplied work branch was a fast-forward ancestor of the current Android default branch.
The baseline is `e6deb83c8bb7fa498b2d8ec33bb239289c7fd5dd`. This includes the phone model.
A separate unchanged worktree supplied the fixtures, discovery counts and upgrade samples.
The JDK 21 wrapper run resumed after interruption. XMLs show 2,565 tests, 2,554 passed,
11 skipped and no failures. The tests cover the JVM and Robolectric. No connected phone was used.

* The original Dukascopy Python suite passed 16/16 without PyArrow and failed 1/16 with it.
  The CSV status assertion depended on an incidental Parquet fallback message. Both modes now
  pass 17/17 with exact CSV records and a Parquet round trip in the installed mode.
* The first Android core slice uses a single authorized MissionRunner, a frozen protocol, closed
  M5/M15/H1 context, timestamp-only reserve planning, chronological fitting, replay and an
  integrity-checked evidence archive. The first focused wrapper run discovered 100 tests,
  passed all 100 and skipped none, including 14 new level tests. These are engineering fixtures.
* The real VectorBT 1.2.3 worker processed one small test request separately from its eight
  service tests. No Android dependency was added. No inference provider was contacted.
* Prior evidence in Foxtrader disqualifies a shared gold reserve starting 2025-12-01.
  The first full candidate interval after that exposure is [2026-01-01, 2027-01-01) UTC.
  No claim of unseen prices or positive performance is made.

### Master AI consent, privacy and interruption recovery

* The existing chat action opens the exact Study form. A Sorani or English question alone
  does not start a search. The conversation turn, tool task and approved mission keep their
  identifiers across retries and restart. Turning off level studies leaves the original
  research, language, chart and model controls available.
* Added auditable capability ranking, host-bound proposals, declarative workflow validation,
  bounded tool output, conservative recovery and current permission checks on task resume.
* Wrapper check on 2026-12-29 used the five app classes MasterAiChatTest, MasterAiTaskTest,
  MissionUiTest, MissionQueueTest and OmegaLabUiTest (28), the autonomous feature (41)
  and the focused core set (113). All 182 passed with zero skips. Earlier mixed-source
  compilation was repeated from a consistent checkout. The Android evidence is Robolectric.

## 2026-12-30 • Admission, verified replay and recovery

The research form uses the controller's existing file worker to check the captured request and write
it before starting. The normal terminal keeps its own selection. The Lab follows only closed,
authorized bars and the replay panel reads one verified outer record at a time. The ordinary app
already owns the research clock. Installing another clock in the isolated Lab caused
`OmegaLabUiTest` to time out in an intermediate run. That clock was removed.

The first GitHub push at `ed08f7ae` exposed a stale V5 guard. Its fixture expected
`ResearchChart(controller.terminal)` inside the screen. The current call is inside LabChart and
uses a transient pane. The repaired guard at `9f71eb1b` checks both orientations, both chart
paths, the source label and isolation, with mutation tests. The local static/service pass
succeeded on all 24 invocations, including 29 V5, 21 OMEGA and both 17-case ingestor modes.

The 60-month generated run used the actual import, controller-independent runner, file store,
forecast, replay, rejection and export code on a Linux JVM with a 768 MiB heap. It processed
525,888 M5 bars, 8 outer windows with 4 inner checks each, 56 selection and 48 equation trials.
1,527 forecasts, 38 selected trades and all 731 eligible development-test days were recorded.
25 checksums and the ledgers of 12,462 trades across all alternatives and controls reconciled
independently. The reserve stayed closed. The totals across controls are not portfolio trades.
Elapsed time including JVM startup was 62.775 s, CPU 39.93 s, peak process RSS 578,336 KiB.
Last Linux process I/O sample before exit showed 169,244,294 read and 94,824,234 written
characters, including cache hits. These are engineering measurements under concurrent compilation.
No device frame, power, thermal, foreground-service, speech recognizer or broker conclusions follow.

The new negative tests cover a damaged incoming backup before exchange, historical exposure
across aliases, concurrent reservations, a synthetic loss, a stale checkpoint and an interrupted
outer decision. The standalone 14-case mission and exposure run passed. A standalone old ABI
error in AgentExam was fixed by compiling its caller with AgentTask (39/39 passed). A separate
fixture compiler had pointed to the old LiveScene and was rerun against the current module.
No test of a paid provider, licensed market series or physical device was performed.

See [the owner report](OMEGA_DELIVERY_CKB.md), [20 paths](OMEGA_REGISTER_CKB.md) and
[reference checks](OMEGA_DONOR_COMPARISON.md). No runtime depends on the donor worktrees.

The first integrated D8 packaging attempt on `9f71eb1b` found a Kotlin non-local return
marker in LabLevelReplayKt. The generated bytecode called a method named `<anonymous>`
immediately after the waiting note. The client was stopped after this error (exit 143)
and the return from the inline Compose key was replaced with an explicit branch.
The lag-aware timing, signal book and exam checks passed 25/25 in the standalone JVM suite.
Calendar checks including the repeated autumn hour and concurrent imports passed 5/5.
The complete build and device limitations are tracked in the owner report.

## 2026-12-30 • Protect the actual reserved interval and retain forward tests

At `cbcbad4d` debug and benchmark assembly succeeded on CI, as did the release dependency
check. The local debug APK passed signature, CRC and alignment checks. The focused run
discovered and passed 41 tests and regenerated the eight synthetic windows. The two
exports agreed on forecasts, controls, fills, equity and aggregate statistics.

[Full CI](https://github.com/hamahasan441-png/FOT/actions/runs/52655879025) found
five regressions outside that selection. RuleVersionsUiTest timed out waiting for the
same forward test that failed in StrategyEvolutionTest and ResearcherTest. The shared
cutoff also blocked the next disjoint StrategyTournamentTest range. The superseded
local suite was stopped after reproducing the UI timeout (exit 143). Keep the earliest
cutoff for all open-ended requests. For bounded reads, an earlier archive cannot own
a time after its last candle closes. Exclude its dates even from forward warm-up and
keep the current file, any overlapping archive and any unknown end protected. Exercise
both sides of the last close in MissionExposureTest. JForexBridgeSourceTest passed a
directory where the settings writer took a file. Keep the directory and use its named
child. The test now checks the write, the directory, and reopening through both paths.

Recheck the five named tests, preservation, the full module suite, the verified synthetic
fixture, assembly, dependency audit and lint. Keep the physical-device and real-market
checks separate. The short commit for this change and its final results belong to the
verification record accompanying the debug APK.

## 2026-12-30 • Android 15 emulator and CI hardware access

The [Android 15 persistence job](https://github.com/hamahasan441-png/FOT/actions/runs/52660870431)
on `9808e5f0` passed both process phases for credentials and budgets, the factor-library
test and both mission-restart phases. App launch checks found Chart, Research, Settings
and Master AI after first launch, recreation, force-stop and a prepared restore. These
are emulator observations. The local app test task passed 433/433, including the former
RuleVersionsUiTest timeout. All 32 cases in the focused JVM rerun passed. The full
[push check](https://github.com/hamahasan441-png/FOT/actions/runs/52660709018) passed
module tests, preservation and the independent synthetic replay checks.

The [optional managed-device run](https://github.com/hamahasan441-png/FOT/actions/runs/52660877640)
stopped at Pixel 6 setup after five attempts. Its x86_64 emulator could not access
hardware acceleration. Use the same user-scoped KVM ACL as the persistence job and
check acceleration before Gradle. Collect Macrobenchmark and BaselineProfile in
separate jobs so one's failure cannot skip the other or erase its evidence. Both stay
opt-in, emulator only, with unchanged test iterations and constraints. The Android app
sources and local debug APK are unchanged by this workflow repair.

## 2026-12-30 • Sorani form text and lint

Lint on `9808e5f0` reported two BidiSpoofing errors. Both were literal direction
isolates around interpolated dates and memory sizes in LevelMissionForm. Keep the
display order with a single Kotlin helper which adds a paired, escaped isolate at
runtime. Use the same function for preset tickers and units. MissionFormTest checks
the exact strings including both code points. No lint baseline or suppression changed.

## 2026-12-30 • Creation and expiry of tool workers

An inspection of the original executor during the all-module JVM run counted 975
threads for each of the names fot-tool-1 through fot-tool-4. This was an accumulation
across many test registries in one process. It is not a measurement of one phone.
Every registry had prestarted four workers that stayed alive even when unused.
Start workers on admitted work only and let the existing 30-second keepalive expire
idle core threads. The bounded queue, concurrency, refusal on saturation, cancellation
and per-call deadline remain in force. The four registry test classes passed 26/26
in a standalone JVM run. A separate lifecycle check created 1,000 unused registries
with zero workers. One call each to 16 of them produced 16 workers, dropping to zero
after idle expiry. One fresh call created one worker and close left zero.

## 2026-12-30 • Pixel 6 boot diagnostics

[Both managed-device jobs](https://github.com/hamahasan441-png/FOT/actions/runs/52665968719)
passed the KVM check. They failed before instrumentation while saving the initial
snapshot. Keep the existing Gradle-managed target for local use. The hosted jobs now
start fresh, isolated API 35 AOSP Pixel 6 emulators without snapshots, use the same
benchmark variant via connectedCheck, and verify the requested journey names in
the resulting instrumentation XML. The emulator report remains informational.

## 2026-12-30 • Delivery plan, device journeys and benchmark findings

See the [detailed Sorani plan](OMEGA_PLAN_CKB.md) for all seven revisions, completed
steps, evidence and remaining acceptance checks. [Standard Android CI](https://github.com/hamahasan441-png/FOT/actions/runs/52667549340)
passed at `2f124366`. [The separate emulator jobs](https://github.com/hamahasan441-png/FOT/actions/runs/52667548729)
reached instrumentation but both timed out waiting for the chart. The previous
three-second optional demo lookup could silently continue without selecting a market.
Wait for the chart, the explicit synthetic option or a resumed Research screen.
Scroll in the named containers and report only control identifiers on failure.
Check both instrumentation result sets on a clean Pixel 6 API 35 emulator.
The latest successful [persistence and restore run](https://github.com/hamahasan441-png/FOT/actions/runs/52666991113)
used app sources at `d287588d`. Local JVM opt-in checks found two budget overruns
for knowledge ranking and catalog resolution. Check both again in isolation.

## 2026-12-30 • Bounded knowledge ranking and a new offline Android test

After an opt-in R06 median of 24.92 ms, retain the best matches in a bounded queue.
Score each eligible row once. Build explanation maps only for selected rows.
The isolated Kotlin/JUnit run passed the functional cases, including full-sort
parity on 133 claims with ties and limits from −1 through Int.MAX_VALUE. The
20 ms benchmark still needs a quiet rerun with the other seven opt-in cases.
The new QX device check requires airplane mode and a synthetic XAUUSD M5 file.
Three Android processes exercise proposal and owner start, a durable pause,
resume with the same choices, and evidence retrieval in Sorani after another
restart. Android results must come from the workflow, independently of JVM tests.

## 2026-12-30 • Pixel 6 accessibility hierarchy

[The profile run at cfaf92f5](https://github.com/hamahasan441-png/FOT/actions/runs/52707881047/job/163122627073)
found the FOT activity and both navigation buttons but no demo action or chart.
Repeat the lookup with a refreshed accessibility cache on API 34+ and consider
the single visible scrolling viewport of the FOT shell when Compose omits its
content tag. The only allowed first-market action is still the explicit demo.
Diagnostic output consists of test tags and geometry on the isolated emulator.

## 2026-12-30 • Synthetic Android research in airplane mode and covered chart semantics

[QX on Android 15](https://github.com/hamahasan441-png/FOT/actions/runs/52708564699/job/163124878483)
passed at `03bc47fb`. Eight successful instrumented runs, including three fresh
processes in airplane mode, verified the synthetic level study and Sorani evidence
lookup. Startup, font scale, force-stop and restore also passed. See the [Sorani
report](OMEGA_DELIVERY_CKB.md) for phase timings and memory. All eight optional
JVM checks passed in isolation after the ranking change, including 8.18 ms for
10,000 claims and 4,927.81 ms for one million bars. Local lint reported zero
errors, 51 warnings and 28 hints across nine modules.

[The Pixel 6 hierarchy](https://github.com/hamahasan441-png/FOT/actions/runs/52709783196/job/163128905207)
at `fe22c4a5` showed the synthetic terminal and the spoken reading layer.
Its full-size transparent surface was a sibling of the chart drawing surface.
Android excluded the covered chart node from the accessibility tree. Move the
spoken description, chart tag and keyboard focus to the pane that owns the
layers. Keep drawings, gestures and layer-specific accessibility actions intact.
ReadingUiTest now checks this hierarchy. Repeat both Pixel 6 journeys and check
the new build and keyboard navigation before reporting device success.

## 2026-12-30 • Android verification of `1c53ad815a6e5a065a3dc782e04e40caa75958f0`

- [Push CI](https://github.com/hamahasan441-png/FOT/actions/runs/52711779999/job/163135556601)
  passed. The published app, core and gateway XML contains 2,569 tests, including
  2,558 passes and 11 skips. Feature module XML is outside this artifact. All 433
  app cases passed, including the parent chart assertion and keyboard navigation.
  OSV checked 161 release libraries and reported zero known problems.
  Hosted lint reported zero errors and 53 warnings. Two more OldTargetApi
  warnings than on the local SDK come from app and spike/chartbench.
- [QX](https://github.com/hamahasan441-png/FOT/actions/runs/52711785186/job/163135580518)
  passed again with all eight instrumentation invocations. Airplane-mode level
  research completed with the same four verified fold records and no provider.
- [Five benchmark journeys](https://github.com/hamahasan441-png/FOT/actions/runs/52711780545/job/163135566457)
  and [the profile generator](https://github.com/hamahasan441-png/FOT/actions/runs/52711780545/job/163135566460)
  passed on isolated API 35 emulators. Both artifact hashes and instrumentation
  XML sets were checked. See [measurements and limitations](OMEGA_DELIVERY_CKB.md).
  Five report-only thresholds were exceeded. Perfetto v60 found one dropped
  MainActivity frame and 4,615 late presentations across the 50 full traces.
  These runs do not establish physical-device performance.
- Next verify the signed upgrade on the owner's test phone, measure TalkBack,
  voice, thermal and battery behavior, and use only licensed market data with
  documented exposure. Keep the synthetic result separate. The [detailed
  plan](OMEGA_PLAN_CKB.md) records the remaining gates and rollback checks.

## 2026-12-30 • Preserve exact candle values under the one-million-row load

The [complete push check](https://github.com/hamahasan441-png/FOT/actions/runs/52716503148)
and local build at `c781dbfe` passed (2,631 passed, zero failed, 11 skipped).
The extra opt-in H02 test was unstable. Its 4,928 ms median rose to 6,394 ms
and 5,905 ms in two subsequent isolated runs, above the 5,000 ms budget.
The catalog now reads ordinary small decimal fields directly from their row.
Use a single division only with exactly representable operands, otherwise
keep the platform parser. Serialized data, timestamps, range guards, precision
and the benchmark threshold are unchanged.

Standalone Kotlin/JUnit passed 10 tests, including the real catalog benchmark
(4,128.82 ms median, three resolutions), over 60,000 raw-bit comparisons with
the platform parser, and rejection of malformed fields. Recheck all module
tests, eight opt-in measurements, the exported ledgers, Android and lint.

## 2026-12-30 • The autopilot: one permission for many nights, and engines that FOT finds

The owner approved the plan and the drawn screens (V5-DEC-29). `work` and `codex/dukascopy-data` were united without a conflict first.
What it does, its limits and what was not tested: [AUTOPILOT.md](AUTOPILOT.md).

| Command | Exit code | Result |
|---|---|---|
| `./gradlew testDebugUnitTest` and the `test` tasks of the 12 JVM modules, as in CI | 1 | 2,671 tests, 1 failed, 12 skipped, 14 min 40 s. `FotShellTest` expected the old first section of Research |
| `./gradlew :core:model:test`, after that expectation was changed | 0 | 50 tests, 0 failed |
| `AutopilotUiTest` with a new test for the costs of a paid model, `N02AppShell*`, `OmegaLabUiTest`, after the last change of `FotApp.kt` | 0 | 27 tests, 0 failed |
| `python3 tools/omega/verify_preservation.py`, on the results of the first two rows | 0 | 319 inherited cases passed |
| `phase2`, `phase21`, `phase22`, `phase23`, `phase24`, `fot-p1/tools/validate_p1.py`, `tools/v5`, `tools/omega/check_*.py` with their unit tests, `services/jforex_bridge/test/run.sh` | 0 | No finding |
| Python tests of `dukascopy_ingestor` and `vectorbt_worker` | 0 | 25 tests |
| `./gradlew lintDebug :app:assembleDebug` | 1 | Lint: 0 errors, 44 warnings, none in the new files. `:app:packageDebug` failed without a cause in the log while lint ran beside it |
| `./gradlew :app:assembleDebug` alone, and the compilation of the device tests and of `:benchmark` | 0 | The APK was built |

Found on the way:

- A new mission kept the newest prices for itself, so a rule on the desk could not be compared with them any more. `Researcher.forMission` gives it the prices from before.
- A campaign that was read before a lost AI request was booked let the next request cost too much. `CampaignsTest` found it.
- A card above the conversation pushed "Send" out of view on a small phone. It is one line now, and only while there is something to say.
- `scan_shell.py` counted two charts in the function of the Lab screen. A mission and a campaign give their chart to one frame now, so the
  guard checks both of them and both orientations of the frame. Two new proof runs show that it still fails when it has to.

The 12 skipped tests are the benchmarks and checks of the real SDK that need an option of their own.

Not run: a paid model, a phone, an emulator, the release and benchmark APKs. CI builds the last two after the push.

**Next step:** the owner tries one idea with an own key and a small limit on a phone.

## 2026-12-30 • A judge that can see

The owner approved the first step of the next plan (V5-DEC-30): repair the full test, which never accepted a rule that trades seldom, and keep
the measurement of what it can see as a standing check. How it works and all numbers:
[validation design 4](../fot-qx/integration/PHASE09_VALIDATION_DESIGN.md#design-4-the-judge-that-can-see).

| Measured with `./gradlew :core:p23:judgePower` | Before | Now |
|---|---|---|
| Slow rule with a real edge of +0.28 R, 180 trades | 0 of 24 accepted | 18 of 24 |
| Medium rule with a real edge of +0.19 R, 335 trades | 0 of 24 | 18 of 24 |
| Fast rule with a real edge of +0.09 R, 745 trades | 3 of 24 | 16 of 24 |
| Effects that only pay their costs | not measured | 4 of 180 |
| Whole campaigns on prices of chance | not measured | 0 of 308 rules |
| Seven nights on real prices, 17 rules | 0 accepted | 0 accepted: 15 earn nothing, 2 could not be told |

| Command | Exit code | Result |
|---|---|---|
| All tests of `:core:autonomous`, `:core:p23`, `:feature:autonomous`, `:feature:workspace` and `:app`, with `--continue` | 1 | 2,225 tests, 1 failed, 12 skipped, 22 min 36 s. `MissionRunnerTest` looked for the word "evidence" in a file, and the reason of a rejected rule holds it now |
| `MissionRunnerTest`, after it looks for the field instead | 0 | 0 failed |
| `./gradlew :app:lintDebug` and `tools/v5/lint_summary.py` | 0 | 0 errors, 44 warnings, as before |
| `phase2`, `phase21`, `phase22`, `phase23`, `phase24`, `fot-p1/tools/validate_p1.py`, `tools/v5`, `tools/omega/check_*.py` with their unit tests | 0 | No finding |

Found on the way:

- **CI of `main` failed at night.** `AutopilotUiTest` waited for one test of a campaign, and between 22:00 and 8:00 of its clock the campaign began the
  next one by itself. The test sets the time zone to an afternoon now, and a wait that ends says what it waited for.
- `CampaignsTest` expected that the researcher gets new BTC prices in its first night. With the new judge two rules pass on the made BTC prices, so it first
  asks about ETH. The test gives it more nights now.
- The words "Training" and "Learning" stood beside bars from which a fixed rule learns nothing. They say "Before" now.

Not run: a phone, an emulator, a paid model, the release and benchmark APKs.

**Next step:** test several markets together. A slow rule needs a large edge on one market, and more trades can only come from more markets.

### The failed check of pull request 89

One of the two check runs over commit `4306d7c8` failed, and the other one passed. `MasterAiChatTest` waited 60 s for a mission to end with "needs data".

- **Cause (DEF-059):** a mission counts the files of the research before it begins (`StoredBytes`). FOT saves a file under another name and then renames
  it. When the chat saved itself in that moment, a counted file was gone between two looks at it. `walkTopDown` of Kotlin answers that with an
  `AssertionError`, and the mission stopped with "rootFile must be verified to be file beforehand". Kotlin checks this only where assertions are on, as in
  every test. Android leaves them off in an app, so a mission on a phone does not stop for this reason.
- **Proof:** the test repeated alone failed 3 times in 2,250 runs, at the same line as on GitHub. The third time the state of the app was written
  down, and it held the message above. The log on GitHub shows only the line, so for that run the cause is concluded and not read.
- **Repair:** `File.filesBelow` leaves out a file that is gone. All seven places that count or list stored files use it now.
- **A second test that failed now and then (DEF-060),** found by the full run after the repair: `OmegaLabUiTest.startBacktestResearchesExactlyTheChosenDaysInTheLab`
  looked once for the source of the prices, as soon as the Lab had the bars. In 1 of 400 runs the chart came 73 ms later. The test waits for it now and
  demands the same as before. The app is not changed.
- **Looked at and not the cause:** the messages of the main thread, the clock at night, memory, slow storage, and the work in the background without a screen.

| Command | Exit code | Result |
|---|---|---|
| `MissionFormTest.theStorageIsCountedWhileOtherFilesAreSaved` with the old way of counting | 1 | The same message as in the repeated run |
| The same with the repair | 0 | 20,000 counts beside four threads that save, 0 failed |
| `StoredFilesTest` with `walkTopDown` in its place, then with the repair | 1, 0 | The old way fails, the new one passes |
| `:core:p23:test`, `:feature:autonomous:testDebugUnitTest`, `:app:testDebugUnitTest`, with `--continue` | 1 | 1,390, 43 and 438 tests, 1 failed: DEF-060. 11 skipped, 25 min 18 s |
| The test of DEF-060 400 times on a busy machine, before and after its repair | 1, 0 | 1 failed, then 0 |
| `:app:testDebugUnitTest` again, after both repairs | 0 | 438 tests, 0 failed, 11 min 48 s |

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

### Next step

Phase D: Smart, Pro and X as modes of the one chart, with the saved signals. Then the speed of the chart.

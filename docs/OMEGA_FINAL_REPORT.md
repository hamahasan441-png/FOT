# OMEGA: final report

The report that section 14 of the contract asks for. Each number comes from a run that `OMEGA_WORKLOG.md` records.
`OMEGA_TRACEABILITY.md` has one row for each requirement, and `tools/omega/check_traceability.py` checks its files and tests.

## 1. In short

- 2,347 tests: 0 failed, 10 skipped. Lint: 0 errors, 42 warnings. All app files were built from a clean state of commit `6a359f94`.
- Of 119 requirements 85 are VERIFIED, 25 IMPLEMENTED with a part that nobody could try here or that no test can show, 1 PARTIAL, 8 BLOCKED, 0 not started.
- FOT runs alone on the phone. No server is needed, and there is no code that can send an order with real money.
- **Nothing was measured on a phone.** This environment has no phone and no emulator, so frame rate, heat, battery, install and start are open.
- **No outside account was used:** no key of an AI provider, no broker login, no Myfxbook login. Those parts were tested with made or recorded messages.
- FOT promises no profit. A mission may end with "no rule passed", and in the tests with made markets it mostly does.

## 2. Before and after

| Area | Before (`460320a5`) | Now |
|---|---|---|
| First start | A made market | A real public market, or an empty chart without a network. Made data only when chosen, with a label |
| Chart | Layout built again on every draw, moves by whole bars | Kept layout, smooth moves, frame times p50, p95 and p99 in Diagnostics |
| Reading the market | Separate studies | 24 engines behind one contract, an evidence graph, a World Model, and Smart, Pro and X on the same chart |
| Signals | Could change with the forming bar | Tentative or confirmed. A confirmed signal is saved once and gives one alert |
| Research | Whole datasets, long only, one kind of refinement | Exact dates, frozen baseline, rules built from parts, four loops, hypothesis graph, fullscreen Lab |
| Simulator | Results in multiples of the risk | Also lot, multiplier, margin, currency, sessions, fills at saved bid and ask |
| Checks of a rule | Walk-forward, holdout, deflated Sharpe | Also delay, missing data, change of the market, random entries, parts left out, and units of formulas |
| Export | None for a mission | ZIP with report, tries, trades, capital, settings and a hash of each file, computed again before it is written |
| Master AI | OpenRouter only | OpenRouter, Anthropic, OpenAI or Gemini, one at a time; 52 typed tools; voice on every screen |
| Paper orders | Simulated positions of rules | Also orders of the owner behind a fixed gate, with a stop button and a record of every decision |
| Demo orders | None | Written and locked until a trial on a demo account |
| Data sources | Binance, files, JForex prices, CFTC | Also the numbered stream and the order book, saved bid and ask, other markets, a list of news, Myfxbook with the owner's login |
| Safety of data | Backup of the app | Also a password for the backup, deletion of everything, scans for keys and for known problems of libraries |

Structure: no new Gradle module. New code stands in `com.fot.core.p23.omega` (engines, rules, orders, account, AI, director) and in the
packages that existed. App ID, signing setup and saved files stayed as they were.

## 3. Changed files

408 files against `460320a5`: 176 new and 232 changed, none deleted (26,693 lines added, 1,080 removed, before this report).

| Part | New main files | Changed main files | Tests new / changed | Why |
|---|---|---|---|---|
| `:core:p23` | 60 | 70 | 34 / 21 | Engines, World Model, rules from parts, missions, orders on paper, account check, AI providers, data events, backup lock |
| `:feature:autonomous` | 21 | 35 | 2 / 0 | Mission form, Lab, orders, sources, storage, alerts, AI model, side by side |
| `:feature:workspace` | 4 | 14 | - | Readings on the chart, smooth moves, frame times |
| `:core:autonomous` | 3 | 21 | 2 / 7 | Account terms, structural stop, time of day, fingerprints, tail loss |
| `:core:indicators`, `:core:strategy`, `:core:charts`, `:core:model` | 5 | 15 | 3 / 5 | Units of formulas, columns of a second market, new parts of a rule |
| `:core:common`, `:core:designsystem`, `:core:security` | 2 | 3 | 2 / 2 | Kept errors, frame meter, keys of more providers |
| `:app` | 2 | 8 | 20 / 16 | Real first market, alerts in the background, `java.nio.file` on Android 7, wiring |
| `:benchmark`, CI, Gradle versions | - | 5 | - | Paths through the new screens, checks of keys, libraries and orders |
| `fot-v5`, `fot-qx`, defect register | - | 4 | - | Decisions V5-DEC-21 to 23, state of DEF-015 and DEF-048 |
| `tools/omega`, `docs` | 16 | 4 | - | This record and its checkers |

Every commit names its purpose; `git log 460320a5..HEAD` lists them.

## 4. Causes that were repaired

| Defect | Cause | Repair |
|---|---|---|
| The price that refutes a structure break came from the future (OA-07) | A swing was used before it was confirmed | Only swings that were known at the break count |
| Work in every frame (OA-01 to OA-04) | Layout, texts and the tap detector were built again with every move | Kept until their input changes |
| Failed engines looked like missing data (OA-05, OA-06) | Errors were turned into null or UNKNOWN | Errors are kept, named and shown in Diagnostics |
| A gap in the numbered stream went unseen (DEF-015) | The tracker had no caller | The book is built from a snapshot and its changes, and starts again after a gap |
| Android 7 could not store files | `java.nio.file` is missing there | The library that brings it back |
| The mean of the worst 5 % counted one result too many | Rounding of 0.05 × 100 | Counted without rounding errors |
| A rule with a target of 1.5 to 1.87 times its risk was never tested (DEF-049) | Its neighbours in the stability check fell below the smallest allowed target | The limit is lowered for the neighbours only |
| The price scale jumped while the owner drew, and a check on `main` failed (DEF-053) | A reading of the engines arrived between two taps and widened the scale | A reading does not change the scale while a drawing tool is chosen |
| Tests could wait for ever (DEF-051) | A test left work behind on the main thread | The test cleans up; 0 of 8 runs were stuck afterwards |

`FOT_DEFECT_REGISTER.json` holds 53 checked defects: 48 fixed, 2 kept on purpose, 2 open, 1 blocked.

## 5. Commands and results

The last clean run, on 26 December 2026 over `6a359f94`. The same files are on `main` since pull request 59 was merged.

| Command | Exit code | Result |
|---|---|---|
| `./gradlew clean testDebugUnitTest`, the `test` task of ten modules, `lintDebug`, `:app:assembleDebug`, `:app:assembleRelease`, `:app:assembleBenchmark`, `:benchmark:assembleBenchmark`, `:spike:chartbench:assembleDebug` | 0 | 2,333 tests, 0 failed, 10 skipped, 23 min 15 s. Lint: 0 errors, 42 warnings, 19 hints |
| `./gradlew :core:network:test`, which the list above had left out | 0 | 14 tests, 0 failed |
| `./gradlew :core:p23:chartLayerBenchmark` | 0 | See section 7 |
| 23 scans and service tests: the six phase scans and their file checks, tokens, contrast, shell, orders, keys, traceability, JForex bridge, Go and Python services | 0 | 0 failed |
| `python3 tools/omega/check_dependencies.py` | 0 | 158 libraries, no known problem |

Of the 10 skipped tests 8 only measure time and run with `FOT_BENCHMARK=1`; 2 need the files of the JForex SDK. 2,347 is also the number of tests that stand in the source files.
The baseline before this work had 1,950 tests. A first clean run over `3b85856b` had one failed test in `:app`; it was the defect DEF-053 and is
repaired. The checks on GitHub were not waited for.

## 6. Data sources

| Source | State | Tried with |
|---|---|---|
| Binance spot: bars, archives, list of pairs | Works | Real answers of the exchange |
| Binance spot: numbered stream | Works in tests | Recorded messages; this environment cannot open the stream |
| CFTC positions | Works | Real files |
| BI5, CSV and ZIP files of the owner | Works | Made files in the format of the bank |
| Dukascopy direct download | BLOCKED | The bank answered HTTP 429 and names another way |
| JForex prices | Needs the owner's demo account | Made messages, and a test bridge |
| Myfxbook positions | Needs the owner's account | Made messages. The site refuses this environment (HTTP 403) |
| Rithmic | BLOCKED | Its files and access come only from Rithmic |
| XM positions | Not offered | No official interface for apps was found |

The same list stands in the app under Settings, Market data.

## 7. Speed

| Asked for | Answer |
|---|---|
| Frame rate, frame times, refresh rate, heat, battery, memory on a device | **Not measured.** No phone here. The app measures them: Settings, Diagnostics |
| Preparing the chart layers of 600 bars on this computer, before drawing | p50 0.50 ms, p95 3.1 ms, p99 10.2 ms in 30 runs; 98 KB for each |

A result of this computer says nothing about a phone.

## 8. Can a result be made again?

- A mission freezes its data hash, seed, costs, rules and code version before the search begins.
- The export computes each tested rule again and compares trade by trade. In the tests the same mission gave the same file, byte for byte.
- `OldFilesTest`: 10 plans of the version before gave the hash that they were saved with.
- No result of a real market is claimed here. The missions of the tests ran on made markets.

## 9. Safety and risk

- `check_orders.py`: only two files of the app can reach the order desk, and none can send an order with real money.
- `check_secrets.py`: 1,601 files, no key found. `check_dependencies.py`: 158 libraries asked at osv.dev, no known problem.
- Keys stand in the Android Keystore. They are not in backups, logs or memory notes.
- Text from files, tools and models gives no permission. Tests with hostile texts reached no order, limit, cost or terms.
- An unknown account, an old price or a failed check stops the order. An order with an unclear answer is looked up and never sent twice.
- **Open risk:** the demo adapter, the AI adapters and the Myfxbook adapter have never spoken with the real service.

## 10. The app file

App `com.fot.app`, version 0.4.0 (6), as before.

| File | Bytes | SHA-256 | Signed |
|---|---|---|---|
| `app-debug.apk` | 39,057,380 | `5250748b102de1fba03f6a1bda3f5238dd0a1a6c881ffb8fc7fd19cfc5f53146` | Debug key of Android |
| `app-release-unsigned.apk` | 28,024,509 | `bd290533f9b5b4b29ebfded13d36e7735ec08ef6a0261b9000476b43e0520a5c` | **No.** The key belongs to the owner |
| `app-benchmark.apk` | 28,036,825 | `941579b421a0a497f1f90f2f2dd6485070b8d0682464a8048fd1213abaa14eef` | Debug key of Android |

They stand under `app/build/outputs/apk/` of the computer that built them and are not in the repository. A build elsewhere can give another hash.
The baseline files had 37,697,508 bytes (debug) and 27,057,853 bytes (release).

## 11. What is remembered

| Kind of memory in the contract | Where it stands |
|---|---|
| Working | `AgentTask` with plan, results and notes; `ResearchMission` with its last saved step |
| Episodic | `ConversationStore`, `ResearchJournal`, `DeskTradeLog`, the record of orders |
| Semantic | `KnowledgePackStore`: the built-in pack and packs of the owner |
| Procedural | `ArtifactFactory`: steps and formulas that can run again |
| Strategy | `SearchStore`, `QxFrozenPlanStore`, `StrategyEvolution` |
| Negative knowledge | `KnowledgeLedger`: what failed, where, why, and what must change before a new test |
| Mathematical | `TrialRegistry` and saved formulas with their units |
| Evidence | `ResearchMemoryStore`, `ForecastLedger`, `SignalLedger`, the evidence of each answer |
| User | The owner's note for Master AI, settings, drawings, templates |
| Meta | `QuestionBook` and `ResearchDirector`: which method taught something |

## 12. Open, and what it needs

| Item | Needs |
|---|---|
| Install, start, frame rate, heat, battery (4.12, 12.3) | A phone |
| Demo orders (10.6) | The owner's JForex demo account and the trial in `DEMO_ORDER_TRIAL.md` |
| Orders with real money (10.7) | A verified account and a new decision of the owner. FOT has no code for it |
| Signed release (12.2) | The owner's signing key |
| Rithmic, direct Dukascopy download, XM (3.2, 3.3, 3.5) | A licence or an official interface of the provider |
| First real use of an AI provider and of Myfxbook | The owner's key and login |

Next steps for the owner: install the debug APK, open Settings, Diagnostics after some minutes of use, and note the frame times; then the demo
trial; then a signed build with the workflow `signed-app.yml`.

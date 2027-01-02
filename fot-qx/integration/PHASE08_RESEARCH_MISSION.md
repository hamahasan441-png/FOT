# Research mission: one sentence starts the whole research

The owner writes an instruction, for example "Research one year of Gold M5 data, discover why support
levels break or reverse, and develop a robust strategy." FOT then works through the steps below
without further input. It stops and asks only when it needs something from the owner.

The mission uses the engines that exist already. It adds no second backtester, study or memory.

## Steps

| Mission step | Steps of the specification | What does the work |
|---|---|---|
| Understand the instruction | 1 | `ResearchGoal` reads instrument, timeframe, period and topics in English and Sorani |
| Find the data | 2 | `FileDatasetCatalog`; synthetic data and unknown licences are refused |
| Check the data | 3 | the quality report of the import |
| Keep the last part for the end | 9 (phase) | the last 20 % of the bars are closed for every research on this phone |
| Measure how the market behaves | 4 | regime model, autocorrelation, costs against the range of a bar |
| Read what is already known | 5 | the shared knowledge search |
| Study the topics | 6, 8, 9 | `LevelStudy`, `QxFactorComparison` |
| Write rules to test | 7, 10, 11 | typed recipes only; optional proposals of the chosen AI model |
| Test the rules | 12, 13, 16, 17, 18 | the frozen protocol, see `PHASE09_VALIDATION_DESIGN.md` |
| Find why rules failed and try again | 14, 15 | reasons per check and regime; one wider stop for entries that beat random entries |
| Use the untouched data once | 9 (phase) | one backtest of one accepted rule |
| Save what was learned | 19 | knowledge ledger, positive and negative |
| Write the report | 20 | Markdown with every number, plan and dossier hash |

## Rules that protect the result

- The choice of the final rule is saved before the untouched bars are read. An interrupted mission
  cannot choose another one.
- Untouched bars count as used when an earlier study, plan or mission of the same instrument has read
  them. The mission then says that it cannot confirm anything.
- The same rule on the same bars with the same costs is the same experiment. It is not run twice.
- A request to a paid model is counted before it is sent. An answer that was lost is not asked again.
- No rule is approved for trading. A rule that passes becomes a research finding, and the finding is
  withdrawn when the untouched bars do not confirm it.

## Budget, pause and restart

The owner sets the number of rules (1 to 12), the minutes (1 to 600) and the AI proposals (0 to 3).
AI proposals need a consent and a limit in USD. The limit is checked against the record of all costs
of this phone.

Every step is saved. Pause stops at the next safe point. When Android stops the app, the mission is
shown as interrupted and Continue goes on where it was. The mission runs in the process of the app. It
is not a foreground service yet, so Android can stop it while the app is in the background.

A cancelled mission gives its reserved bars back, unless it has opened them.

## Tests

- `ResearchGoalTest`: instructions in English and Sorani, and what must not be guessed.
- `MissionRunnerTest`: a strong real effect in test prices, prices without memory, a stop after every step
  with the same result, missing data, a lost answer of the model, a damaged file.
- `MissionUiTest`: the screen from the sentence to the report, restart, cancel, consent and limit.

All of them use generated prices.

## Missions on real prices

`./gradlew :core:p23:realDataCheck --args="--dir=/tmp/real --accept-terms --symbols=BTCUSDT --timeframe=H1 --from=2018-01 --to=2025-12 --steps=mission"`

| Data | Instruction | Time | Result |
|---|---|---|---|
| BTC 5m, 2024 | Why support levels break or reverse | 12 s | 1 rule tested, rejected |
| BTC 1H, 2018 to 2025 | The same | 11 s | 2 rules tested, both rejected |
| ETH 1H, 2018 to 2025 | The same | 5 s | 1 rule tested, rejected |
| BTC and SOL 5m, 2022 to 2024 | Formulas for momentum and return to the mean | 42 s and 37 s | 4 rules each, all rejected |

No rule passed every test, so the reserved bars stayed untouched each time. The times are from the build
machine.

These runs found three faults that random test prices had not shown:

- Binance stopped on 8 February 2018, and its hourly bars then started at 28 minutes past the hour until
  one of them was cut short by a bar on the full hour. Every rule on such data was refused. The import now
  leaves the short bar out and says so.
- The same rule on the same bars is not frozen twice, so a mission uses the plan of an earlier one. After an
  update of the app that changed any stored text, that plan was refused as "changed". The number of the engine
  (`ResearchProtocol.ENGINE`) is now part of the run and the experiment. The old record stays, and the plan
  runs again. A test fails when a record changes without a new number.
- A rule that loses in training never reaches the test windows. The report called that "more data is
  required". It now says that losses stopped the rule. Since design 4 a rule reaches every test window, see `PHASE09_VALIDATION_DESIGN.md`.

## Limits

- Missions ran on real BTC, ETH and SOL prices of the Binance archive, see below. No mission has run with a real AI model.
- The untouched part is one period of one instrument. It is one test and no proof.
- Rules only buy. One rule trades one instrument.
- FOT does not download gold or currency history. The owner imports a file.

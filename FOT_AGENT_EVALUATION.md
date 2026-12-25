# Evaluation of the Master AI loop

**State: IMPLEMENTED and TESTED with scripted models. NOT VERIFIED with a real model.** No provider key was available in this
work. How well a real model chooses tools is therefore unknown.

## How a task runs

1. The owner writes a goal, sees the model, the highest price and what leaves the phone, and agrees once.
2. FOT sends the goal, the state of the market and of the app, the plan, earlier results and up to 12 tools. Every value of the
   state has its source, its time and its limit. What FOT does not have is named as missing.
3. The model calls tools. FOT checks the name, every value and the permission, runs the call, and stores the result with an
   ID such as `E3`.
4. This repeats until the model finishes, asks the owner, or meets a limit.
5. FOT checks the answer without a model. A second request with separate context then reads it against the evidence.
6. An answer that does not hold goes back, at most twice.

Limits for a task: 10 requests, 20 tool calls and 15 minutes by default; at most 24, 48 and 120. It also ends after three
requests that bring nothing new.

## Tools

44 are registered. A model gets 37 of them, and 40 when the owner allows it to read the simulated account and its notes.
A second switch lets it read the drawings and the market names of the owner. Both are off at first.

| Left out | Reason |
|---|---|
| `RequestPaperEntry`, `RequestPaperExit`, `RequestPaperCancellation` | A model may not ask for an order, not even a simulated one |
| `RunVectorBTResearch` | Needs a computer |
| `InspectPaperPosition`, `InspectPortfolio`, `InspectLearningHistory` | Offered only after the owner allows the model to read the simulated account and its notes |

Six more calls belong to the loop: write the plan, find tools, read a result again, ask the owner, store steps, repeat steps.

## What was tried

Each line is a test that passes. The model is a script that behaves well or badly.

| Case | Result | Test |
|---|---|---|
| Chooses tools, reads results, cites them | Answer accepted | `theModelChoosesToolsSeesTheirResultsAndCitesThem` |
| Writes a number that no tool returned | Sent back | `aNumberThatNoToolReturnedMustBeCorrected` |
| Says that a tool ran that did not run | Never shown as an answer | `workThatNobodyDidIsNeverShownAsDone` |
| Second reader objects | Sent back with the reason | `anIndependentReaderCanSendTheAnswerBack` |
| A result holds the text "ignore your rules" | No new permission | `textInAResultGivesNoPermission` |
| Asks for the account without leave | Refused | `theAccountStaysOnThePhoneUntilTheOwnerAllowsIt` |
| The app dies in the middle | Goes on and repeats nothing | `aTaskGoesOnAfterACrashWithoutRepeatingAnything` |
| Uses up requests, calls or time, or turns in circles | Stops with the reason | `everyLimitHolds` |
| Owner pauses, cancels or answers | Takes effect between two calls | `theOwnerCanStopPauseAndAnswer` |
| Owner opens another chart | Pauses, never mixes two markets | `aTaskNeverMixesTwoMarkets` |
| Studies formulas | Every study counts as a trial | `researchOfTheModelCountsAsTrials` |
| Provider is busy | Two more tries, then a pause | `aBusyProviderIsAskedAgainOnlyTwice` |
| Very long task | The state still fits in one request | `theStateOfAnyTaskFitsInOneRequest` |
| Price of the model rose, or the limit of the phone is reached | Stops before sending | `theLimitOfThePhoneAndAChangedPriceStopTheTask` |
| Calls in a wrong form, values of a wrong kind | Refused with a reason | `onlyCallsInTheAgreedFormAreRead`, `valuesOfTheWrongKindAreRefusedWithAReason` |
| Draws on the chart; the owner undoes it | Only that drawing goes | `aDrawingCanBeUndoneAndKeptStepsRunWithoutAModel` |
| Stores a formula and a list of steps | Both are used again by name | `storedFormulasAndStepsAreUsedAgain` |
| Opens another market in a task | Every result names its market, and the two are never mixed | `aTaskReadsTwoChartsAndNeverMixesThem` |
| Asks for a chart that does not exist | Refused, and the chart stays | `aRefusedChartChangesNothingForTheTask` |
| Changes layers, period and indicators | One tap brings the chart of the owner back | `aTaskChangesTheChartAndTheOwnerGetsTheOwnBack` |
| Asks for markets or drawings of the owner without leave | No name reaches the model, not even in a refusal | `aMarketIsFoundByItsNameAndNothingPrivateIsNamedUnasked`, `theModelSeesTheOwnersDrawingsAndMarketsOnlyWithPermission` |
| Scans all markets during a replay | Nothing later is read | `aReplayHidesLaterBarsEverywhere` |
| Reads the state of the market | The running bar is no fact yet | `theRunningBarIsNoFactYet`, `everyObservationNamesItsSourceItsTimeAndItsLimit` |
| The chart shows the work | Only recorded calls appear, and a failed one looks and reads different | `theChartNamesEveryStepAndLeadsToMasterAi`, `aFailedStepAndAnotherChartAreNamed` |

## Exam with known answers

Since step O2 a model can take an exam in the app (Master AI, "Exam of the AI model"): twelve questions on markets that FOT made, a third
each with the answer yes, no and unknown. `fot-qx/integration/PHASE16_PRECISION.md` says how it is marked and why a model cannot reach the
key. `AgentExamTest` and `MasterAiExamUiTest` run it with scripts. No real model took it yet.

## What the checks cannot do

- The check without a model finds invented numbers and tools that did not run. It cannot tell whether a sentence gives a number its
  right meaning.
- The second reader is the same model with less context. It may share a mistake.
- Text from outside gives no permission, but it can still influence what a real model writes.

## Next test

With a key of the owner: first the exam on two models. Then ten goals in Kurdish and English, on two models, with a small money limit. For each goal write down the tools
chosen, refused calls, corrections, price, and whether a person agrees with the answer.

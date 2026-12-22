# Phase 03 — point-in-time, dataset identity and performance repairs

Status: delivered with JVM and Robolectric tests. Each row names the defect, what changed and the
test that fails without the change.

## Data correctness

| Defect | Repair | Test |
|---|---|---|
| Two files with the same prices but different availability times became one dataset | `DatasetManifest.availability` holds a hash over the availability of every row and is part of the dataset ID. Datasets without availability keep their old ID. The price fingerprint is unchanged. | `AvailabilityColumnImportTest.availabilityIsPartOfTheDatasetIdentityButNotOfThePriceFingerprint` |
| A second source revision or licence of the same content disappeared silently | The first manifest stays. The import result and the catalog audit log list every fact that differs, and the import screen shows it. | `PointInTimeIdentityRepairTest.aSecondRevisionOfTheSameContentIsReportedAndAudited` |
| The same records could be imported as real and as synthetic | Refused with `SYNTHETIC_STATUS_CONFLICT` | `…theSameRecordsCannotBeBothRealAndSynthetic` |
| A `\|` in an instrument or venue name could imitate another identity | The separator is escaped | `…aSeparatorInsideANameCannotImitateAnotherIdentity` |
| Gold, silver and indices were imported as FX; any symbol containing `ETH` was crypto | One `InstrumentClassifier` in `core:model` replaces four separate rules. An unrecognised symbol is `UNKNOWN` and the screen asks for the asset class. | `InstrumentClassifierTest`, `DatasetImportRequestTest`, `P23UiTest.datasetImportAsksForTheAssetClassOfAnUnknownSymbolInsteadOfAssumingFx` |
| The owner could not state what the volume column means; a CFD could claim exchange volume | Volume choice on the import screen; CFD with exchange volume is refused | `DatasetImportRequestTest`, `PointInTimeIdentityRepairTest.spotGoldHasTheFxWeekendAndACfdHasNoExchangeVolume` |
| Weekends of spot gold were reported as gaps | Spot metals use the FX weekend rule | same test |
| A partial download was continued although a changed remote file could go unnoticed; a body that ended early was accepted; a crash could leave old bytes beside a new validator | `ResumableDownloader` continues only with a validator or an expected checksum, compares the announced length, and deletes old bytes first | three new tests in `ResumableDownloaderTest` |

## Point in time

| Defect | Repair | Test |
|---|---|---|
| Replay stopped at the first event that was not available yet and lost every later event that was | An as-of view withholds that event and continues to the first event dated after the as-of time | `ReplayAvailabilityIdentityTest.asOfViewSkipsALateEventAndKeepsLaterEventsThatWereAvailable` |
| Unknown availability was treated as known | Such events are withheld. The caller can state `ASSUME_EVENT_TIME`; the report counts how often that was used. | `…unknownAvailabilityIsWithheldUnlessTheCallerAssumesTheEventTime` |
| No replay delivered events at the time they became known | `EventReplayer.pointInTime` orders events by availability | `…pointInTimeReplayDeliversEveryEventAtItsAvailabilityTime` (compared with the as-of view at many cut-offs) |
| A bar could state that it was known before it closed | Row refused with `AVAILABILITY_BEFORE_BAR_CLOSE` | `AvailabilityColumnImportTest.badAvailabilityRowsAreRejectedAndCounted` |
| Engines ignored that a source publishes bars late | `MarketSeries.publicationLagMs` adds whole bars of latency in `BacktestLabEngine` and `InstitutionalBacktester`, and moves the cut-off in `QxHistoricalInput`. Python workers do not receive such datasets. | `PointInTimeIdentityRepairTest.barsPublishedLateDelayEveryBacktestDecision`, `…historicalAnalysisUsesABarOnlyOnceItWasPublished` |

The old tests that required the replay to stop early, or that required availability to be left out
of the dataset ID, described these defects. They were rewritten, not removed.

## Performance and memory

| Defect | Repair | Evidence |
|---|---|---|
| Gap checking tested every missing bar, tens of millions for a gap of decades | `ExpectedClosureRule` counts closed bars from boundary to boundary | equal to the bar-by-bar count for three calendars, six bar lengths and both clock changes; a 35-year M1 gap finishes in the test time limit |
| Gap and issue lists in a manifest had no limit | 1,000 gaps and 20 out-of-order messages are listed; the counts stay complete | `…aDecadesLongGapAndManyDefectsKeepTheReportSmall` |
| Every import allocated all quote and trade columns, and a large file ran out of memory | Columns are allocated on first use (48 instead of 89 bytes per OHLCV row) and grow by half; a file that does not fit is refused with `TOO_LARGE_FOR_MEMORY` | `…aTableOnlyPaysForTheColumnsItUses`, `…aFileThatDoesNotFitInMemoryIsRefusedAndWritesNothing` |
| Volume profiles of the same bars were rebuilt for every variant, fold and look-ahead check | `InstitutionalSignalCache` builds each bar context once per profile setting. The look-ahead check still works on shortened datasets. | below |

Research job on synthetic H1 bars, one run in this container (4 cores), not on a phone. The SHA-256
of every report was the same before and after.

| Run | Before | After |
|---|---|---|
| Ablation, 60 bars | 7.3 s | 0.9 s |
| Ablation, 90 bars | 13.2 s | 2.1 s |
| Walk-forward, 90 bars, one fold set | 4.0 s | 3.6 s |

## Not covered

- No measurement on a physical phone.
- The replay engine has no screen yet; only tests and libraries use it.
- The publication lag is one number per dataset, the largest one. A source with one very late bar
  delays every decision on that dataset. This is the safe direction, not the exact one.

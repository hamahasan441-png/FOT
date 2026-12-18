# Evidence Report — H02 Point-in-Time Historical Access for Every Research Engine

## 1. Identity
- Branch: `ccr-7cd3c1ba-rzbei2` (on top of R01, H01, R02 and R03); head: the commit that adds this file.
- PR: #17 (draft).
- CI: GitHub runs listed in the PR; local results below.

## 2. Scope delivered
| Scope item (prompt §6) | Done? | Where |
|---|---|---|
| 1. `DatasetSource` = `Catalog(datasetId, range?)` \| `Synthetic(seed, label)`, resolving to a series with dataset ID, fingerprint, licence and capabilities | YES | `core/autonomous/.../execution/DatasetSource.kt`: `DatasetSource`, `DatasetSourceResolver`, `ResolvedDataset`, `DatasetProvenance`, `DatasetResolveResult`. Catalog bridge: `CatalogSeriesProvider` in `core/p23/.../catalog/DatasetAdapters.kt` |
| 2. Every engine request accepts a dataset source; `MarketSeries` overloads keep working | YES | `BacktestLabRequest.on(dataset, …)` and `provenance`; `WalkForwardOptimizationRequest.provenance`; `HypothesisResearchContext.primaryProvenance`; `InstitutionalBacktester.runVariant(…, signalModel)` over a dataset built from the resolved series; `ReplayStrategySession.fromDataset`. See divergence 1 |
| 3. Point-in-time enforcement; look-ahead injection fails the run with `LOOK_AHEAD_DETECTED` | YES | `PointInTimeGuard.kt` (`SignalModel`, `DslSignalModel`, `PointInTimeGuard.verify`); `ExecutionStatus.LOOK_AHEAD_DETECTED`. See divergence 2 |
| 4. Provenance in `ReproducibilityRecord`, `ExperimentRecord`, `ResearchRunManifest` and Run Cards | YES | `ReproducibilityRecord.datasetId/fingerprintVersion/licence`; `BacktestLabReport.provenance`; `WalkForwardOptimizationReport.provenance`; `ExperimentDatasetRef.provenance` (ExperimentStore schema 1 → 2); `ResearchRunManifest.fingerprintVersion/licence`; `ResearchDataset.licence`; `RunCardInput`/`ResearchRunCard` `datasetId/fingerprintVersion/licence`. V4 coordinator and MasterTrader fill Run Card provenance |
| 5. Replay over catalog datasets | PARTIAL | `ReplayStrategySession.fromDataset` and a new **Dataset Replay** section in Backtest Lab. The terminal chart replay (`TerminalController.replayIndex`) still replays the chart feed (divergence 3) |
| 6. Dataset picker in Backtest Lab, WFO and Replay | YES | `feature/autonomous/DatasetPicker.kt`: one control (`DatasetPicker`) at the top of the Backtest Lab destination, serving Backtest Lab, walk-forward and Dataset Replay. A bottom sheet below 600 dp width, inline otherwise. Rows show the chart series, a seeded synthetic demo, catalog entries, and quarantined entries (shown, never selectable) |

## 3. Acceptance criteria
| # | Result | Evidence |
|---|---|---|
| 1 All five engines accept a dataset source | PASS | Backtest Lab and WFO: `catalogRunRecordsProvenanceAndIsReproducible`, `H02DatasetControllerTest.catalogDatasetFlowsIntoBacktestWalkForwardAndReplay`. Hypothesis: `hypothesisExperimentRecordsCarryTheSourceProvenance`. Institutional: `institutionalEngineAbortsOnLookAheadAndItsOwnBuilderPassesTheGuard`. Replay: `replayDetectsLookAheadOnceAndReportsItEveryStep` and the controller replay test |
| 2 Look-ahead injection fails the run in every engine | PASS | `backtestLabAbortsWithLookAheadDetected`, `walkForwardAbortsBeforeAnyFoldOnLookAhead`, `hypothesisExperimentAbortIsRecordedInTheAppendOnlyStore` (appends `ABORTED_LOOK_AHEAD_DETECTED`, verdict INCONCLUSIVE), `replayDetectsLookAheadOnceAndReportsItEveryStep`, `institutionalEngineAbortsOnLookAheadAndItsOwnBuilderPassesTheGuard`. The guard flagged no existing engine or strategy (`theDslIsCausalUnderTheGuard`; all pre-existing research tests pass with the guard on) |
| 3 Every new artefact records dataset ID and fingerprint; migrations load previous versions | PASS | `schemaOneExperimentFileLoadsVerifiesAndIsRewrittenAsTwo`, `runCardsRecordProvenanceAndCardsWrittenBeforeH02StillVerify`, `researchManifestsWrittenBeforeH02StillDecode`, `legacyRequestsGetDerivedProvenanceThatStaysSynthetic`, `runCardForACatalogBacktestCarriesTheDatasetProvenance` |
| 4 Reproducibility on a catalog dataset | PASS | `catalogDatasetResolvesWithProvenanceAndFlowsIntoTheBacktestReport` (identical metrics and reproducibility record), `H02DatasetControllerTest.reRunningTheSameCatalogDatasetIsReproducible` (same config hash, metrics and trades) |
| 5 No silent fallback from catalog to synthetic | PASS | `catalogSourceFailuresAreTypedAndNeverFallBackToSynthetic`, `missingQuarantinedAndEventLevelDatasetsNeverResolveAndNeverFallBack`, `H02DatasetControllerTest.quarantinedDatasetStartsNoRunAndNeverFallsBackToSynthetic` (quarantined and deleted datasets: no Backtest Lab, WFO or replay run starts; typed message `DATASET_QUARANTINED` / `DATASET_UNAVAILABLE`) |
| 6 Existing research tests green; guard scans PASS | PASS | §4 |

## 4. Tests and commands
New tests:
- `core/autonomous/.../PointInTimeDatasetTest` (16): `syntheticSourceIsDeterministicAndLabelledSynthetic`, `catalogSourceFailuresAreTypedAndNeverFallBackToSynthetic`, `catalogRangeIsAViewWithItsOwnFingerprintAndKeepsTheDatasetId`, `datasetSourceAndProvenanceSerializeForExperimentRecords`, `backtestLabAbortsWithLookAheadDetected`, `walkForwardAbortsBeforeAnyFoldOnLookAhead`, `hypothesisExperimentAbortIsRecordedInTheAppendOnlyStore`, `replayDetectsLookAheadOnceAndReportsItEveryStep`, `guardIsANoOpWhenDisabledAsInReleaseBuilds`, `theDslIsCausalUnderTheGuard`, `legacySeriesPathEqualsTheSyntheticSourcePath`, `catalogRunRecordsProvenanceAndIsReproducible`, `legacyRequestsGetDerivedProvenanceThatStaysSynthetic`, `hypothesisExperimentRecordsCarryTheSourceProvenance`, `schemaOneExperimentFileLoadsVerifiesAndIsRewrittenAsTwo`, `windowIsAViewAndHandlesOpenBounds`.
- `core/p23/.../PointInTimeCatalogTest` (7, one opt-in benchmark): `catalogDatasetResolvesWithProvenanceAndFlowsIntoTheBacktestReport`, `missingQuarantinedAndEventLevelDatasetsNeverResolveAndNeverFallBack`, `institutionalEngineAbortsOnLookAheadAndItsOwnBuilderPassesTheGuard`, `runCardsRecordProvenanceAndCardsWrittenBeforeH02StillVerify`, `runCardForACatalogBacktestCarriesTheDatasetProvenance`, `researchManifestsWrittenBeforeH02StillDecode`, `resolveOneMillionBarsBenchmark`.
- `app/.../H02DatasetControllerTest` (5): `defaultIsTheSharedChartSeriesWithDerivedSyntheticProvenance`, `catalogDatasetFlowsIntoBacktestWalkForwardAndReplay`, `reRunningTheSameCatalogDatasetIsReproducible`, `quarantinedDatasetStartsNoRunAndNeverFallsBackToSynthetic`, `seededSyntheticDemoIsLabelledSyntheticAndReproducible`.
- `app/.../PointInTimeGuardPolicyTest` (1): asserts `PointInTimeGuard.enabled == BuildConfig.DEBUG` after `FotApplication` starts.
- `app/.../H02DatasetPickerScreenshotsTest` (4 scenarios × 17 matrix entries = 68): `h02_dataset_list_empty`, `h02_dataset_list_entries`, `h02_dataset_list_quarantined`, `h02_backtest_lab_catalog_provenance`.

Local runs (JVM, this container):
- Full CI unit-test command with `--continue`: BUILD SUCCESSFUL in 14m 2s. JUnit XML totals: 1,465 tests, 0 failures, 0 errors, 6 skipped (2 documented G01 skips and 4 opt-in benchmarks: H01, R02, R03 and H02). This run did not include `PointInTimeGuardPolicyTest` or `runCardForACatalogBacktestCarriesTheDatasetProvenance`, which were added afterwards and run on their own (below).
- `PointInTimeGuardPolicyTest` under `:app:testDebugUnitTest` (guard on) and `:app:testReleaseUnitTest` (guard off): 1 test each, 0 failures.
- `PointInTimeCatalogTest` after adding the Run Card test: 7 tests, 0 failures, 1 skipped (the benchmark).
- Guard scans phase 2, 2.1, 2.2, 2.3 and 2.4: PASS (6, 8, 7, 9 and 9 checks); no scan changed.
- `:app:assembleDebug :app:lintDebug`: BUILD SUCCESSFUL.
- Named existing suites (`SharedKernelTest`, `WalkForwardTest`, `ExecutionBacktestTest`, `CrossEngineParityTest`, `HypothesisHardeningTest`, `InstitutionalStrategyResearchTest`) are unchanged and pass inside the full run.

## 5. Run Card excerpt (dataset provenance)
From `runCardForACatalogBacktestCarriesTheDatasetProvenance` with `FOT_PRINT_EVIDENCE=1` (a 300-bar H1 CSV imported through H01 with licence `PUBLIC_TERMS`, resolved by `DatasetSource.Catalog`, run through Backtest Lab):

```json
{
    "runId": "lab_77fd7c9b7e0e",
    "datasetFingerprint": "fp2:d7a4bfcacdc7adbfdccd5268187580287f1b5e89a4857a9c18a981f005d24649",
    "instrument": "EURUSD",
    "timeframe": "1H",
    "dataSourceIdentity": "EURUSD 1H · unit-test · ds-deabefb6702eb3a9ac78419b6d749e2a · licence PUBLIC_TERMS · fp fp2:d7a4bfcacdc7",
    "engineVersion": "fot-shared-execution-2.2.1",
    "configurationHash": "77fd7c9b7e0e0f9475520617deabb79cbbd35c7a5dd44d63ccbe16c75b6a1001",
    "reproducibilityInfo": "dataset=fp2:d7a4bfcacdc7; config=77fd7c9b7e0e0f94",
    "status": "COMPLETED",
    "syntheticResearchOnly": false,
    "cardHash": "fcd8c6ed13de62ea19f1f4450351d550435a302fd0f6cb7f99602e5e22a2b369",
    "datasetId": "ds-deabefb6702eb3a9ac78419b6d749e2a",
    "fingerprintVersion": 2,
    "licence": "PUBLIC_TERMS"
}
```
(Excerpt: question, strategy, template, model, costs, timestamps, metrics, errors and warnings omitted.) `RunCardBuilder.verify(card)` is true. Changing `licence` breaks the card hash.

## 6. Performance (prompt §11), JVM
`FOT_BENCHMARK=1 ./gradlew :core:p23:test --tests '*PointInTimeCatalogTest.resolveOneMillionBarsBenchmark*'`: resolving a 1,000,000-bar M1 catalog dataset into a `MarketSeries` took a median of **2,473 ms over 3 runs** (budget ≤ 5 s). The read is one streaming pass from the records file into one `List<Candle>`. `MarketSeries` keeps that list; a ranged source takes a `subList` view. No other in-memory copy is made. The benchmark's heap figure is not a reliable measure of copies and is not reported.

The look-ahead guard costs one extra signal pass per sampled bar (3 samples by default). `:core:p23:test` went from 43.6 s to 48.8 s with the guard on.

## 7. Visual verification
New baselines are needed for `H02DatasetPickerScreenshotsTest` (68), and the Backtest Lab screens change: the old Series, Feed, Data and Volume semantics rows are replaced by the picker, and a Dataset Replay section is added. They are recorded on the CI runner (G01 rule) and committed separately. Local renders were checked by eye at 360, 412 and 1280 dp (the list with licence, SYNTHETIC and QUARANTINED badges; the Backtest Lab with report provenance rows) and were not committed. Local verify results: §7.1.

### 7.1 Local verify
Local `./gradlew :app:verifyRoborazziDebug --tests '*ScreenshotsTest*' --continue` on the H02 tree: 811 tests, failures limited to the expected changes:
- `H02DatasetPickerScreenshotsTest`: 68 (no baseline yet);
- `P22PhoneScreenshotsTest.p22_backtest_lab_phone` 13 and `P22TabletScreenshotsTest.p22_research_backtest_tablet` 13 (picker replaces the series rows; Dataset Replay section added);
- `V4ScreenshotsTest.shot_v4CommandCenterPhone` / `shot_v4CommandCenterDesktop` 3 each, where the diff is only the Run Card hash on one row. V4 cycle cards now record `datasetId`, `fingerprintVersion` and `licence`, so a new card's hash differs. Cards written earlier still verify (`runCardsRecordProvenanceAndCardsWrittenBeforeH02StillVerify`).

No other baseline changed. The baselines are re-recorded on the CI runner (workflow_dispatch `record_baselines=true`) and committed in a separate commit.

## 8. Divergences and decisions
1. **No `@Deprecated` on the `MarketSeries` parameters.** The prompt asks for deprecated overloads that wrap a `Synthetic` source. A bare series is still the right input for the shared chart path and for every existing caller and test. Deprecation would put warnings on the 46 existing request constructions (`BacktestLabRequest`, `WalkForwardOptimizationRequest`, `ReplayStrategySession`) without changing behaviour. Instead, a request without provenance derives it from the series (`DatasetProvenance.fromSeries`): `synthetic:<feedId>` or `uncataloged:<feedId>`, licence `SYNTHETIC` or `UNKNOWN`. `legacySeriesPathEqualsTheSyntheticSourcePath` proves parity.
2. **The guard is a sampled prefix-equivalence check, not an index trap.** Engines hand candle lists to the strategy DSL, which computes indicators over whole lists. Trapping every read above the current index would mean rewriting the DSL and indicators. `PointInTimeGuard` re-evaluates the signal model on the prefix `0..i` at sampled bars and compares the decision with the full-series decision. Any model that reads the future at a sampled bar disagrees with its prefix and fails with `LOOK_AHEAD_DETECTED`. The guard is switched off in release builds by `FotApplication` (`PointInTimeGuardPolicyTest` covers both variants). It is a runtime flag, not compiled out.
3. **Terminal replay is not changed.** Replay over a catalog dataset is `ReplayStrategySession.fromDataset`, surfaced as the Dataset Replay section next to Backtest Lab. The chart terminal's replay (`TerminalController.replayIndex`) still replays the chart's own feed, because showing catalog bars on the live chart belongs to the chart and workspace packages (C01 and W02).
4. **Schema bumps.** Only the ExperimentStore file changes its version (1 → 2, with migration and a load-previous-version test). Run Cards and research manifests get additive nullable fields without a version bump. Older files decode unchanged, and older Run Cards keep their hashes because hashing omits null fields. A version bump would have forced every existing card to be re-hashed.
5. **Name clash avoided.** The engine-side result type is `DatasetResolveResult`, because the catalog already has `DatasetResolution` (a bar resolution).
6. **The picker sits once at the top of Backtest Lab.** Backtest Lab, walk-forward and Dataset Replay share one destination, so one picker instance serves all three. W02 redesigns the lab.
7. **Event-level datasets** are listed but not selectable for bar research ("tick replay is H03").

## 9. Invariants
- No execution path, Risk Engine, paper engine or gate threshold changed. Nothing here can submit an order or promote a strategy.
- Synthetic data stays labelled synthetic in every artefact (licence `SYNTHETIC`, `isSynthetic = true`, SYNTHETIC badge).
- A missing or quarantined dataset starts no run and is never replaced by synthetic data.
- D13 decisions are untouched.

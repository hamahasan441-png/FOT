# 16 — Performance Report

All numbers below are from actual commands in this workspace or cited baseline reports; no device frame-time or live-feed claim is made.

## 1. Measurement environment

- Cloud Linux VM (JVM), Gradle wrapper with JDK 21, offline dependency cache at `/workspace/homes/66218e7e5da00fba3827c6df/.gradle`.
- Robolectric SDK 36 JVM renders for UI tests/screenshots (native graphics mode).
- No Android emulator or physical device available: device CPU/GPU/memory/battery/frame-time **NOT TESTED**.

## 2. V3 measurements (JVM unit/UI test wall time)

Source: `core/p23/build/test-results/test/TEST-com.fot.core.p23.V3IntelligenceTest.xml` and `app/build/test-results/testDebugUnitTest/TEST-com.fot.app.V3IntelligenceUiTest.xml`.

`V3IntelligenceTest` (7 tests, total reported 19.627 s):

| Test | Time (s) |
|---|---|
| `researchEvolutionManifestMonteCarloAndSensitivityStayHonestOnSyntheticData` | 18.980 |
| `crossEngineOutcomeRiskVetoIsAbsoluteAndCoordinatorCoversAllTwentyLayers` | 0.341 |
| `registryPreservesLegacyAndInstitutionalIdsFamiliesAndUserOps` | 0.129 |
| `profileABLevelsCarryFullMetadataAndRenderThroughExistingChartLayer` | 0.087 |
| `structureEventsAreCausalPointInTimeWithConfirmationTimestampsAndExplicitMtf` | 0.055 |
| `resolverIsExplainableBoundedNeverAutoAppliesAndReturnsUnknownWhenEvidenceIsInsufficient` | 0.025 |
| `streamStateNeverPromotesSyntheticToLiveAndMapsUnconfiguredProviders` | 0.005 |

`V3IntelligenceUiTest` (7 tests, total reported 34.748 s; Gradle command `BUILD SUCCESSFUL in 41s`):

| Test | Time (s) |
|---|---|
| `v3ResearchManifestAndVerdictStayHonestAndNeverAutoPromote` (includes research run + Compose render) | 22.456 |
| `v3InstitutionalPreviewNeverChangesChartAndActivationRequiresInstitutionalTerminal` | 8.920 |
| `v3TemplateStudioFiltersPreviewsResolverAndExplicitActivation` | 1.673 |
| `v3TemplateStudioRendersOnPhoneWidthWithoutExactLiveLabelOrInlineDrafts` | 0.572 |
| `shot_v3TemplateStudioPhone` | 0.554 |
| `v3AiDraftLifecycleNeedsExplicitApprovalAndNeverOverwritesExistingTemplates` | 0.307 |
| `shot_v3TemplateStudioDesktop` | 0.245 |

Other measured command durations in V3 session:

- `:app:testDebugUnitTest --offline --tests V3IntelligenceUiTest --tests P22UiTest.templateStudio...` → 1m13s (includes compile).
- Regression `P22UiTest` + `P22ControllerTest` + `P231InstitutionalUiTest` + `P23UiTest` (37 tests) → BUILD SUCCESSFUL in 3m14s.
- `:app:assembleDebug --offline` → BUILD SUCCESSFUL in 16s; debug APK `app/build/outputs/apk/debug/app-debug.apk` = 26,266,467 bytes.
- `:core:p23:test --offline` full (60 tests) → BUILD SUCCESSFUL.
- `P23ControllerTest` → see `15_TEST_AND_REGRESSION_REPORT.md` (actual result).
- `recordRoborazziDebug` V3 screenshots → BUILD SUCCESSFUL in 17s, 2 PNGs.

These are JVM test durations including engine/research/render work, not standalone microbenchmarks and not Android device frame-time evidence. In particular the core research test (~19 s) and UI research test (~22 s) show `ResearchEvolution.run` on 240-bar synthetic series with sensitivity + 60 MC trials is a heavy off-main action; UI runs it via `runAction` on `Dispatchers.Default` with a busy indicator and atomic overlap guard.

## 3. Historical baseline (P2.3.1 probe, not re-measured in V3)

From `fot-p2.3.1/13_PERFORMANCE_REPORT.md` (same repo, prior session, JVM synthetic probe `InstitutionalPerformanceProbe.run(20_000, 300, 300)`):

| Measurement | Operations | Elapsed | Throughput |
|---|---|---|---|
| Footprint aggregation | 20,000 events | 144.93 ms | 138,002 events/s |
| Order-flow analytics | 9 bars | 10.82 ms | 832 bars/s |
| Big Trade adaptive threshold/clustering | 20,000 events | 91.56 ms | 218,431 events/s |
| Incremental profile update + snapshot | 300 steps | 227.59 ms | 1,318 updates/s |

V3 did not add a new standalone benchmark harness; these figures are cited baseline context only and must not be read as V3 or device measurements.

## 4. Reliability/bounded behavior observations

- Template registry performs in-memory adapter reads over 11 base entries (5 legacy + 6 institutional) plus user/drafts; resolver evaluates all entries in one pass; UI displays top 6. Core resolver test runs in 25 ms including JUnit overhead.
- V3 research runs off the UI main thread via `QuantOsScreen.runAction` (`Dispatchers.Default`) with busy state and atomic `actionInFlight` guard; blocking core loops are not cooperatively cancellable (documented limitation).
- Registry persistence reads/writes only its own small properties file; native repositories handle their own files. Restart persistence tested.
- No memory retention / long-running session / repeated import-export loop stress test was run; NOT TESTED.
- Device rendering, jank, RSS, CPU, battery, thermal and high-frequency live event rates NOT TESTED (no device/live feed).
- R8 shrinking NOT CONFIGURED; debug APK size only observed; release build not re-run in V3 session (P2.3.1 baseline release APK was 17 MB unsigned).

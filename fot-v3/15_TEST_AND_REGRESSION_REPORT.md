# 15 — Test and Regression Report

All results are from commands actually run in this workspace on the V3 feature branch (`d5ae520` core, `f75e58f` UI, plus docs). Environment: JDK 21, Gradle offline cache, Robolectric SDK 36 JVM, no Android device/emulator.

## 1. Command results (final state)

| Check | Command | Result |
|---|---|---|
| Core V3 tests (final) | `./gradlew :core:p23:test --tests 'com.fot.core.p23.V3IntelligenceTest' --offline -q` | PASS — 7/7; report XML available |
| Full `core:p23` suite | `./gradlew :core:p23:test --offline -q` | **BUILD SUCCESSFUL**; **60 tests, 0 failures, 0 errors, 0 skipped** (includes V3 7 + existing P2.2/P2.3/P2.3.1 core tests) |
| V3 UI/controller tests | `./gradlew :app:testDebugUnitTest --offline --tests 'com.fot.app.V3IntelligenceUiTest'` | **BUILD SUCCESSFUL in 41s**; **7 tests, 0 failures, 0 errors, 0 skipped**, XML time 34.748 s |
| V3 + existing Template Studio regression | `./gradlew :app:testDebugUnitTest --offline --tests 'com.fot.app.V3IntelligenceUiTest' --tests 'com.fot.app.P22UiTest.templateStudioShowsLibraryAndIsolatedDraftsSection'` | **BUILD SUCCESSFUL in 1m13s**; 8 tests pass |
| Existing P2.2/P2.3 app regression | `./gradlew :app:testDebugUnitTest --offline --tests 'com.fot.app.P22UiTest' --tests 'com.fot.app.P22ControllerTest' --tests 'com.fot.app.P231InstitutionalUiTest' --tests 'com.fot.app.P23UiTest'` | **BUILD SUCCESSFUL in 3m14s**; **37 tests, 0 failures** (P22UiTest 9, P22ControllerTest 7, P231InstitutionalUiTest 18, P23UiTest 3) |
| P2.3 controller/gateway tests | `./gradlew :app:testDebugUnitTest --offline --tests 'com.fot.app.P23ControllerTest'` | **BUILD SUCCESSFUL in 9s**; **5 tests, 0 failures, 0 errors, 0 skipped**, XML time 5.442 s |
| V3 screenshot recording | `./gradlew :app:recordRoborazziDebug --offline --tests 'com.fot.app.V3IntelligenceUiTest.shot_*'` | **BUILD SUCCESSFUL in 17s**; 2 PNGs (`v3_template_studio_desktop.png`, `v3_template_studio_phone.png`) copied to `fot-v3/visual/` |
| Debug APK build | `./gradlew :app:assembleDebug --offline` | **BUILD SUCCESSFUL in 16s**; `app/build/outputs/apk/debug/app-debug.apk` 26,266,467 bytes |
| Compile | `./gradlew :feature:autonomous:compileDebugKotlin :app:compileDebugUnitTestKotlin --offline -q` | PASS (exit 0) |
| Guards | `python3 tools/phase2/scan_phase2.py`, `tools/phase21/scan_phase21.py`, `tools/phase22/scan_phase22.py`, `tools/phase23/scan_phase23.py` | PASS — phase2 6/0, phase21 8/0, phase22 7/0, phase23 9/0 |
| Artifact verifiers | `python3 tools/phase2/verify_artifacts.py`, phase21/22/23 `verify_artifacts.py` | all PASS (exit 0), prior artifacts/screenshots/docs preserved |

Not re-run locally in V3 session: full all-module Gradle test matrix, `:app:lintDebug`, release build/lintVitalRelease, gateway service tests, Python/Go service tests (baseline P2.3.1 results exist). PR CI is expected to run the full workflow.

## 2. V3 core tests (`V3IntelligenceTest`, 7/7 pass)

1. `streamStateNeverPromotesSyntheticToLiveAndMapsUnconfiguredProviders` — synthetic/empty/stale/invalid/valid provider mappings; no synthetic→LIVE.
2. `registryPreservesLegacyAndInstitutionalIdsFamiliesAndUserOps` — 14 families; 5 legacy + 6 institutional IDs; all 11 base templates valid with dependencies/market compatibility/provenance; built-in edit rejected `BUILTIN_READ_ONLY`; user create/edit/compare/duplicate/export; invalid import rejected; archive/restore; restart persistence of own metadata + native user template; AI draft isolation, confirmation required, new user template created.
3. `resolverIsExplainableBoundedNeverAutoAppliesAndReturnsUnknownWhenEvidenceInsufficient` — explicit confirmation/no auto apply; sufficient OOS evidence yields compatible recommendation in 0..1 with not-probability-of-profit label, synthetic/proxy limitations and bounded parameter recs; wrong market INCOMPATIBLE; missing evidence UNKNOWN/null; insufficient OOS UNKNOWN/null; missing engine dependency INCOMPATIBLE; risk BLOCKED constraint INCOMPATIBLE.
4. `profileABLevelsCarryFullMetadataAndRenderThroughExistingChartLayer` — Profile A/B levels carry price/source/window/time/version/quality/confidence semantics/invalidation; existing chart layer lines populated; synthetic honesty; approximation flagged.
5. `structureEventsAreCausalPointInTimeWithConfirmationTimestampsAndExplicitMtf` — prefix-only structure events, event/confirmation timestamps, explicit MTF uses only complete higher-timeframe groups.
6. `crossEngineOutcomeRiskVetoIsAbsoluteAndCoordinatorCoversAllTwentyLayers` — Risk BLOCKED final veto; UNKNOWN/NO_DECISION honesty; 20 layers covered; engine versions; missing DOM/heatmap and approximation limits; no probability claim.
7. `researchEvolutionManifestMonteCarloAndSensitivityStayHonestOnSyntheticData` — manifest fingerprint/config hash/synthetic/point-in-time/look-ahead flags/template ID; sensitivity grid; MC note not forecast probability + verdict; no auto promotion; empty MC `INSUFFICIENT_DATA` with null median.

## 3. V3 app/UI tests (`V3IntelligenceUiTest`, 7/7 pass)

1. `v3TemplateStudioFiltersPreviewsResolverAndExplicitActivation` — registry tags, 11 base entries, 14 families, legacy set, 6 institutional, family+market filters + empty state, preview-only selection, dependency/parameter/validation panels, resolver explicit/UNKNOWN/no compatible/no auto-apply, explicit activation updates shared chart template while paper snapshot unchanged, export + invalid import fail-closed.
2. `v3InstitutionalPreviewNeverChangesChartAndActivationRequiresInstitutionalTerminal` — read-only preview, navigation button tag, activation refused, chart state equality unchanged, message explains Institutional Terminal.
3. `v3AiDraftLifecycleNeedsExplicitApprovalAndNeverOverwritesExistingTemplates` — isolated draft catalog; unconfirmed approval refused; draft activation refused; personal user template unchanged; confirmed approval creates new user template; draft marked APPLIED.
4. `v3ResearchManifestAndVerdictStayHonestAndNeverAutoPromote` — real `runV3Research()` on active synthetic series; manifest flags/hashes/template; verdict INCONCLUSIVE/INSUFFICIENT_DATA; reasons; MC disclaimer; no promoted strategy versions; UI report rendered.
5. `v3TemplateStudioRendersOnPhoneWidthWithoutExactLiveLabelOrInlineDrafts` — 390×844 qualifier; V3 sections; existing AI draft section and built-in library still present; no exact standalone "LIVE" text.
6. `shot_v3TemplateStudioDesktop` — Robolectric JVM screenshot.
7. `shot_v3TemplateStudioPhone` — Robolectric JVM screenshot.

During development, initial runs exposed and fixed: institutional parameter default (4.0) violating an over-tight 80.0 min (schema now 0..100 preserving native value); empty-trade Monte Carlo note missing explicit "not a forecast probability" wording and test expecting INCONCLUSIVE (note improved; test accepts honest INSUFFICIENT_DATA/INCONCLUSIVE); UI test assumptions (some templates are INCOMPATIBLE not UNKNOWN; legacy template apply resets template panes by design; nested-scroll click via semantics action; text case). Final reruns are green.

## 4. Test matrix coverage

### Unit
Covered by `core:p23` 60 tests and V3 tests: data normalization/quality (existing + `streamState...`), Footprint/Big Trade/Dual HVN/Order Flow/Market Structure (existing P2.3.1 tests + V3 profile/structure/cross-engine), template registry/adapters/migration (`registryPreserves...`), resolver (`resolverIsExplainable...`), parameter validation (same + UI validate), Risk Engine (`crossEngine...`, `RiskContextHardeningTest` baseline), strategy/replay/backtest (`InstitutionalStrategyResearchTest` baseline + V3 research), AI draft lifecycle (`registry...`, `v3AiDraftLifecycle...`).

### Integration
| Flow | Evidence |
|---|---|
| Market Data → Quality → Intelligence | `LegacyMarketDataBridge` → `StreamStateResolver` → `ProfileABIntelligence`/`IntelligenceCoordinator` in `profileAB...`, `crossEngine...`, `streamState...` |
| Footprint → Order Flow | Existing `ReplayStepReport` fields consumed by `CrossEngineAggregator`; existing `InstitutionalQuantEnginesTest` |
| Big Trade → Dual HVN | Confluence/Big Trade evidence in `crossEngine...`; existing strategy/research tests |
| Structure → Strategy | `StructureIntelligence` contracts + `StrategyDecision` in `crossEngine...`; existing `MarketStructureAdapter` tests |
| Template → Chart | `v3TemplateStudioFiltersPreviewsResolverAndExplicitActivation` via `TerminalController.applyTemplateById`; `P22UiTest` |
| Template → Quant Engines | `AutonomousController.v3ResearchDataset()` selects institutional profile/adaptive config; `v3ResearchManifest...` |
| Template → Backtest | `runV3Research()` manifest `templateId` equals selected institutional ID; report in UI |
| Research → Risk | `ResearchEvolution` never promotes; `crossEngine` risk veto; existing `MasterTraderTest`/`RiskContextHardeningTest`; no new direct research→risk call added |
| Master Trader → Paper Decision | `P23ControllerTest` re-run 5/5 PASS |
| UI → Controller → Engine → Storage | V3 UI tests for activate/filter/resolve/import/export/research; `registry...` restart persistence; `P22ControllerTest` |

### Regression
- Five legacy IDs / six institutional IDs: `registryPreserves...` and UI test.
- User templates & versions: `registryPreserves...`, `P22ControllerTest.templateIntelligence...`, `v3AiDraftLifecycle...`.
- Chart state: preview/institutional preview leaves state unchanged; explicit activation updates shared chart state; `P22UiTest.nineDestinationsAndFourModesShareChartState`.
- Saved drawings/workspace: existing P2.1/P2.2 tests baseline; V3 made only additive optional fields to `ChartLevelLine` and did not touch drawing code.
- Paper sessions: V3 UI test asserts paper snapshot unchanged across template preview/activation; existing `P22UiTest.paperTrading...` passes.
- Research records: existing `P22ControllerTest`/Learning Center tests pass; V3 research never promotes.
- Navigation: `P22UiTest` 9/9 includes destinations/modes; `P23UiTest` 3/3 passes.
- Import/export formats: native `TemplateOsService` delegation; export tag + invalid import test; registry export/import test.

### Failure tests
| Failure class | Covered? | Evidence |
|---|---|---|
| Missing data | Yes | `StreamStateResolver` empty→UNAVAILABLE; resolver UNKNOWN; existing tests |
| Stale data | Partial | `StreamStateResolver` STALE mapping tested; raw stale report fixture not separately added; existing data-quality tests |
| Duplicate events / out-of-order / book sequence gaps | Baseline existing | `InstitutionalQuantEnginesTest` (P2.3.1) in full core suite; V3 cross-engine marks missing book evidence; no new V3 live-feed tests |
| Missing credentials | Baseline existing | `P23ControllerTest` gateway URL/token boundary; JForex redaction test baseline; no credentials used/added in V3 |
| Gateway timeout | Partial | `P23ControllerTest` unreachable loopback health failure; gateway security/timeout tests baseline, not re-run |
| Engine cancellation | Baseline existing / code | `ToolRegistryHardeningTest` baseline; V3 UI atomic overlap guard; V3 research blocking loops not cooperatively cancellable |
| Invalid template | Yes | `registryPreserves...` invalid import/validation; UI invalid import fail-closed |
| Unsupported instrument | Baseline only | Existing P2.3/P2.3.1 tests; no dedicated V3 test added (resolver/instrument context is text field) |
| Incompatible market | Yes | `resolverIsExplainable...` crypto vs forex; UI filters |
| Risk UNKNOWN | Yes | `crossEngine...` unknown/no-decision honesty |
| Risk BLOCKED | Yes | `crossEngine...` absolute veto; resolver blocked constraint |
| Corrupt persisted record | Partial / baseline | Existing P2.2 store corrupt-schema tests; V3 registry load sets `lastLoadWarning` but corrupt metadata specific test not added |
| Process restart | Yes | `registryPreserves...` reconstructs repo/TemplateOs/registry and verifies persisted archive/user template |

## 5. Not tested / residual gaps

- No device/emulator instrumentation tests: **NOT TESTED** (Robolectric screenshots are JVM only).
- Live feeds/providers, live gateway/OpenRouter, real vectorbt parity: **NOT CONFIGURED / BLOCKED / INCONCLUSIVE / NOT TESTED**.
- Release build, R8, lint, full all-module Gradle suite, stress/soak/memory tests: **NOT TESTED** in V3 session.
- PR CI on content commit `2846877`: GitHub Actions run `50050044857` completed **success** at `2026-12-17T12:22:33Z` (includes full configured tests, screenshot recording, lint and guards); a docs-only addendum commit triggers a fresh docs-only CI run. See `18_FINAL_DELIVERY_RECORD.md` addendum.

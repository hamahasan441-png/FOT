# FOT P2.2.2 — Android Device Validation

## 1. Scope and result

- Branch: `audit/p2-2-2-final-integration-closure`
- Base commit: `2f1f26eef188b9e62f0ac0dc35135ba260f22419` (`main`, merge of PR #5 / P2.2.1)
- Audit date: 2026-12-16 (UTC)
- Device validation status: **NOT TESTED — BLOCKED**
- Blocker: no Android emulator, no Android system image, no AVD and no connected physical device exist in this environment.

No APK was installed, launched or inspected on a device or emulator for this report. No real device screenshot, logcat, frame timing, memory reading or device crash result exists. Robolectric screenshots are JVM-rendered images. They are **not** real-device screenshots.

## 2. Environment evidence

Commands were run against `ANDROID_HOME=/tmp/tools/android-sdk` on the audit workspace.

| Check | Observed result | Meaning |
| --- | --- | --- |
| SDK folders | `build-tools`, `cmdline-tools`, `licenses`, `platform-tools`, `platforms` exist. `emulator` and `system-images` do not exist. | No emulator binary and no system image are installed. |
| `platform-tools/adb version` | `Android Debug Bridge version 1.0.41`, `Version 37.0.3-16887417` | `adb` exists. |
| `platform-tools/adb devices -l` | `List of devices attached` with no device entries. | No physical device or running emulator is connected. |
| `command -v emulator`, `command -v adb`, `command -v avdmanager`, `command -v sdkmanager` | No executable found on `PATH`. | Tools are not on `PATH`; only `adb` was found by absolute path under the SDK. |
| `~/.android/avd` | Directory does not exist. | No AVD is created. |
| `/dev/kvm` | Exists (`crw-rw-rw-`). | KVM device is present, but it is not enough without the emulator package and a system image. |

Exact missing items:

1. Android Emulator package (`$ANDROID_HOME/emulator/emulator` binary) or a physical Android device with USB debugging.
2. Android system image for the emulator (for example `system-images;android-36;google_apis;x86_64`).
3. An AVD created with `avdmanager` and booted successfully.
4. A device or emulator listed by `adb devices -l`.
5. A built APK installed on that target, launch logs, device screenshots, crash logs and performance traces.
6. A device/emulator model, Android version, real screen dimensions, and installed APK SHA-256 (not available without a target and install).

## 3. Automated evidence that exists (JVM/Robolectric only)

The repository has Compose UI tests under Robolectric and pure unit tests. These tests run on the JVM. They do not prove real-device rendering, touch input, lifecycle, process death, memory use or responsiveness.

Roborazzi images in `fot-p2.2/visual/` (13 files: 9 phone + 4 tablet) are rendered by `P22ScreenshotsTest.kt`:

- Phone class: `@Config(sdk = [36], qualifiers = "w412dp-h915dp-xhdpi")`
- Tablet class: `@Config(sdk = [36], qualifiers = "w1280dp-h800dp-mdpi")`
- Renderer: Robolectric `GraphicsMode.Mode.NATIVE` in JVM.

`fot-p2.1/visual/` has 14 additional Roborazzi images from `P21ScreenshotsTest.kt`. Both sets are automated visual artifacts, not device screenshots.

## 4. Required scenario status

Status terms:

- **VERIFIED (automated only)**: an automated JVM/Robolectric test checks the behavior. Device behavior is still **NOT TESTED**.
- **NOT TESTED**: no device or emulator run exists.

### 4.1 Main terminal

| Required scenario | Automated evidence (JVM/Robolectric only) | Device status |
| --- | --- | --- |
| App launches, no crash on startup | `NavigationAndShellTest.phoneShellStartsOnChartTerminalWithNoLoginScreenAndBottomBar`; `P22UiTest.chartTerminalOpensQuantOsAndBackReturnsToSharedChart`; `ManifestAndConfigTest` (manifest/config). | **NOT TESTED** on device. |
| Navigation works | `NavigationAndShellTest.bottomBarNavigatesToWorkspaceTerminalSignalsVirtualAndMore`; `NavigationAndShellTest.moreHubListsAll25CanonicalScreensAndOpensSettings`; `P22UiTest.chartTerminalOpensQuantOsAndBackReturnsToSharedChart`; `P22UiTest.nineDestinationsAndFourModesShareChartState`. | **NOT TESTED** on device. |
| Chart remains dominant screen | `P22UiTest.chartTerminalOpensQuantOsAndBackReturnsToSharedChart` asserts `chart_terminal_screen` exists in Live Chart. No test measures chart area share or small-screen compression. | **NOT TESTED** on device. |
| Focus Mode works | `P22UiTest.nineDestinationsAndFourModesShareChartState`; `P22ControllerTest.fourModesShareOneChartStateAndNineDestinationsAreSelectable`; `TerminalUiTest.focusAndWorkspaceModesShareStateAndLayoutsRenderPanes`. | **NOT TESTED** on device. |
| Workspace Mode works | Same tests as Focus Mode; `NavigationAndShellTest.expandedWidthUsesNavigationRailAndWorkspaceTabOpensChartTerminalWithDockablePanels`. | **NOT TESTED** on device. |
| Research Mode works | `P22UiTest.nineDestinationsAndFourModesShareChartState`; `P22ControllerTest.fourModesShareOneChartStateAndNineDestinationsAreSelectable`. | **NOT TESTED** on device. |
| AI Command Center works | `P22UiTest.nineDestinationsAndFourModesShareChartState`; `P22UiTest.aiIntelligenceShowsHonestNotConfiguredStatusAndBoundedRoles`; `P22ScreenshotsTest.p22_ai_command_center_tablet` (render only). | **NOT TESTED** on device. |

### 4.2 Chart

| Required scenario | Automated evidence (JVM/Robolectric only) | Device status |
| --- | --- | --- |
| Rendering | `P22ScreenshotsTest.p22_focus_live_chart_phone`; `TerminalUiTest.focusAndWorkspaceModesShareStateAndLayoutsRenderPanes`; `P21ScreenshotsTest`. Roborazzi renders only. | **NOT TESTED** on device. |
| Pan | `TerminalControllerTest.multiChartLinksLayoutCrosshairAndViewportBehave` (controller math). `ChartPaneView.kt:252-254` uses `detectTransformGestures`; no real touch test. | **NOT TESTED** on device. |
| Zoom | `TerminalUiTest.layersChartTypesTableReplayZoomAndInspectorWork` (zoom buttons); `TerminalControllerTest.multiChartLinksLayoutCrosshairAndViewportBehave` (controller math). Pinch gesture not tested on device. | **NOT TESTED** on device. |
| Crosshair | `TerminalUiTest.layersChartTypesTableReplayZoomAndInspectorWork` (tap sets crosshair); `TerminalControllerTest.multiChartLinksLayoutCrosshairAndViewportBehave`. | **NOT TESTED** on device. |
| Timeframe changes | `TerminalUiTest.focusAndWorkspaceModesShareStateAndLayoutsRenderPanes`; `TerminalControllerTest.replayHidesFutureDataFromChartIndicatorsAndAnalysis`. | **NOT TESTED** on device. |
| Drawing tools | `TerminalUiTest.drawingToolbarPlacesSelectsEditsLocksAndDeletesDrawing`; `TerminalControllerTest.drawingsSelectMoveResizeLockUndoRedoPersistAndRespectSharedScope`. | **NOT TESTED** on device. |
| Overlay layers | `TerminalUiTest.layersChartTypesTableReplayZoomAndInspectorWork`; `TerminalUiTest.focusPanelsShowAiEvidenceOrderFlowIndicatorsAndStrategies` (AI layer toggle). | **NOT TESTED** on device. |
| Multi-chart layouts | `TerminalUiTest.focusAndWorkspaceModesShareStateAndLayoutsRenderPanes` (FOUR panes); `TerminalControllerTest.multiChartLinksLayoutCrosshairAndViewportBehave`. | **NOT TESTED** on device. |
| Chart state restoration | `TerminalControllerTest.focusAndWorkspaceModesShareOneChartStateAndRestoreAfterRestart`; `TerminalControllerTest.layerVisibilityOrderingPersistsInSession`; `P22ControllerTest.observationHypothesesAiRolesAndLearningPersistAcrossRestart`. JVM restart only, not Android process death. | **NOT TESTED** on device. |
| Template application | `TerminalUiTest.templateScreenAppliesEditsCreatesDuplicatesRenamesDeletesExportsImportsAndRestores`; `P22ControllerTest.templateIntelligenceKeepsDraftsIsolatedAndPreservesUserTemplates`. | **NOT TESTED** on device. |

### 4.3 AI

| Required scenario | Automated evidence (JVM/Robolectric only) | Device status |
| --- | --- | --- |
| Market observation | `P22UiTest.aiIntelligenceShowsHonestNotConfiguredStatusAndBoundedRoles`; `P22ControllerTest.observationHypothesesAiRolesAndLearningPersistAcrossRestart`. | **NOT TESTED** on device. |
| Hypothesis generation | `P22ControllerTest.observationHypothesesAiRolesAndLearningPersistAcrossRestart`; `P22ControllerTest.continuousLearningCycleCreatesImmutableCandidateAndNeverAutoPromotes`; `AiLearningTest.all_eleven_hypothesis_templates_have_complete_frozen_schema`. | **NOT TESTED** on device. |
| Scenario rendering | `TerminalUiTest.focusPanelsShowAiEvidenceOrderFlowIndicatorsAndStrategies` checks AI scenario nodes in the chart panel; `P22ScreenshotsTest.p22_ai_intelligence_phone`. | **NOT TESTED** on device. |
| Evidence and uncertainty | `P22ControllerTest.observationHypothesesAiRolesAndLearningPersistAcrossRestart` (observation evidence and invalidation); `P22UiTest.aiIntelligenceShowsHonestNotConfiguredStatusAndBoundedRoles`; `AiLearningTest.risk_engine_precedence_unknown_never_pass_and_blocks_unsafe_trades`. | **NOT TESTED** on device. |
| AI overlay control | `TerminalUiTest.focusPanelsShowAiEvidenceOrderFlowIndicatorsAndStrategies` toggles `ai_layer_KEY_LEVELS`; `TerminalControllerTest.layerVisibilityOrderingPersistsInSession`. | **NOT TESTED** on device. |
| Authorization and undo | `P22UiTest.strategyLabShowsHumanApprovalGuardAndRejectedCandidateDoesNotPromote`; `P22ControllerTest.continuousLearningCycleCreatesImmutableCandidateAndNeverAutoPromotes`; `P22HardeningControllerTest.orchestratorRunsFrozenHypothesisAndReportsActionErrors`; `TerminalUiTest.drawingToolbarPlacesSelectsEditsLocksAndDeletesDrawing` (drawing undo). Promotion confirmation gap is finding `DEV-05` below. | **NOT TESTED** on device. |

### 4.4 Research

| Required scenario | Automated evidence (JVM/Robolectric only) | Device status |
| --- | --- | --- |
| Backtest | `P22UiTest.backtestLabShowsReproducibleReportAndWalkForwardIsolation`; `P22ControllerTest.backtestLabWalkForwardAndExportAreReproducibleAndHonest`; `P22ScreenshotsTest.p22_backtest_lab_phone`. | **NOT TESTED** on device. |
| Replay | `TerminalUiTest.layersChartTypesTableReplayZoomAndInspectorWork`; `TerminalControllerTest.replayHidesFutureDataFromChartIndicatorsAndAnalysis`; `P22ControllerTest.replayPrefixIsUsedByResearchSeriesAndObserverNeverSeesFutureBars`. | **NOT TESTED** on device. |
| Walk-Forward | `P22UiTest.backtestLabShowsReproducibleReportAndWalkForwardIsolation`; `P22ControllerTest.backtestLabWalkForwardAndExportAreReproducibleAndHonest`; `P22ScreenshotsTest.p22_research_backtest_tablet`. | **NOT TESTED** on device. |
| Experiment persistence | `P22ControllerTest.observationHypothesesAiRolesAndLearningPersistAcrossRestart`; `AiLearningTest.experiment_records_are_append_only_hashed_and_persisted`. Latest Backtest Lab report and WFO view are in-memory only (see `DEV-04`). | **NOT TESTED** on device. |
| Failure and success analysis | `P22ControllerTest.continuousLearningCycleCreatesImmutableCandidateAndNeverAutoPromotes`; `AiLearningTest.failure_intelligence_classifies_losses_and_stays_honest_about_root_cause`; `AiLearningTest.success_intelligence_requires_oos_proof_and_never_treats_wins_as_edge`. | **NOT TESTED** on device. |

### 4.5 Paper Trading

| Required scenario | Automated evidence (JVM/Robolectric only) | Device status |
| --- | --- | --- |
| Session start and pause | `P22UiTest.paperTradingCanBePausedAndResumedByUser`; `P22ControllerTest.paperTradingIsSimulatedPausablePersistentAndRecordsLearning`. | **NOT TESTED** on device. |
| Entry and exit | `PaperTradingTest.decision_order_fill_target_exit_journal_and_audit_are_complete_and_simulated_only`; `PaperTradingTest.partial_exit_at_r_and_breakeven_protect_open_profit`; `PaperTradingTest.atr_trailing_stop_moves_and_protects_a_winner`. Engine-level JVM tests, not UI touch flow on device. | **NOT TESTED** on device. |
| Risk rejection | `PaperTradingTest.risk_engine_blocks_unsafe_paper_entries_and_unknown_is_never_pass`; `PaperHardeningTest.paper_cost_estimates_can_block_an_entry`; `P22UiTest.aiIntelligenceShowsHonestNotConfiguredStatusAndBoundedRoles` (honesty text only). | **NOT TESTED** on device. |
| Partial fill | `PaperTradingTest.partial_entry_fills_are_deterministic_and_complete_on_later_bars`; `PaperHardeningTest.partial_stop_exit_schedules_remainder_at_next_bar_open_and_matches_shared_kernel`; `PaperHardeningTest.partial_target_exit_schedules_remainder_at_next_bar_open_and_matches_shared_kernel`; `PaperHardeningTest.partial_fill_remainder_uses_bar_open_equity_not_future_bar_close`; `PaperHardeningTest.partial_fill_remainder_counts_existing_exposure`. | **NOT TESTED** on device. |
| Persistence | `P22ControllerTest.paperTradingIsSimulatedPausablePersistentAndRecordsLearning`; `P22HardeningControllerTest.paperSessionRestoresAcrossRestartAndReportsSymbolTimeframeMismatch`; `PaperTradingTest.paper_session_persists_restarts_resumes_and_handles_corrupt_or_newer_schema`. | **NOT TESTED** on device. |
| Restart recovery | Same three persistence tests above, plus `PaperHardeningTest.restore_rejects_semantically_corrupt_or_mismatched_snapshots`; `PaperHardeningTest.restart_preserves_pause_pending_cancel_and_never_duplicates_events`; `PaperHardeningTest.paper_risk_policy_version_is_recorded_and_restored`. | **NOT TESTED** on device. |
| Trade journal | `PaperTradingTest.decision_order_fill_target_exit_journal_and_audit_are_complete_and_simulated_only`; `P22ControllerTest.paperTradingIsSimulatedPausablePersistentAndRecordsLearning`; `P22ScreenshotsTest.p22_paper_trading_phone` (render only). | **NOT TESTED** on device. |

### 4.6 Template Studio

| Required scenario | Automated evidence (JVM/Robolectric only) | Device status |
| --- | --- | --- |
| Create | `TerminalUiTest.templateScreenAppliesEditsCreatesDuplicatesRenamesDeletesExportsImportsAndRestores`; `ChartTemplatesTest.crudDefaultsPersistenceAndRestoreDefaultsPreserveUserTemplates`. | **NOT TESTED** on device. |
| Edit | Same tests; `TemplateOsTest.built_ins_are_preserved_and_user_templates_get_version_history_undo_and_rollback`. | **NOT TESTED** on device. |
| Duplicate | Same tests; `TerminalUiTest.templateScreen...`. | **NOT TESTED** on device. |
| Import | `TerminalUiTest.templateScreen...`; `TemplateHardeningTest.imported_template_cannot_become_builtin_or_use_reserved_namespaces`; `TemplateHardeningTest.imported_builtin_looking_template_is_preserved_as_user_template_with_history`; `ChartTemplatesTest.exportImportValidationMigrationAndSessionStoreWork`. | **NOT TESTED** on device. |
| Export | `TerminalUiTest.templateScreen...`; `ChartTemplatesTest.exportImportValidationMigrationAndSessionStoreWork`; `TemplateOsTest.export_import_and_schema_migration_validate_input`. | **NOT TESTED** on device. |
| Restore | `TerminalUiTest.templateScreen...` (restore defaults); `P22ControllerTest.templateIntelligenceKeepsDraftsIsolatedAndPreservesUserTemplates`; `ChartTemplatesTest.crudDefaultsPersistenceAndRestoreDefaultsPreserveUserTemplates`. | **NOT TESTED** on device. |
| Compare | `P22ControllerTest.templateIntelligenceKeepsDraftsIsolatedAndPreservesUserTemplates` (evaluation and recommendation); `P22UiTest.templateStudioShowsLibraryAndIsolatedDraftsSection` (section exists); `TemplateOsTest.template_intelligence_evaluates_compares_recommends_and_keeps_execution_logic_unchanged`. | **NOT TESTED** on device. |
| Apply | `TerminalUiTest.templateScreen...`; `P22ControllerTest.templateIntelligence...`; `P22UiTest.templateStudioShowsLibraryAndIsolatedDraftsSection`. | **NOT TESTED** on device. |

### 4.7 Stability

| Required scenario | Available evidence | Device status |
| --- | --- | --- |
| Rotation | `AndroidManifest.xml` sets `configChanges="orientation|screenSize|screenLayout|smallestScreenSize|keyboardHidden|uiMode"`. Robolectric uses fixed phone/tablet qualifiers, not runtime rotation. | **NOT TESTED** on device. |
| Background and foreground | No lifecycle test exists. Persistence is immediate on controller actions; paper trading only advances on user step/run. | **NOT TESTED** on device. |
| Process recreation | Controller-level restart tests reload persisted JSON (`P22ControllerTest`, `P22HardeningControllerTest`, `TerminalControllerTest`). No Android process-death test exists. UI destination/mode and latest reports are lost (see `DEV-04`). | **NOT TESTED** on device. |
| Large datasets | No large-dataset test or device run exists. Tests use synthetic 240-bar series. | **NOT TESTED** on device. |
| Repeated navigation | `P22UiTest.nineDestinationsAndFourModesShareChartState` visits each destination once. No stress loop. | **NOT TESTED** on device. |
| Memory usage | No profiler, heap dump or memory measurement exists. | **NOT TESTED** on device. |
| UI responsiveness | No frame timing or input latency measurement exists. Static code shows main-thread work (`DEV-01`, `DEV-02`, `DEV-03`, `DEV-06`). | **NOT TESTED** on device. |

## 5. Code-level findings from the UI/controller audit

These are source-level defects or risks. They were not reproduced on a device. Line numbers refer to base commit `2f1f26e`.

### DEV-01 — Research and paper actions run synchronously on the UI thread (Medium)

- Exact files and lines:
  - `feature/autonomous/src/main/java/com/fot/feature/autonomous/QuantOsScreen.kt:52-60`
  - `feature/autonomous/src/main/java/com/fot/feature/autonomous/AutonomousController.kt:168-272` (`observe`, `runHypothesis`, `runResearchCycle`, `runBacktest`, `runWalkForward`, `runAiRoles`, `evaluateTemplates`, `generateDrafts`)
  - `feature/autonomous/src/main/java/com/fot/feature/autonomous/QuantScreens2.kt:292-305` (paper buttons use `runAction`)
- Reproduction: Open Quant OS. Tap `Run continuous learning cycle`, `Run Backtest Lab`, `Run Walk-Forward`, or `Run to end`. The click handler calls the controller method directly. The whole calculation runs before Compose can draw the `Working…` state.
- Root cause: `runAction` calls `action()` inline and sets `busy = true` then `false` in the same call. The comment at lines 53-54 says background execution is a known limitation.
- Impact: UI freezes during heavy research work. The `busy` indicator cannot render. On slower devices or larger inputs this can cause jank or an ANR. Duration was not measured (`NOT TESTED`).
- Proposed correction: Run actions in a coroutine using `Dispatchers.Default`; update `busy` and results on the main dispatcher. Keep the engine pure. Add a Compose test with a controlled dispatcher that asserts `busy` is shown and the UI remains responsive.
- Test proving correction: `QuantOsActionDispatchTest` (new) asserts the action runs off the main thread and `quant_busy` is visible before completion.

### DEV-02 — Paper trading writes a full snapshot JSON file on every bar on the UI thread (High, static)

- Exact files and lines:
  - `core/autonomous/src/main/kotlin/com/fot/core/autonomous/paper/PaperTradingEngine.kt:959-961` (`persist()` at end of every `stepNext()`)
  - `core/autonomous/src/main/kotlin/com/fot/core/autonomous/paper/PaperTradingEngine.kt:499-526` (`snapshot()` copies all lists)
  - `core/autonomous/src/main/kotlin/com/fot/core/autonomous/paper/PaperTradingEngine.kt:1544-1546` (`onSnapshot?.invoke(snapshot())`)
  - `feature/autonomous/src/main/java/com/fot/feature/autonomous/AutonomousController.kt:419,481` (`onSnapshot = { snapshot -> paperStore.save(snapshot) }`)
  - `core/autonomous/src/main/kotlin/com/fot/core/autonomous/storage/JsonFileStore.kt:41-57` (synchronous encode, write and rename)
  - `feature/autonomous/src/main/java/com/fot/feature/autonomous/AutonomousController.kt:444-447` (`paperRunToEnd()` calls `runToEnd(maxBars = 2_000)`)
- Reproduction: Start a simulated paper session. Tap `Run to end`. Each processed bar calls `persist()`. `persist()` copies all decisions, orders, fills, closed trades, journal, audit and equity rows, encodes the full JSON and writes it to disk synchronously. Up to 2,000 bars produce up to 2,000 full-file writes from the click handler on the UI thread.
- Root cause: Persistence callback is synchronous inside the engine step, and the controller runs the loop on the main thread.
- Impact: Long UI freeze, high disk I/O and growing work per bar (list copies and JSON size grow with session length). Risk of ANR on device. Runtime was not measured (`NOT TESTED`).
- Proposed correction: Decouple persistence from each bar. Save on pause, explicit save, page exit, or a throttle/checkpoint (for example every N bars and at run end) on an I/O dispatcher. Add a bounded/checkpointed snapshot test and a timing check.
- Test proving correction: New `PaperPersistenceDecouplingTest` asserts one save per explicit checkpoint/run end (not per bar) and that saving does not run on the main thread.

### DEV-03 — App startup loads persisted stores and session files synchronously in composition (Low)

- Exact files and lines:
  - `app/src/main/java/com/fot/app/FotApp.kt:116-127` (`remember { TerminalController(...) }` and `remember { AutonomousController(...) }`)
  - `feature/workspace/src/main/java/com/fot/feature/workspace/terminal/TerminalController.kt:99-107` (template repository, session store, drawing store are constructed; session is loaded before first frame)
  - `feature/autonomous/src/main/java/com/fot/feature/autonomous/AutonomousController.kt:75-81` (experiment, learning, version, template OS and paper stores load JSON in constructors)
  - `core/autonomous/src/main/kotlin/com/fot/core/autonomous/storage/JsonFileStore.kt:25-39` (whole file is read and decoded synchronously)
  - `app/src/main/java/com/fot/app/FotApplication.kt:19-24` (`container.bootstrap()` runs in `Application.onCreate`; Keystore identity load is synchronous)
- Reproduction: Fill persisted JSON stores with many records. Cold-start the app. Store load and JSON decode happen on the main thread before the chart draws.
- Root cause: Constructors perform blocking file I/O; controllers are created inside `remember` during composition.
- Impact: Slower cold start and possible startup jank on large stores. Not measured on device (`NOT TESTED`).
- Proposed correction: Move controller creation and store loading to a ViewModel/background initializer with a loading state, or lazy-load stores off the main thread.
- Test proving correction: Startup test with a large fixture asserting the first frame renders before stores finish loading.

### DEV-04 — Quant OS UI state and latest research views are lost on process recreation (Medium)

- Exact files and lines:
  - `feature/autonomous/src/main/java/com/fot/feature/autonomous/AutonomousController.kt:95-108` (`destination`, `mode`, `selectedTemplateId`, `latestBacktest`, `latestComparison`, `latestWalkForward`, `latestExport` are plain in-memory state)
  - `app/src/main/java/com/fot/app/FotApp.kt:116-127` (controllers are held by `remember`, not a `ViewModel` or saveable state holder)
  - `app/src/main/java/com/fot/app/MainActivity.kt:19-32` (recreates `FotApp`; `rememberNavController` is internal to `FotApp`)
- Reproduction: Open Quant OS, select Backtest Lab, run a backtest and observation, then kill and recreate the app process. Persisted experiments, learning records, hypotheses, strategy versions, templates and paper session reload. The Quant OS destination resets to Live Chart, mode resets to Workspace, and latest observation/backtest/WFO/export views are empty.
- Root cause: Only stores are persisted. UI navigation/mode and derived report views are not saved in `SavedStateHandle` or on disk.
- Impact: User loses screen context and latest report view after Android process death or configuration recreation that destroys the activity. Persisted underlying data is safe.
- Proposed correction: Hold controllers in a `ViewModel`, save destination/mode/selected template in `SavedStateHandle`, and reload or persist the latest report/observation reference if the UX requires it.
- Test proving correction: `AutonomousControllerRecreationTest` (new) simulates saved-state restore and asserts destination/mode/report view survive while persisted stores stay intact.

### DEV-05 — Promotion confirmation phrase is supplied by code, not by the user (Medium)

- Exact files and lines:
  - `feature/autonomous/src/main/java/com/fot/feature/autonomous/AutonomousController.kt:385-386` (`promoteApprovedVersion(versionId, StrategyVersionStore.PROMOTE_CONFIRMATION, nowMs())`)
  - `feature/autonomous/src/main/java/com/fot/feature/autonomous/QuantScreens.kt:690-691` (single button calls `controller.approveOrPromote(v.versionId)`)
  - `feature/autonomous/src/main/java/com/fot/feature/autonomous/AutonomousController.kt:370-378` (approval uses hardcoded `approverId = "local-user"` and reference text)
- Reproduction: Reach `PAPER_FORWARD_TESTED`, tap `Record human approval`, then tap `Promote approved version`. The app passes the exact confirmation phrase constant itself. The user never types or confirms the phrase.
- Root cause: The safety phrase check exists in the core store, but the UI wrapper hardcodes the phrase for a single tap.
- Impact: The "exact confirmation phrase" control does not protect against an accidental tap. A user can promote in two taps. Strategy promotion is simulated/research only and cannot place real orders, but the approval gate is weaker than documented.
- Proposed correction: Add a confirmation dialog with a text field. Require the user to type `PROMOTE_APPROVED_VERSION`; pass that entered text to `promoteApprovedVersion`. Show a clear error on mismatch. Consider a real local approver label instead of the fixed `local-user` if the product requires audit identity.
- Test proving correction: Compose test `StrategyPromotionConfirmationTest` (new) asserts the promote button does not promote until the exact phrase is entered; wrong phrase stays in `HUMAN_APPROVAL`.

### DEV-06 — Paper screen recomputes summary and copies full lists repeatedly per recomposition (Low)

- Exact files and lines:
  - `feature/autonomous/src/main/java/com/fot/feature/autonomous/QuantScreens2.kt:319-335` (`summary()` and `snapshot()`)
  - `feature/autonomous/src/main/java/com/fot/feature/autonomous/QuantScreens2.kt:365-366,402-403,419-420,434-435` (`decisionsSnapshot`, `closedTradesSnapshot`, `journalSnapshot`, `auditSnapshot` each called twice)
  - `feature/autonomous/src/main/java/com/fot/feature/autonomous/QuantScreens2.kt:513-517` (History and Reports repeats `summary()` and `journalSnapshot()`)
  - `core/autonomous/src/main/kotlin/com/fot/core/autonomous/paper/PaperTradingEngine.kt:1548-1593` (`summary()` scans closed trades; snapshot functions copy entire lists)
- Reproduction: Run a long paper session, then open Paper Trading or History & Reports. Each recomposition copies all engine lists at least once and calls them again for counts.
- Root cause: UI reads live mutable engine state directly and calls snapshot/count helpers multiple times instead of holding one immutable UI snapshot.
- Impact: Extra CPU and allocation on the UI thread. With 2,000 bars and many events this adds jank to an already heavy screen. Not measured (`NOT TESTED`).
- Proposed correction: Build one immutable UI state object once per controller revision and pass it to the composable. Use its list sizes and slices.
- Test proving correction: Snapshot-composition test asserts one engine snapshot call per recomposition.

### DEV-07 — Paper reset is a one-tap destructive action with no confirmation (Low)

- Exact files and lines:
  - `feature/autonomous/src/main/java/com/fot/feature/autonomous/QuantScreens2.kt:304` (`quant_paper_reset` button calls `controller.paperReset()`)
  - `feature/autonomous/src/main/java/com/fot/feature/autonomous/AutonomousController.kt:476-487` (clears and overwrites paper session)
- Reproduction: On Paper Trading, tap `Reset session`. The existing simulated paper session is cleared at once.
- Root cause: Destructive action has no confirmation step. The button uses `DESTRUCTIVE` style but no dialog.
- Impact: Accidental loss of simulated paper session history. This is not real-money data, but the session history is user-visible research evidence.
- Proposed correction: Add a confirmation dialog before calling `paperReset()`. Add a Compose test that cancels and confirms.
- Test proving correction: `PaperResetConfirmationTest` (new) asserts cancel keeps the session and confirm resets it.

## 6. What remains required to complete Phase G

To move device validation from **NOT TESTED** to verified, a future run must provide:

1. An installed and booted emulator image or physical device visible in `adb devices -l`.
2. The built debug APK `app/build/outputs/apk/debug/app-debug.apk` and its SHA-256.
3. Device facts: model, Android version/API level, screen size/density, build variant.
4. Scripted or manual execution of every scenario in section 4, with real screenshots and logcat for any crash.
5. Rotation, background/foreground, process death, large-data and repeated-navigation runs.
6. Frame timing, memory and responsiveness measurements (Perfetto, `dumpsys meminfo`, frame stats, or equivalent). Until then, no performance claim is verified.

Do not mark any section 4 device status as verified until a real device or emulator run produces evidence.

## 7. P2.2.2 closure status (Phase J)

- No device/emulator became available. All section 4 scenario rows remain **NOT TESTED — BLOCKED**.
- Re-checked environment: `adb devices -l` returned an empty list; SDK contains `build-tools`, `cmdline-tools`, `licenses`, `platform-tools`, `platforms`; `NO_SYSTEM_IMAGES`; `NO_EMULATOR_BINARY`; `NO_AVD_DIR`.
- Built debug APK: `app/build/outputs/apk/debug/app-debug.apk`, size 25,007,519 bytes, SHA-256 `1c42e6b5a6517589692ca34fd0b5c56e39c8458ea1384b332cd577a5d93da11f`.
- `DEV-01` main-thread Quant OS actions: **FIXED** for Quant OS action buttons via coroutine/background dispatcher; residual legacy live-chart panel synchronous actions remain an accepted Medium limitation.
- `DEV-02` per-bar full JSON snapshot write: **ACCEPTED LIMITATION** (Quant OS actions off-main, but per-bar write size/cost remains; device timing NOT TESTED).
- `DEV-03`..`DEV-07`: remain **ACCEPTED LIMITATIONS** as listed in section 5 and `09_FIXES_AND_REGRESSIONS.md`.
- Roborazzi screenshots were re-recorded successfully in JVM/Robolectric only. They are not real-device screenshots and do not change any device status.

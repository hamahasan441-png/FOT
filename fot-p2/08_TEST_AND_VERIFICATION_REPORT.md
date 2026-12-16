# Phase 2 — Test and Verification Report

All results below were executed locally on 2026-12-16 (UTC) in the cloud workspace. Numbers come from the actual Gradle test-result XML files in each module’s `build/test-results/` folder. Nothing was fabricated; items that could not run are marked **NOT TESTED** with the reason.

## 1. Environment

| Item | Value |
|---|---|
| Host | Linux x86_64 cloud container (initial work: 2 vCPU / 3,910 MiB RAM, no swap; the runner restarted mid-verification and the final test/build runs executed with 4 vCPU / 7,936 MiB RAM) |
| JDK | Temurin 21.0.13.1+2 LTS (`/tmp/tools/jdk21`); Java 17 bytecode target |
| Gradle | 8.14.9 wrapper (`./gradlew`) |
| Android SDK | `platforms;android-36`, `build-tools;36.0.0` and `35.0.0`, `platform-tools`; **no `emulator` package, no system image, no AVD, no connected device** |
| Robolectric / Roborazzi | 4.16.1 / 1.82.0 (SDK 36, `@GraphicsMode(NATIVE)`) |
| Device / emulator testing | **NOT TESTED** — no emulator or physical device available; no instrumented (`androidTest`) tests were executed |

## 2. Commands and results

| # | Command | Result | Output summary |
|---|---|---|---|
| 1 | `./gradlew testDebugUnitTest --console=plain` | **PASS** (EXIT=0, 1m 4s) | **137 tests, 0 failures** across 11 modules/classes sets (details §3) |
| 2 | `./gradlew :app:assembleDebug :spike:chartbench:assembleDebug --console=plain` | **PASS** (EXIT=0) | `app/build/outputs/apk/debug/app-debug.apk`; `spike/chartbench/build/outputs/apk/debug/chartbench-debug.apk` |
| 3 | `./gradlew :app:recordRoborazziDebug --tests '*ScreenshotsTest*' --console=plain` | **PASS** (EXIT=0) | 46 rendered PNGs: 29 phone, 14 tablet, 3 design boards (copied to `fot-p2/visual/`) |
| 4 | `./gradlew :app:lintDebug --console=plain` | **PASS** (EXIT=0) | 0 errors, 29 warnings (28 newer-version advisories, 1 RedundantLabel); after fixing `RemoveWorkManagerInitializer` via on-demand WorkManager manifest declaration |
| 5 | `python3 tools/phase2/scan_phase2.py` | **PASS** (6/6 checks) | secret scan, TLS/endpoints, no-live-broker deps, 20/20 D13 UNDECIDED, manifest/backup/network, spike offline |
| 6 | `python3 tools/phase2/verify_artifacts.py` | **PASS** | Checks 25 phone screenshots + 12 tablet screen IDs (14 PNGs), boards, brand icons, docs, CI workflow, spike asset |
| 7 | `python3 fot-p1/tools/validate_p1.py` | **PASS** | P1 canonical documents intact and consistent |
| 8 | `git diff main --stat -- fot-p1` | **PASS** (empty) | P1 files unmodified on the Phase 2 branch |
| 9 | `:app:testDebugUnitTest` focused iterations | FAIL → PASS | UI/navigation/state tests were iterated with real failures fixed (see §4); final full run above is all-green |
| 10 | Emulator/device benchmark (`spike/chartbench` autorun) | **NOT TESTED** | No emulator/system image/device; see `07_CHART_RENDERER_SPIKE_REPORT.md` and `benchmarks/README.md` |
| 11 | On-device Keystore / WorkManager / backup-restore / TalkBack | **NOT TESTED** | No emulator/device |

## 3. Test inventory and counts (final full run)

| Module | Test classes | Tests | Failures | Notes |
|---|---|---:|---:|---|
| `:core:common` | `LogRedactorTest` (4), `StructuredLoggerTest` (4) | 8 | 0 | Redaction and structured diagnostics |
| `:core:charts` | `ChartMathTest` | 6 | 0 | Synthetic candles, scales, renderer-neutral helpers |
| `:core:designsystem` | `ThemeTokensTest` | 6 | 0 | WCAG AA contrast pairs for both themes, token sanity |
| `:core:network` | `FotApiClientTest` | 14 | 0 | TLS MockWebServer (held certificate), cleartext blocked before socket, timeout mapping, envelope errors, safe GET retry, POST non-retry, log/DTO redaction, endpoint placeholder |
| `:core:security` | `SecurityFoundationTest` | 17 | 0 | Identity provision/reuse/fail-closed/reset, proof signing/verification, LOCAL_MOCK register/refresh-rotation/revoke/idempotency, NotConfigured adapter, AES-GCM/AAD credential cipher tamper detection, wire redaction (pure-JVM fake providers) |
| `:core:database` | `DatabaseMigrationTest` (3), `OutboxRepositoryTest` (11), `OutboxProcessorTest` (6), `PreferencesRepositoryTest` (5) | 25 | 0 | Room v1→v2 migration + fresh install, outbox idempotency/lease/backoff/cancel/policy blocks/forbidden operations, DataStore defaults/whitelists/rejection |
| `:app` | `ManifestAndConfigTest` (6), `AccessibilityAndStatesTest` (4), `NavigationAndShellTest` (4), `TabletShellTest` (1), `PhoneScreenshotsTest` (29), `TabletScreenshotsTest` (14), `BrandAndStatesScreenshotsTest` (3) | 61 | 0 | Manifest/backup/network/TLS/secret checks; state coverage; workspace smoke + non-executable plan; risk table toggle; Settings no-login/identity/high-contrast semantics; shell navigation + 25-row More catalogue; tablet rail + 3-pane workspace; 46 rendered screenshots |
| `:feature:*` (7 modules) | — | 0 | 0 | UI-only composables covered by `:app` screenshot/UI tests |
| `:spike:chartbench` | — | 0 | 0 | Benchmark harness compiles; runtime NOT TESTED |
| **Total** | | **137** | **0** | Core JVM/Robolectric unit tests: 76; app tests: 61 |

`fot-p2/verify_artifacts.py` confirms 29 phone PNGs (25 canonical + Plan tab + More + shell + high-contrast Settings), 14 tablet PNGs (shell, 10 high-fidelity screens including Workspace Intelligence + Plan tabs, plus SCR-08 Strategy Intelligence, SCR-22 Decision Replay and SCR-24 Settings), 3 design boards and 2 brand icon masters.

## 4. Failures found and fixed during verification (root causes)

| Failure | Root cause | Fix |
|---|---|---|
| Compile error `Unresolved reference 'GraphicsMode'` in screenshot tests | Imported from Roborazzi package instead of `org.robolectric.annotation` | Corrected import; screenshot tests compiled and passed |
| `scr02_workspace` / `scr02_workspace_plan_tab` / `scr03_chart` failed with “Horizontally scrollable component was measured with an infinity maximum width constraints” | `FotTimeframeSelector` already scrolls horizontally; Workspace phone header and Chart phone toolbar wrapped it in an outer `horizontalScroll` | Removed nested scroll containers; selector is given bounded width directly |
| Workspace phone tabs sat at the bottom and Plan tab content was invisible | `FotSegmentedTabs` tab item used `heightIn(min=48dp)` with an inner `Spacer(weight(1f))` in a bounded-height parent column, so the tab item expanded to fill available height and pushed the content column to zero height | Tab items now use fixed `height(48.dp)`; Stacked Workspace and right-panel tabs render correct content (verified in regenerated PNGs) |
| Settings key/value rows wrapped labels one character per line (`R e g i s t r a t i o n`) | `FotKeyValueRow` gave the label `weight(1f)` while the value was unweighted; long values consumed almost all width | Label `weight(0.42f)`, value `weight(0.58f)` + `TextAlign.End`; regenerated screenshots confirm |
| Signal Center card read “published Not published” | Template always prefixed “published” even when fixture label was “Not published” | Conditional phrasing for unpublished/unset signals |
| Workspace phone timeframe row clipped the `1H` chip; Chart phone action row clipped “Open in Worksp…” and Settings header subtitle truncated | Compact header layout and crowded single-row actions | Instrument row separated from full-width timeframe row; “Open in Workspace” moved to its own row; Settings subtitle shortened |
| `AccessibilityAndStatesTest`: multiple nodes matched `DEMO`, `state_loading`; missing `state_offline` tag | Ambiguous test selectors; offline/stale branches of `FotStateHost` lacked tags | Tests assert at least one match; added `state_offline` / `state_stale` test tags to `FotStateHost` degraded branches |
| `NavigationAndShellTest`: More catalogue scroll ambiguity; returning to More restored previous nested detail stack | Multiple scrollables after back-stack retention; `navigateTop(MORE)` used `saveState/restoreState` with paths pushed on top of More | Added `more_list` tag to the More scroll container; `navigateTop` special-cases More to pop to a fresh More hub (`launchSingleTop`, no restore of nested details) |
| `AccessibilityAndStatesTest` settings: `instrument_option_XAUUSD` not found after opening selector | Material3 `DropdownMenu` popup semantics not exposed under Robolectric (confirmed with standalone selector test: popup root exists but option nodes/text are absent); this is an environment/test-harness limitation, not an app failure | Test asserts selector exists with correct content description/role and tests appearance callback; instrument dropdown option click is listed as **NOT TESTED** in §6 |
| Vico 3.4.0 build failure | AAR metadata requires compileSdk 37; baseline is 36/AGP 8.13.2 | Spike uses Vico 3.2.3 (latest compileSdk-36-compatible); documented in decision impact record and spike report |

## 5. Static checks, lint and guard scan

- `tools/phase2/scan_phase2.py` — **PASS 6/6**: secret scan (no key/token/private-key patterns in production sources, resources, workflows); TLS/endpoints (no cleartext URLs; only `https://backend.not-configured.invalid/` placeholder in code, XML namespaces excluded); no-live-broker-dependencies; 20/20 D13 decisions still UNDECIDED in P1 register; manifest INTERNET-only + cleartext off + all backup/cloud-backup/device-transfer domains excluded + TLS-only system trust anchors; spike manifest requests no permissions.
- `ManifestAndConfigTest` (6 tests) duplicates key manifest/backup/network/secret assertions at test level and passed in the full run.
- `fot-p1/tools/validate_p1.py` — **PASS**; `fot-p1/` untouched (`git diff main -- fot-p1` empty).
- Android lint (`:app:lintDebug`): **PASS** — 0 errors, 29 warnings (16 `NewerVersionAvailable`, 10 `GradleDependency`, 2 `AndroidGradlePluginVersion` for pinned versions, 1 `RedundantLabel`). The initial lint run failed with one `RemoveWorkManagerInitializer` error; fixed by declaring on-demand WorkManager initialization in the manifest (`tools:node="remove"` on the default initializer). CI runs `:app:lintDebug` and uploads `lint-results-debug.html`.
- Text/document checks: `verify_artifacts.py` validates presence of 25 phone screenshots, 12 tablet screen IDs across 14 PNGs (high-fidelity + critical screens), 3 boards, 2 brand masters, required documents, CI workflow and bundled Lightweight Charts asset.

## 6. Known limitations and NOT TESTED items

1. **No emulator/device runs.** Nothing was verified on a real Android runtime. Specifically NOT TESTED: APK install/launch, hardware-backed Android Keystore key generation/signing, `FileInstallIdentityStateStore` on device, WorkManager periodic execution, backup/restore exclusion enforcement (`bmgr`), real WebView rendering of Lightweight Charts, system font scaling, TalkBack traversal, foldable/hinge layouts, and GPU frame performance.
2. **Chart benchmark metrics NOT TESTED.** The spike harness compiles and is wired but no numbers exist (see `07_CHART_RENDERER_SPIKE_REPORT.md`, `benchmarks/README.md`).
3. **Instrument selector dropdown click NOT TESTED in UI tests.** Selector semantics/role/content description are verified; Material3 `DropdownMenu` popup items are not discoverable in Robolectric in this setup. Manual/device test needed to confirm selecting an instrument from the dropdown.
4. **Robolectric screenshots are deterministic JVM renders** (native graphics), not device screenshots: no status/navigation bars, system font scaling, or hardware rendering. They do represent the real Compose composables and layouts.
5. **Instrumented tests:** no `androidTest` sources were added in Phase 2 because no device/emulator was available; dependency entries for AndroidX Test/Espresso exist in the version catalog only.
6. **WorkManager/outbox** behaviour is tested via repositories/processor and Robolectric-backed DB/preferences; actual JobScheduler/WorkManager scheduling was not observed on a device.
7. **Local JVM memory constraints** required conservative Gradle settings (`org.gradle.jvmargs=-Xmx1536m`, in-process Kotlin compilation, `--max-workers=1` during early runs); this does not affect CI (standard GitHub-hosted runner).

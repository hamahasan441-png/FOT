# Phase 2 — Decision Impact Records

**Governance:** All 20 decisions D13-01 … D13-20 remain **UNDECIDED** in `fot-p1/registers/decision_register.json` (verified mechanically: `tools/phase2/scan_phase2.py` → PASS 20/20 UNDECIDED). No recommendation in P1 or in this folder is an approval. The owner must record any decision using the D13 §13.1.3 template.

Each record below states: what Phase 2 implemented **without** deciding, what is disabled/mocked/NOT_CONFIGURED, and what the owner still has to decide.

---

## DIR-01 — D13-05 Chart renderer (UNDECIDED)

| Field | Value |
|---|---|
| Decision status | **UNDECIDED** (unchanged) |
| Gates | Phase 2 spike, Phase 4 chart |
| Phase 2 action | Implemented renderer-neutral data/overlay contracts (`:core:charts`, `:core:model`) and a Canvas candlestick preview inside the FOT design system. Built a separate, non-shipped spike app `:spike:chartbench` comparing Vico 3.2.3, MPAndroidChart v3.1.0 and TradingView Lightweight Charts 5.4.0 (offline asset WebView) on the same synthetic dataset. |
| Enabled | Synthetic OHLC preview, entry/SL/TP overlay levels, table alternative, overlay-manager toggles (fixture levels), accessibility summary. |
| Disabled / neutral | Drawing tools, multi-pane indicators, signal/order overlay layers, drawing persistence, chart renderer selection. Every chart surface is labelled “Renderer UNDECIDED (D13-05) · preview only”. |
| Evidence | `07_CHART_RENDERER_SPIKE_REPORT.md`, `fot-p2/visual/screens/phone/scr03_chart.png`, `tablet_scr03_chart.png`, `spike/chartbench/**`. |
| Not verified | On-device latency/memory/CPU/pan-zoom benchmarks = **NOT TESTED** (no emulator/device). SciChart = **NOT TESTED** (commercial, not purchased). Vico 3.4.0 was rejected at build time because it requires compileSdk 37, above the verified baseline; 3.2.3 is the latest compatible release. |
| Owner decision needed | Renderer choice after benchmark review; whether WebView is acceptable; budget for commercial renderer. |
| Phase 4 impact | Phase 4 chart implementation must wait for this decision; the spike harness is ready to re-run when an emulator/device is available. |

## DIR-02 — D13-08 Backend responsibilities and hosting (UNDECIDED)

| Field | Value |
|---|---|
| Decision status | **UNDECIDED** (unchanged) |
| Gates | Phase 2+, all backend phases |
| Phase 2 action | Implemented typed Retrofit/OkHttp API client, error envelope, TLS-only transport, safe-GET retry policy, and a `RegistrationContract` abstraction. Backend health = `NOT_CONFIGURED`. API base URL is the reserved placeholder `https://backend.not-configured.invalid/`; **zero network requests are made** (the client is lazily constructed and never invoked at runtime). |
| Enabled | Registration adapter `LocalMockRegistrationAdapter` (in-memory, labelled `LOCAL_MOCK`), `NotConfiguredRegistrationAdapter` (fails closed with `NOT_CONFIGURED`), outbox handler for registration through the adapter port. |
| Disabled / mocked | Real backend calls, attestation (Play Integrity / key attestation) verification, refresh/revocation against a server, sync, remote AI, remote notifications. Settings and Dashboard show “Backend not configured / NOT_CONFIGURED”. |
| Evidence | `core/network/**` (14 tests), `core/security/**` (17 tests), `05_INSTALL_IDENTITY_AND_REGISTRATION_CONTRACT.md`, `app/src/main/AndroidManifest.xml` (INTERNET permission only, used by the future client). |
| Owner decision needed | Hosting provider/region/budget, single-user vs multi-user, whether attestation is required. |
| Phase 3+ impact | Real registration, sync, licensed data and AI routing stay blocked until D13-08 (and related decisions) are approved. |

## DIR-03 — D13-09 Cloud synchronization scope (UNDECIDED)

| Field | Value |
|---|---|
| Decision status | **UNDECIDED** (unchanged) |
| Gates | Phase 2 identity/sync, Phase 13 |
| Phase 2 action | Local-first only. Room and DataStore hold local state; all app data domains are excluded from Android cloud backup, device transfer and legacy backup. Installation key is non-exportable in Android Keystore; identity metadata file lives in `noBackupFilesDir`. Backup & Audit screen explicitly shows “Cloud backup DISABLED (all app data excluded)”. |
| Enabled | Local synthetic data, local preferences, manual local outbox state machine (`REGISTER_INSTALLATION`, `REFRESH_REGISTRATION`, `SYNC_NON_SECRET_PREFERENCE`). |
| Disabled | Any cloud sync, encrypted export/import, multi-device pairing, backup/restore UI actions. `Data Backup and Audit Center` explains the posture and lists what is never backed up. |
| Evidence | `app/src/main/res/xml/backup_rules.xml`, `data_extraction_rules.xml`, `ManifestAndConfigTest` (6 tests), `scan_phase2.py` backup-exclusion check, `scr25_data_backup_audit.png`. |
| Owner decision needed | Whether backup/sync is required for first release, recovery UX, whether optional sign-in may ever exist. |

## DIR-04 — D13-13 Phone/tablet layout priorities (UNDECIDED)

| Field | Value |
|---|---|
| Decision status | **UNDECIDED** (unchanged) |
| Gates | Phases 2/4, UI scope |
| Phase 2 action | Implemented responsive foundations without locking a priority: window-width layout classes (`COMPACT_PHONE < 600dp`, medium, `EXPANDED_TABLET >= 1024dp`), bottom bar on compact, 72dp navigation rail on medium/expanded, stacked single-column phone workspace, three-pane expanded workspace (Market Watch 236dp + chart + right panel 360dp + bottom workspace tabs), and a Settings layout override (`AUTO` / `COMPACT` / `EXPANDED`) for review. |
| Enabled | Both phone and tablet/foldable layouts; `AUTO` follows the current window size. |
| Not locked | No device priority is declared as product policy; multi-pane on large screens is a layout behavior, not an approval of “both phone and tablet in first release”. |
| Evidence | 29 phone PNGs (412×915dp xhdpi), 14 tablet PNGs (1280×800dp mdpi), `NavigationAndShellTest` + `TabletShellTest` (5 tests). |
| Owner decision needed | Target device mix, minimum supported widths, whether tablet support is required for first public release. |
| Not verified | Foldable posture/hinge and real multi-window resizing = **NOT TESTED** on device (width-class logic only; no foldable emulator available). |

---

## Baseline, toolkit, identity and signing assumptions (verified for compatibility, owner confirmation still needed)

| Assumption | Phase 2 position | Verification / evidence | Status |
|---|---|---|---|
| Android baseline | minSdk 24, compileSdk/targetSdk 36, Java 17 bytecode, JDK 21 build toolchain | `:app:assembleDebug` succeeds; AAR metadata check rejected Vico 3.4.0 (requires compileSdk 37), proving the boundary is enforced | IMPLEMENTED baseline; **NOT owner-approved** (P1 PLT-012 is a recommendation) |
| Toolkit versions | AGP 8.13.2, Gradle 8.14.9, Kotlin 2.2.21, KSP 2.2.21-2.0.5, Compose BOM 2025.12.01, Room 2.8.5, DataStore 1.2.1, WorkManager 2.11.2, Navigation 2.9.6, OkHttp 4.12.0, Retrofit 2.12.0, kotlinx-serialization 1.9.0, coroutines 1.10.2, Robolectric 4.16.1, Roborazzi 1.82.0 | Build + tests pass with these versions; no version copied from P1 recommendation without checking compatibility | IMPLEMENTED; owner confirmation at Phase 2 exit pending |
| Dependency injection | Manual DI via `AppContainer` / `DefaultAppContainer` (no Hilt/Koin) | `app/src/main/java/com/fot/app/AppContainer.kt`; no DI library added | IMPLEMENTED architectural choice, reviewable in ADR-P2-01 |
| Install identity design | No conventional login. Android Keystore EC P-256 signing key (`fot.install.identity.v1`) + AES-256-GCM provider for future credential vault; identity metadata in `noBackupFilesDir/install/identity.json`; registration through `IdentityRegistrationPort` with `LOCAL_MOCK` adapter | `core/security/**` 17 JVM tests with pure-JVM fake providers; Android Keystore providers compile and class-load but are **NOT TESTED on device/emulator** | DESIGN + JVM FOUNDATION; device verification pending |
| Play signing / deployment | No release signing config, no Play Publisher plugin, no upload keys, debug builds only. Play App Signing, Play Console declarations (data safety, permissions), release track and rollback plan are not configured | `app/build.gradle.kts` contains no signing config or secrets; backing up/restore posture documented in app assets | **NOT CONFIGURED** — owner must set up before any Play deployment |
| Backend endpoint | Reserved placeholder `https://backend.not-configured.invalid/`; no real hostname or secret in source/APK | `core/network/.../ApiConfig.kt`, `core/common/.../FotLabels.kt`, `scan_phase2.py` endpoint check | **NOT_CONFIGURED** (blocked by D13-08) |
| Other D13 decisions touched by UI | D13-06/07 AI routing → NOT_CONFIGURED; D13-10/11 indicators/advanced charts → disabled; D13-12 alerts → NOT_CONFIGURED; D13-03/04/17 feeds/instruments → synthetic fixtures only (EURUSD, XAUUSD, NAS100, BTCUSD); D13-18 retention → local cache only; D13-19/20 virtual account/execution → synthetic fixtures only, review disabled | Screens show NOT_CONFIGURED / UNDECIDED badges and disabled controls; no live execution code exists | All remain **UNDECIDED** |

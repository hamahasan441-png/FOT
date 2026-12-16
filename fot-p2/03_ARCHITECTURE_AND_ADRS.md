# Phase 2 — Android Architecture and ADRs

## 1. Module map (17 Gradle modules)

| Module | Type | Responsibility |
|---|---|---|
| `:app` | Android application | `FotApplication`, `MainActivity`, `AppContainer` (manual DI), `FotApp` shell + `NavHost` (26 routes: 25 canonical screens + `more`), `FotAppViewModel`, manifest/resources/icons/backup rules, app-level tests |
| `:core:common` | Kotlin JVM | `FotResult`/`FotError`, dispatchers, `FotClock`, `LogRedactor`, `Secret`, `FotLabels`, structured diagnostics (`StructuredLogger`, `DiagnosticsSink`, `CrashReporter`, `ServiceState`, `ServiceHealth`, `NetworkHealthState`, `DiagnosticsSnapshot`) |
| `:core:model` | Kotlin JVM | Typed domain models: instruments, quotes, candles, signals, evidence, strategies, risk, plans, virtual orders/positions, `FotDataState`, `FotScreen` catalogue (25 screens, groups, routes, fidelity) |
| `:core:charts` | Kotlin JVM | Renderer-neutral chart math and contracts: `ChartSeries`, `ChartOverlay`, `SyntheticCandles.generate`, indicator/scale helpers |
| `:core:fixtures` | Kotlin JVM | Deterministic synthetic fixtures (`SyntheticFixtures`) for all screens and states, fixed clock 2026-12-15T00:00Z, “as of” labels |
| `:core:designsystem` | Android library (Compose) | FOT tokens/themes (`OBSIDIAN_DARK`, `HIGH_CONTRAST`), typography, spacing, radii, colours, and reusable components (buttons, cards, inputs/selectors, tabs/navigation, badges, market-watch rows, intelligence cards, evidence/invalidation panels, risk panels, order/position components, dialogs/sheets, state hosts, empty/loading/error/offline/stale/unavailable states, Canvas chart preview) |
| `:core:database` | Android library (Room + DataStore + WorkManager) | Room DB v2 (`plans`, `watchlist`, `outbox`, `audit_events`, `cache_meta`), exported schema + `MIGRATION_1_2`, repository contracts, idempotent outbox + `OutboxWorker` (WorkManager, CONNECTED constraint, unique periodic work), DataStore preferences repository with whitelists |
| `:core:network` | Kotlin JVM (OkHttp/Retrofit/serialization) | `ApiConfig` placeholder, TLS-only HTTP client factory, safe request logging, Retrofit API (`health`, `installations/register|refresh|revoke`), standard error envelope + mapper, safe-GET retry (`MAX_SAFE_GET_ATTEMPTS=2`), `FotApiClient` |
| `:core:security` | Android library | Keystore key providers (EC P-256 signing key, AES-256-GCM), install-identity manager + state store, registration domain contract + wire mapping, `LocalMockRegistrationAdapter`, `NotConfiguredRegistrationAdapter`, `CredentialCipher` (AES-GCM + AAD) |
| `:feature:dashboard` | Android library (Compose) | SCR-01 Main Dashboard (high-fidelity) |
| `:feature:workspace` | Android library (Compose) | SCR-02 Full Trading Workspace (high-fidelity; phone stacked + expanded 3-pane; Intelligence/Plan/Workspace tabs) and SCR-03 Institutional Chart (high-fidelity) |
| `:feature:marketwatch` | Android library (Compose) | SCR-04 Market Watch (high-fidelity) |
| `:feature:intelligence` | Android library (Compose) | SCR-05 Signal Center, SCR-06 Signal Detail, SCR-07 AI Intelligence Center, SCR-08 Strategy Intelligence, SCR-09 Strategy Detail, SCR-17 Risk Dashboard, SCR-21 Learning and Memory Center, SCR-22 Decision Replay |
| `:feature:research` | Android library (Compose) | SCR-10 Quant Research, SCR-11 Backtesting Workspace, SCR-16 Performance Analytics |
| `:feature:virtual` | Android library (Compose) | SCR-12 Virtual Trading, SCR-13 Virtual Order Detail, SCR-14 Virtual Position Management, SCR-15 Trade History |
| `:feature:settings` | Android library (Compose) | SCR-18 Broker Connections, SCR-19 AI Provider Management, SCR-20 Data Provider Management, SCR-23 Notifications and Alerts, SCR-24 Settings, SCR-25 Data Backup and Audit Center, plus the `MoreScreen` catalogue (not a canonical screen) |
| `:spike:chartbench` | Android application (spike, not shipped) | Chart renderer technical spike harness: Vico 3.2.3, MPAndroidChart v3.1.0, TradingView Lightweight Charts 5.4.0 in an offline asset WebView; auto-run benchmark + JSONL output. Not a dependency of `:app`. |

**Not created:** `:core:testing` (no justified standalone need in Phase 2; test helpers and fakes live beside the tests that use them — see ADR-P2-02).

## 2. Dependency direction

```text
:app ──▶ :feature:* ──▶ :core:designsystem ──▶ :core:model
  │           │                    └────────▶ :core:common
  │           ├──▶ :core:model, :core:common, :core:fixtures (fixtures in previews/tests/screens)
  ├──▶ :core:database ──▶ :core:model, :core:common
  ├──▶ :core:security ──▶ :core:common, :core:network (wire DTO mapping)
  ├──▶ :core:network ──▶ :core:common
  ├──▶ :core:charts ──▶ :core:model
  └──▶ :core:fixtures ──▶ :core:model, :core:charts
:spike:chartbench ──▶ :core:charts, :core:model        (isolated from :app)
```

- UI (Compose) never performs network, database or crypto work directly: state comes from fixtures/repositories via `AppContainer`; effectful actions go through typed ports (`IdentityRegistrationPort`, `OutboxRepository`, `PreferencesRepository`, `FotApiClient`).
- Core modules do not depend on feature modules or on `:app`.
- `:core:network` is Kotlin/JVM-only (no Android dependency) and is tested against MockWebServer with held TLS certificates; `:core:security` is an Android library because it wraps `android.security.keystore`, but its crypto/identity logic is testable with pure-JVM fake key providers.
- No feature module imports another feature module.

## 3. Data ownership and persistence boundaries

| Data | Owner / store | Backup | Secrets |
|---|---|---|---|
| Room DB `fot.db` v2 (`plans`, `watchlist`, `outbox`, `audit_events`, `cache_meta`) | `:core:database` `FotDatabase` | Excluded from cloud backup, device transfer and legacy backup | No secrets; outbox payload policy rejects credential-like payloads and broker/trade/execute operations |
| Non-secret preferences (appearance, reduce motion, workspace layout, default instrument, default timeframe) | `DataStore<Preferences>` (`fot_preferences`) with whitelists | Excluded (backup rules exclude `sharedpref`/root) | No keys, tokens or passwords |
| Install identity key material | Android Keystore alias `fot.install.identity.v1` (EC P-256 signing) and `fot.credential.vault.v1` (AES-256-GCM, reserved for future vault) | Non-exportable; never backed up | Never logged, never written to prefs/source/assets |
| Install identity metadata (`installId`, public-key SHA-256 fingerprint, registration status) | `noBackupFilesDir/install/identity.json` via `FileInstallIdentityStateStore` | Not backed up | Non-secret metadata; signing private key stays in Keystore |
| Credential ciphertext (future credential vault contract) | `CredentialCipher` sealed blob (AES-GCM + AAD) — no production caller stores secrets yet | Excluded | Reserved, not populated in Phase 2 |
| Diagnostics | In-memory `InMemoryDiagnosticsSink`, redacted `StructuredLogger`, `LocalOnlyCrashReporter`/`NoopCrashReporter` | Not persisted | Redaction tested (`LogRedactorTest`) |
| Chart data/overlays/drawings | Renderer-neutral `ChartSeries`/`ChartOverlay` in `:core:charts`; synthetic fixtures only | n/a | n/a |

## 4. Architecture Decision Records

### ADR-P2-01 — Manual dependency injection via `AppContainer`
**Context:** Phase 2 needs a small, reviewable DI surface without adding an annotation-processing framework that must be verified against Kotlin 2.2/KSP. **Decision:** `DefaultAppContainer` in `:app` lazily constructs DataStore, Room DB, repositories, identity manager, LOCAL_MOCK adapter, outbox handler, WorkManager scheduler and the (unused) API client; `FotAppViewModel` receives the container via a `ViewModelProvider.Factory`. **Consequences:** No Hilt/Koin dependency; tests construct fakes/ports directly. Revisit if the graph grows in later phases.

### ADR-P2-02 — No `:core:testing` module in Phase 2
**Context:** The prompt lists `:core:testing` as an optional candidate and forbids unjustified empty modules. **Decision:** Test doubles (fake key providers, in-memory stores, MockWebServer) live in the test source sets of the modules that need them; Roborazzi/Robolectric helpers live in `app/src/test`. **Consequences:** One fewer near-empty module; shared fixtures live in `:core:fixtures` (production source set, synthetic only).

### ADR-P2-03 — Typed results and errors at boundaries
`FotResult<T>`/`FotError` in `:core:common`; API errors map to a closed `FotApiError` set from `ApiErrorMapper` (HTTP codes + typed `ApiErrorEnvelope`); identity failures use typed `IdentityProvisionResult`; outbox uses explicit states (`PENDING`, `IN_FLIGHT`, `SUCCEEDED`, `FAILED`, `DEAD_LETTER`, `CANCELLED`). No raw exceptions cross module boundaries in normal flows.

### ADR-P2-04 — Room schema v2 with an explicit migration harness
**Context:** P1 D09 defines local entities; Phase 2 adds a plan `revision` field and index for versioned immutable plan drafts. **Decision:** `FotDatabase` version 2, exported schema `core/database/schemas/com.fot.core.database.FotDatabase/2.json`; `V1_BASELINE_SQL` creates the v1 shape in tests; `FotMigrations.MIGRATION_1_2` adds `revision` (default 0) + index `index_plans_signalId`. `DatabaseMigrationTest` (3 tests) runs the real Room migration on Robolectric SQLite and also verifies fresh-install schema creation. **Consequences:** Schema changes require exported schema + migration test; destructive fallback is not used.

### ADR-P2-05 — DataStore for non-secret preferences only
`PreferencesRepository` exposes a `Flow<UserPreferences>` and validate-on-write whitelists: appearance (`OBSIDIAN_DARK`, `HIGH_CONTRAST`), timeframe (`5m`, `15m`, `30m`, `1H`, `4H`, `1D`; default `1H`), instrument symbols (`EURUSD`, `XAUUSD`, `NAS100`, `BTCUSD`), workspace layout (`AUTO`, `COMPACT`, `EXPANDED`). Invalid values fall back to safe defaults. **No secrets are ever accepted by this repository.**

### ADR-P2-06 — Keystore-backed install identity, no conventional login
Identity = one Keystore EC P-256 signing key + local `installId` + public-key fingerprint; registration is a typed contract (`RegisterDeviceCommand`, `RegisteredDevice`, `AttestationProof`) with proof-of-possession (signature over canonical transcript). State store fails closed if metadata is missing/corrupt. `LocalMockRegistrationAdapter` provides deterministic, in-memory token lifecycle (30-day TTL, refresh rotation, revoke blocks re-register) for tests/demo; `NotConfiguredRegistrationAdapter` returns `NOT_CONFIGURED`. **Consequences:** Real server trust, attestation and recovery await D13-08/D13-09 and owner security review.

### ADR-P2-07 — Backend = NOT_CONFIGURED placeholder, never called
No approved backend exists. `ApiConfig.PLACEHOLDER_BASE_URL = "https://backend.not-configured.invalid/"`; `DefaultAppContainer` constructs the API client lazily and never invokes it. Dashboard, Settings and provider screens show NOT_CONFIGURED. **Consequences:** Adding a real backend requires an owner decision + config injection; no code change silently enables network calls.

### ADR-P2-08 — Idempotent, policy-gated outbox
`OutboxRepository` enforces unique `idempotencyKey`, claim/lease with stale recovery, exponential backoff with cap, cancellation and pruning. `OutboxPolicy` rejects any operation or payload resembling order/trade/execute/broker/withdraw/transfer/payment/live trading or credential material. Allowed operations in Phase 2: `REGISTER_INSTALLATION`, `REFRESH_REGISTRATION`, `SYNC_NON_SECRET_PREFERENCE`. `OutboxWorker` runs with `NetworkType.CONNECTED`, unique periodic work (15 min, backoff 30 s), and never auto-executes queued virtual orders. **Tests:** 11 repository + 6 processor tests.

### ADR-P2-09 — TLS-only API client, safe retries, privacy-aware logging
`FotHttpClientFactory` requires an `https://` base URL, restricts to `MODERN_TLS`, disables redirects and connection-failure retries, rejects cleartext before any socket is opened (`TlsEnforcementInterceptor`), and logs only method, host, path template, status and duration through `SafeRequestLoggingInterceptor`. `FotApiClient` retries only safe methods (`GET`/`HEAD`) up to 2 attempts with backoff; POST registration calls are never retried. Wire DTO `toString()` redacts token/refresh fields. **Tests:** 14 tests including TLS MockWebServer with held certificate, cleartext-blocked check, timeout mapping, error envelope mapping, logging/DTO redaction.

### ADR-P2-10 — Renderer-neutral charts, Canvas preview in the shipped app
`:core:charts` defines series/overlay types independent of any renderer. Shipped screens use a Compose Canvas `FotCandlePreview` (synthetic bars + entry/SL/TP overlays + caption + table alternative) and label every surface “Renderer UNDECIDED (D13-05) · preview only”. No chart library is a dependency of `:app`. The spike app isolates all candidate renderers (Vico, MPAndroidChart, Lightweight Charts WebView) and is not shipped.

### ADR-P2-11 — Responsive foundations without a device-priority decision
Layout class derives from window width (`<600dp` compact, `600–1023dp` medium, `>=1024dp` expanded) or an explicit review override in Settings. Compact uses bottom bar + stacked workspace tabs; expanded uses a 72dp navigation rail + three-pane workspace. No product-level priority is encoded as a decision; D13-13 stays UNDECIDED.

### ADR-P2-12 — Observability abstractions with local-only defaults
`StructuredLogger` emits `FotLogEvent`s through a `DiagnosticsSink` (`InMemoryDiagnosticsSink` default) with `LogRedactor` scrubbing before emission. `CrashReporter` has `NoopCrashReporter` and `LocalOnlyCrashReporter`; no third-party analytics/crash SDK is integrated and no data leaves the device. Service/network health models use explicit states (`AVAILABLE`, `DEGRADED`, `UNAVAILABLE`, `NOT_CONFIGURED`, `UNKNOWN`).

### ADR-P2-13 — Screenshot and UI tests via Robolectric native graphics + Roborazzi
Screenshots are rendered with `@GraphicsMode(NATIVE)`, SDK 36 and fixed viewport qualifiers (phone `w412dp-h915dp-xhdpi`, tablet `w1280dp-h800dp-mdpi`), recorded with `:app:recordRoborazziDebug --tests '*ScreenshotsTest*'`. Each canonical screen renders through its feature composable with `FotTheme`. **Limitation:** Robolectric rendering is a deterministic JVM render, not a device GPU frame; real-device pixel/performance verification is NOT TESTED.

### ADR-P2-14 — Chart spike version compatibility
Vico 3.4.0 (P1 reference) is compiled against compileSdk 37 / newer AGP than the verified baseline (AGP 8.13.2 supports 36). The spike therefore evaluates **Vico 3.2.3**, the latest release whose AAR metadata accepts compileSdk 36. MPAndroidChart is consumed from JitPack with a group-scoped repository (`com.github.PhilJay` only). Lightweight Charts 5.4.0 is bundled as a 199,981-byte local asset with its Apache-2.0 licence; the spike requests no Android permissions. These facts feed the D13-05 maintenance/compatibility assessment.

# Phase 2 — Security Foundation and Threat Model

**Scope:** Phase 2 foundation only. No live market data, broker connectivity, real-money execution, real AI provider calls or production backend exist. D13-08 and D13-09 are UNDECIDED, so backend-related controls are contracts, mocks or NOT_CONFIGURED.

## 1. Assets

| Asset | Sensitivity | Where it lives |
|---|---|---|
| Installation signing private key | High — proves installation identity | Android Keystore (non-exportable, EC P-256, alias `fot.install.identity.v1`) |
| Installation ID and public-key fingerprint | Low/Medium — pseudonymous identifier | `noBackupFilesDir/install/identity.json` (not backed up) |
| Registration access/refresh tokens | High (future) | `LocalMockRegistrationAdapter` keeps them in memory only; `CredentialCipher` (AES-256-GCM + AAD) is the reserved encrypted-storage contract. Never in prefs/logs/backups |
| Future provider API keys / broker credentials | Critical | No production storage or input exists in Phase 2; `CredentialCipher` + Keystore AES key reserved |
| Local user data (plans, watchlist, outbox, audit, cache metadata) | Low in Phase 2 (synthetic only) | Room DB + DataStore; excluded from backup/transfer |
| Diagnostics/logs | Medium | Redacted in memory; no persistent sink by default |
| Source, APK, assets | Public | No secrets embedded; guard scan enforces |

## 2. Trust boundaries

1. **App sandbox ↔ device OS/Keystore:** app calls Keystore via `InstallKeyProvider`; keys never leave the secure hardware/Keystore boundary. Fingerprint metadata is stored in app-private `noBackupFilesDir`.
2. **App ↔ Android backup/transfer services:** all app data domains are excluded in `backup_rules.xml` (Android ≤11), `data_extraction_rules.xml` cloud-backup + device-transfer (Android 12+), while `allowBackup="true"` keeps the exclusion rules effective.
3. **App ↔ network:** TLS-only (`usesCleartextTraffic=false`, `network_security_config.xml` base-config `cleartextTrafficPermitted=false`, system trust anchors only); OkHttp `MODERN_TLS`; base URL must be `https://`; redirects disabled; cleartext rejected before opening a socket. No endpoint is called in Phase 2 (reserved `.invalid` placeholder).
4. **App ↔ untrusted apps / intents:** only `MainActivity` is exported (launcher intent filter) and accepts no sensitive extras; spike activity is exported only in the separate non-shipped spike app.
5. **App ↔ third-party SDKs:** none integrated in `:app` for analytics, crash reporting, ads, brokers, AI or market data. Only the OS, AndroidX, OkHttp/Retrofit, kotlinx-serialization, Room/DataStore/WorkManager are shipped.
6. **App ↔ user input (future):** no credential inputs exist; no conventional login screen.

## 3. Threats and mitigations

| ID | Threat | Impact | Mitigation in Phase 2 | Verification | Residual risk |
|---|---|---|---|---|---|
| T-01 | Secret/API key embedded in source, resources or APK | High | No secrets exist; guard scan checks key/token/private-key patterns across production sources/configs/workflows; tests assert the same in app/core/feature sources | `tools/phase2/scan_phase2.py` PASS; `ManifestAndConfigTest.productionSourcesContainNoSecretMaterialOrLiveExecutionEndpoints` PASS | Manual review still recommended before any real provider onboarding |
| T-02 | Cloud backup or device transfer leaks Keystore-wrapped ciphertext / identity metadata / DB | High | `allowBackup=true` with `fullBackupContent` + `dataExtractionRules` excluding root/file/database/sharedpref/external for cloud backup and device-transfer; identity metadata in `noBackupFilesDir`; Keystore key non-exportable | `ManifestAndConfigTest` (4 backup tests) PASS; `scan_phase2.py` backup-exclusion check PASS | On-device `bmgr`/restore behavior **NOT TESTED** (no emulator/device) |
| T-03 | Installation identity key extraction or cloning | High | Key generated in Android Keystore (`AndroidKeystoreInstallKeyProvider`), non-exportable, only public key exported for fingerprint/registration; proof-of-possession signature required by contract | JVM tests with fake providers (17 PASS); Keystore provider compiles but hardware-backed behavior **NOT TESTED on device** | Hardware-backed guarantee varies by device; Play Integrity / key attestation not configured (no backend) |
| T-04 | Identity state corruption causes silent re-registration or duplicate identity | Medium | `InstallIdentityManager` fails closed on corrupt/missing metadata; `InMemoryInstallIdentityStore`/file store; `reset` is explicit; re-register idempotent in LOCAL_MOCK | `SecurityFoundationTest` (17 PASS) | Multi-process concurrency not tested |
| T-05 | Cleartext network traffic or downgrade | High | Manifest `usesCleartextTraffic=false`; network security config TLS-only, system trust anchors, no user CAs; `FotHttpClientFactory` requires https, `MODERN_TLS`, `TlsEnforcementInterceptor` throws `CleartextBlockedException`; redirects disabled | `FotApiClientTest` (14 PASS) incl. TLS MockWebServer and cleartext-blocked test | No real backend; production TLS pinning not configured |
| T-06 | Token/credential leakage through logs, DTO `toString`, or analytics | High | `SafeRequestLoggingInterceptor` logs only method/host/path-template/status/duration; `DeviceRegistrationResponseDto.toString()` redacts tokens; `LogRedactor` scrubs structured logs; no analytics SDK | `FotApiClientTest` redaction tests PASS; `LogRedactorTest`/`StructuredLoggerTest` PASS | Future call sites must use redaction utilities |
| T-07 | Queued background work used to place real orders or replay virtual orders after reconnect | Critical | `OutboxPolicy` rejects broker/trade/execute/submit/withdraw/transfer/payment/live/position/close operations and credential-looking payloads; allowed operations limited to registration/refresh/non-secret preference sync; no real broker code exists; UI review button disabled with reason | `OutboxRepositoryTest` (11) + `OutboxProcessorTest` (6) PASS; UI tests assert `review_trade_plan` disabled | Future phases must preserve this boundary; no real execution pathway exists |
| T-08 | Outbox duplicate execution or stuck claims | Medium | Unique `idempotencyKey`, claim lease with stale recovery, exponential backoff cap, explicit `CANCELLED`/`FAILED` states, cancellation releases claim | 17 outbox tests PASS | Real WorkManager scheduling only verified by WorkManager test harness (Robolectric), not on device |
| T-09 | Conventional login or account session introduced | Scope violation | No login screen/flow; Settings states “No email/password login”; navigation test asserts absence of Sign in / Log in / Create account / Forgot password strings | `NavigationAndShellTest.phoneShellStartsOnDashboardWithNoLoginScreenAndBottomBar` PASS | — |
| T-10 | Live-trading / broker / AI / market-data integrations sneaked in as “helpers” | Critical scope violation | No broker SDKs in Gradle config; no network calls at runtime; only INTERNET permission with `.invalid` placeholder; synthetic fixtures marked DEMO; scan + tests enforce | `scan_phase2.py` no-live-broker-dependencies PASS; scan/test secret & endpoint checks PASS | Code review required for every later phase |
| T-11 | Decision register silently altered (recommendation treated as approval) | Governance | P1 registers untouched; scan asserts 20/20 decisions remain UNDECIDED; decision impact records state UNDECIDED | `scan_phase2.py` d13-decisions-undecided PASS; `validate_p1.py` PASS | Owner approvals must be recorded per D13 template |
| T-12 | Malicious or compromised spike/WebView content | Medium (spike only) | Spike app is separate from `:app`, requests zero permissions, loads only bundled local assets (`file:///android_asset/...`), cleartext disabled, JavaScript bridge exposes only `onReady`/`onResult`/`onLog` callbacks; Lightweight Charts asset pinned at 5.4.0 with Apache-2.0 licence | Scan checks spike manifest has no permissions; spike APK builds | WebView JS runs with default WebView sandbox; spike is not distributed in `:app` |
| T-13 | Room migration data loss / schema drift | Medium | Exported schema JSON, explicit `MIGRATION_1_2`, no destructive fallback; migration + fresh-install tests | `DatabaseMigrationTest` (3) PASS | Future migrations require their own tests |
| T-14 | Hidden data collection through diagnostics/crash reporting | Medium | `DiagnosticsSink` defaults to in-memory; `CrashReporter` defaults to no-op/local-only; no third-party telemetry dependency | Code inspection; `StructuredLoggerTest` PASS | — |

## 4. Install identity lifecycle, revocation and recovery (contract level)

1. **Provision:** on first bootstrap, `InstallIdentityManager.provision()` reuses valid metadata or generates an EC P-256 key in Keystore, assigns `installId`, stores public-key fingerprint in `noBackupFilesDir`. Failure fails closed (no fallback to weak/software identity in Android provider).
2. **Register:** app builds `RegisterDeviceCommand` with `AttestationProof` (proof-of-possession signature over a canonical transcript including installId, public key, nonce, timestamp) and calls `IdentityRegistrationPort.register()`. `LocalMockRegistrationAdapter` accepts in-memory and returns a `RegisteredDevice` with 30-day token TTL; `NotConfiguredRegistrationAdapter` returns `NOT_CONFIGURED` until D13-08 is approved.
3. **Refresh:** `refresh()` rotates tokens in LOCAL_MOCK (old refresh token rejected in tests); real adapter must keep POST registration calls non-retried (ADR-P2-09).
4. **Revoke:** `revoke()` marks registration revoked; LOCAL_MOCK blocks re-registration of a revoked installation until explicit reset; server-side revocation list is future backend scope.
5. **Recovery:** no backup of Keystore key or ciphertext. Losing the key or wiping the device means a new installation identity; any cloud/account recovery flow is out of scope until D13-09 is approved. `IdentityRegistrationPort` keeps recovery policy outside the adapter.
6. **UI:** Settings → “Device identity & sign-in” card shows installation identity, key algorithm, registration = LOCAL_MOCK · backend NOT_CONFIGURED (D13-08), attestation Not configured, sign-out/password Not applicable. No secret is ever displayed.

## 5. Verification summary and honest gaps

| Check | Result | Evidence |
|---|---|---|
| Secret pattern scan (production sources/config/workflows) | PASS | `tools/phase2/scan_phase2.py` |
| TLS-only URLs / no real endpoints | PASS | scan + `FotApiClientTest` |
| No broker/live SDK coordinates | PASS | scan |
| Manifest permissions (INTERNET only) & cleartext off | PASS | `ManifestAndConfigTest`, scan |
| Backup/transfer exclusions (all domains) | PASS (static) | `ManifestAndConfigTest`, scan |
| Keystore wrapper unit tests | PASS (JVM fake providers) | `core/security` 17 tests |
| Credential cipher AES-GCM/AAD tamper detection | PASS (JVM) | `SecurityFoundationTest` |
| API TLS, redaction, error mapping, retry policy | PASS | `core/network` 14 tests |
| On-device Keystore, hardware backing, backup/restore, WorkManager execution | **NOT TESTED** | No emulator/device or system image in this environment |
| Play signing / release hardening | **NOT CONFIGURED** | Debug builds only |

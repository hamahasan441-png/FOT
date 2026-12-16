# Phase 2 — Installation Identity and Registration Contract

**Status:** Foundation implemented and unit-tested on the JVM; **no production backend exists** (D13-08 UNDECIDED). Runtime app uses `LocalMockRegistrationAdapter` (label `LOCAL_MOCK`) so identity flow is demonstrable without network calls. Real backend adaptation must be treated as NOT_CONFIGURED until D13-08/D13-09 are approved by the owner. FOT has **no conventional login screen**.

## 1. Principles

1. **No-login ≠ no security.** The installation is the identity: a non-exportable Android Keystore key plus local metadata.
2. **No secrets in preferences, source, assets, logs, backups or APK.** Keystore private key never leaves Keystore; tokens exist only in memory in the mock adapter; future credential storage uses `CredentialCipher` (AES-256-GCM with AAD).
3. **Fail closed.** Missing/corrupt identity state or missing backend configuration results in an explicit error state (`NOT_CONFIGURED`, `IDENTITY_CORRUPT`, `KEY_UNAVAILABLE`), never a silent fallback to weak identity.
4. **Provider-neutral contract.** Domain contract in `:core:security` (`RegistrationContract.kt`); wire DTO mapping in `RegistrationAdapters.kt`; network DTOs in `:core:network` (`contract/ApiContracts.kt`). Register/refresh/revoke are never retried automatically (POST); only safe GETs are retried.

## 2. Identity lifecycle

| Stage | Component | Behaviour |
|---|---|---|
| Provision | `InstallIdentityManager.provision()` + `InstallKeyProvider` (`AndroidKeystoreInstallKeyProvider`, alias `fot.install.identity.v1`, EC P-256, SHA256withECDSA) | Reuses valid stored metadata + key; otherwise generates a Keystore key pair, derives public-key SHA-256 fingerprint, assigns `installId`, persists non-secret metadata through `InstallIdentityStateStore` (`FileInstallIdentityStateStore` → `noBackupFilesDir/install/identity.json`). |
| Sign proof | `InstallIdentityManager.signProof(nonce, timestamp)` | Signs a canonical transcript with the Keystore private key; returns `AttestationProof` (public key, fingerprint, nonce, signedAt, signature algorithm, signature). |
| Register | `IdentityRegistrationPort.register(RegisterDeviceCommand)` | Domain command: installId, platform (`ANDROID`), app version, public key + fingerprint, proof, requested capabilities (none/live-disabled). Wire: `POST v1/installations/register` with `DeviceRegistrationRequestDto`. Mock returns `RegisteredDevice` status `ACTIVE`/`PENDING_APPROVAL`/`REVOKED` with access/refresh tokens and TTL. |
| Refresh | `IdentityRegistrationPort.refresh(installId, refreshHandle)` | Wire: `POST v1/installations/refresh` (`RefreshRegistrationRequestDto`). Mock rotates tokens and invalidates the old refresh handle. DTO `toString()` redacts token fields. |
| Revoke | `IdentityRegistrationPort.revoke(installId, accessToken?)` | Wire: `POST v1/installations/revoke` (`RevokeRegistrationRequestDto`). Mock marks registration revoked and refuses re-registration of the same installation until an explicit local reset. |
| Recover | Owner decision pending (D13-09 / D13-08) | Lost Keystore key or wiped device = new installation identity. No cloud recovery or pairing flow exists; recovery policy stays outside adapters. |

Identity state shown in Settings (SCR-24): installation identity “Generated on device (Android Keystore)”, key algorithm “EC P-256 · hardware-backed when available”, registration “LOCAL_MOCK · backend NOT_CONFIGURED (D13-08)”, attestation “Not configured — no backend endpoint”, sign-out/password “Not applicable — no account session”. No secret or token is displayed.

## 3. Domain contract (`core/security`)

- `AttestationProof` — proof-of-possession payload bound to installId, nonce, timestamp and public key.
- `RegisterDeviceCommand` — installId, platform, appVersion, publicKey, publicKeyFingerprint, attestation proof, capabilities.
- `RegisteredDevice` — installId, status (`ACTIVE`, `PENDING_APPROVAL`, `REVOKED`), access token, refresh handle, token expiry, backend label (`LOCAL_MOCK`).
- `IdentityRegistrationPort` — `backendLabel`, `register`, `refresh`, `revoke`.
- `RegistrationOutcome` — `Registered`, `PendingApproval`, `Revoked`, `NotConfigured`, plus typed failures.
- `LocalMockRegistrationAdapter` — in-memory, deterministic, labelled `LOCAL_MOCK`; idempotent re-register for an already-registered installation; token TTL 30 days; refresh rotation; revoked installations cannot re-register.
- `NotConfiguredRegistrationAdapter` — always returns `NOT_CONFIGURED`; default for any real wiring until D13-08 is approved.

## 4. Wire contract (`core/network` + `contract/ApiContracts.kt`)

Base URL: `ApiConfig.PLACEHOLDER_BASE_URL = "https://backend.not-configured.invalid/"` (reserved `.invalid` domain; zero runtime calls in Phase 2).

| Method | Path | Request | Success response | Retry policy |
|---|---|---|---|---|
| `GET` | `v1/health` | — | `HealthResponseDto` (status, version, time) | Safe GET, max 2 attempts, exponential backoff, timeouts 10s connect / 15s read / 15s write / 30s call |
| `POST` | `v1/installations/register` | `DeviceRegistrationRequestDto` | `DeviceRegistrationResponseDto` (tokens redacted in `toString()`) | Never retried |
| `POST` | `v1/installations/refresh` | `RefreshRegistrationRequestDto` (refresh handle redacted) | `DeviceRegistrationResponseDto` | Never retried |
| `POST` | `v1/installations/revoke` | `RevokeRegistrationRequestDto` | `Unit` | Never retried |

**Error envelope:** `{ "error": { "code": "...", "message": "...", "correlationId": "...", "retryable": false } }` (`ApiErrorEnvelope`/`ApiErrorBody`). `ApiErrorMapper` maps HTTP status codes, typed envelope codes, timeouts (`InterruptedIOException` → `TIMEOUT`), TLS/cleartext errors (`CleartextBlockedException`), and malformed/HTML bodies to safe user messages without leaking bodies or tokens. `FotApiClientTest` (14 tests) covers TLS MockWebServer, cleartext rejection before socket use, timeout, envelope parsing, safe GET retry, POST non-retry, DTO/log redaction.

**TLS policy:** `FotHttpClientFactory` requires an `https://` base URL, restricts to `MODERN_TLS`, disables redirects (`followRedirects=false`) and connection-failure retries, and installs `TlsEnforcementInterceptor` which rejects any non-https request before it reaches the network. Logging is limited to `SafeRequestLoggingInterceptor` (method, host, path template, status, duration — no headers, query values, or bodies).

## 5. Outbox integration

`OutboxOperation.REGISTER_INSTALLATION` is the only installation-related operation executed by background work in Phase 2. `OutboxWorker` handler (wired in `DefaultAppContainer`) creates/loads the install identity, signs a proof with the Keystore key, and calls `LocalMockRegistrationAdapter.register`. `OutboxPolicy` forbids order/trade/execute/broker/withdraw/transfer/payment/live/position/close operations and credential-looking payloads. WorkManager: `NetworkType.CONNECTED`, unique periodic work every 15 min, backoff 30 s, existing work kept (`KEEP`).

## 6. Revocation and recovery design

- **Revocation:** local revoke calls `IdentityRegistrationPort.revoke`; adapter/backend marks installation revoked; revoked installations are denied re-registration. Future backend must also verify revocation server-side and reject expired/rotated refresh handles. Local “reset identity” is explicit and destructive to identity metadata only (not exposed as a user control in Phase 2 UI).
- **Recovery:** the Keystore key is non-exportable and never backed up. Cloud backup and device transfer exclude all app data domains, so a restored device cannot inherit identity metadata. Any future account-less recovery (e.g., paired recovery code) is out of scope and needs an owner decision under D13-09; no conventional sign-in exists.
- **Attestation:** contract field exists (`AttestationProof` with signature proof-of-possession; `AttestationProofDto` in wire model); hardware key attestation / Play Integrity is NOT configured (requires backend and Play setup).

## 7. Verification and gaps

| Item | Status | Evidence |
|---|---|---|
| Identity provisioning, reuse, fail-closed corruption, reset, sign/verify proof | PASS (JVM fake providers) | `SecurityFoundationTest` 17 tests |
| LOCAL_MOCK register/refresh/rotate/revoke/idempotency/redaction | PASS | same |
| Wire DTO mapping + token redaction | PASS | same + `FotApiClientTest` |
| `CredentialCipher` AES-GCM/AAD seal/open + tamper detection | PASS (JVM) | same |
| Android Keystore provider (EC P-256 / AES-GCM) on real device | **NOT TESTED** | No emulator/device; class-load smoke check only |
| Real backend registration / attestation | **NOT_CONFIGURED** | D13-08 UNDECIDED; placeholder `.invalid` URL; zero calls |
| Play Integrity / key attestation | **NOT CONFIGURED** | No backend, no Play signing setup |
| Device-to-device restore refusal | **NOT TESTED on device** | Static backup rules + tests only |

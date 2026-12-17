# FOT P2.2.2 — Security and Data Integrity Audit

Base revision: `2f1f26eef188b9e62f0ac0dc35135ba260f22419`.
Method: static repository inspection. This auditor did not build an APK or run tests. No real credentials were found; test fixtures contain fake redaction strings only.

## 1. Scope status

| Area | Status | Evidence / limit |
|---|---|---|
| Source secret scan | VERIFIED (static grep) | No real keys/tokens found in tracked source. Test files contain fake redaction fixtures (`LogRedactorTest.kt:22`, `StructuredLoggerTest.kt:17,26`, `OutboxRepositoryTest.kt:128`). `local.properties` is untracked and ignored; `.gitignore:24-27` excludes keystores, APKs, `keystore.properties`, `google-services.json`. |
| Built APK secret scan | NOT VERIFIED | Not built or inspected by this auditor. Main agent records build evidence separately. |
| Android Keystore use | VERIFIED (code) | EC P-256 signing key inside AndroidKeyStore (`AndroidKeystoreProviders.kt:20-86`); AES-256-GCM provider (`:94-146`); `CredentialCipher` AES/GCM with AAD and tag checks (`CredentialCipher.kt`). |
| Local persistence and backup | VERIFIED (rules + code) | Cloud backup and device transfer exclude all app data domains (`backup_rules.xml`, `data_extraction_rules.xml`); identity metadata is in `noBackupFilesDir` (`AppContainer.kt:107`). |
| Exported components | VERIFIED (main app) | `AndroidManifest.xml:22-31` provider `exported=false`; `:33-43` `MainActivity` exported for launcher only, no intent extras/deep links read (`MainActivity.kt:19-33`). |
| Intent handling | VERIFIED (main app) / Low issue in debug spike | Main app ignores incoming intent data. Chartbench spike accepts unbounded extras; see SEC-01. |
| Network security | VERIFIED (main app; backend NOT CONFIGURED) | Only `INTERNET` permission (`AndroidManifest.xml:6`); cleartext denied (`:13-14`, `network_security_config.xml` system trust only); HTTPS required by `TlsEnforcementInterceptor` and no redirects (`FotHttpClientFactory.kt:21-27,63-75`); placeholder `.invalid` base URL (`ApiConfig.kt:9`) makes no resolvable request. |
| Template/drawing untrusted input | VERIFIED (validation) / Low size limit gap | Strict JSON decode and validation: `ChartTemplates.kt:514-577,707-731`; `ChartDrawings.kt:68-115,488-497`; IDs regex prevents path separators and reserved namespaces. See SEC-02. |
| No arbitrary code execution via imports | VERIFIED (main app) | Templates, drawings and strategies are typed kotlinx.serialization models; no polymorphism, script engine, reflection load or dynamic class loading in main app. Strategy DSL is validated typed AST. |
| Logging redaction | VERIFIED (main app) | `LogRedactor.kt:7-24`; `StructuredLogger` redacts fields; HTTP interceptor logs only method/path/status/host/duration, never headers/bodies (`FotHttpClientFactory.kt:33-55`). No `Log.*` or `println` in main app source (only spike chartbench logs synthetic data). |
| Dependency vulnerabilities | NOT VERIFIED | No OWASP dependency-check or Gradle verification metadata in repo. Versions are pinned in `gradle/libs.versions.toml:1-25`; external advisory scan is required. |
| Live providers / brokerage / external AI | NOT CONFIGURED | Synthetic demo only; `FotAppInfo.DATA_POSTURE`; network client is lazy and no backend callers run. |

## 2. Verified security controls

- **Installation identity**: `InstallIdentityManager.loadOrProvision` checks Keystore public key against stored SPKI, fails closed on mismatch or missing metadata, and deletes the key if metadata write fails (`InstallIdentity.kt:108-160`). Private key never leaves Keystore (`KeyProviders.kt`; `AndroidKeystoreProviders.kt:58-76`).
- **Credential cipher**: `CredentialCipher` uses `AES/GCM/NoPadding`, 128-bit tag, minimum 12-byte IV, AAD and fail-closed integrity errors (`CredentialCipher.kt`). No credentials are currently persisted by the app.
- **Main app manifest and backup**: one exported launcher activity, no deep-link filters, no file provider, no background service, no WebView. Backup and device transfer exclude every data domain.
- **HTTP boundary**: `TlsEnforcementInterceptor` throws on any non-HTTPS URL; OkHttp uses `MODERN_TLS`, no redirects, no retries (`FotHttpClientFactory.kt:21-27,63-75`). API client uses placeholder `.invalid` host (`ApiConfig.kt:9`). `SafeRequestLoggingInterceptor` avoids query strings, headers and bodies (`:33-55`).
- **Outbox**: `OutboxPolicy.validate` blocks trading/order/broker operations, caps payload at 4096 chars and rejects secret-like markers (`Outbox.kt:61-94`).
- **Template import**: `importTemplate` migrates/validates JSON, rejects unknown fields (`ignoreUnknownKeys = false`, `ChartTemplates.kt:444,707-713`), rejects `ai.draft.*`, renames `builtin.*`, forces `isBuiltIn=false` and resolves collisions (`:714-730`). Built-in files are never overwritten by imports (`TemplateHardeningTest:27-89`).
- **Drawing import**: strict JSON schema, schema version check, duplicate id check and `DrawingValidator` bounds on anchors, prices, colors, line width, alpha, font size, labels and fib levels (`ChartDrawings.kt:68-115,488-497`). Group key comes from app state, not user JSON.
- **No path traversal from user input**: template/drawing ids are validated by regex or generated internally; no filename is built from user-supplied names.
- **Dependency versions**: AGP 8.13.2, Kotlin 2.2.21, Compose BOM 2025.12.01, OkHttp 4.12.0, Retrofit 2.12.0, kotlinx-serialization 1.9.0, Room 2.8.5 (`gradle/libs.versions.toml:1-25`). No known vulnerability claim is made without an advisory scan.

## 3. Findings

### SEC-01 — Chartbench spike exported activity accepts unbounded input and uses a WebView JS bridge (Low; separate debug tool)

- Exact files and lines: `spike/chartbench/src/main/AndroidManifest.xml:12-20` (activity exported with launcher filter); `spike/chartbench/src/main/java/com/fot/spike/chartbench/ChartBenchActivity.kt:86-89` (`intent.getBooleanExtra`, `getStringExtra`, `getIntExtra("bars")` without upper bound); `:192-231` (`javaScriptEnabled = true`, `allowFileAccess = true`, `addJavascriptInterface(..., "FotChartBridge")`, loads local asset).
- Reproduction: install the `chartbench-debug.apk`; start `com.fot.spike.chartbench/.ChartBenchActivity --ei bars 2000000000 --ez autorun true`. The activity passes the count to `SyntheticCandles.generate` and can run out of memory. Another app can launch it because it is exported.
- Root cause: intent extras are trusted without bounds; WebView bridge is enabled for the local asset benchmark.
- Impact: limited to the separate chartbench debug APK. It is not a dependency of `:app` (`spike/chartbench/build.gradle.kts:3`), has no `INTERNET` permission (`AndroidManifest.xml:4`), and loads only a bundled local asset. The main FOT app is not exposed to this activity.
- Proposed correction: clamp `bars` to a safe range, disable `allowFileAccess` and the JS bridge if not required, and never distribute the chartbench APK as a production build. Keep it debug/test-only.

### SEC-02 — No size limit on pasted template JSON or local history growth (Low)

- Exact files and lines: `feature/workspace/src/main/java/com/fot/feature/workspace/terminal/ChartTemplatesScreen.kt:162-170` (unbounded import text field), `core/charts/src/main/kotlin/com/fot/core/charts/template/ChartTemplates.kt:707-711` (decode of full input), `core/autonomous/src/main/kotlin/com/fot/core/autonomous/template/TemplateOs.kt:99-100,260-299` (unbounded history/drafts; full rewrite). Also see `07_PERFORMANCE_AUDIT.md` PERF-03.
- Reproduction: paste a very large JSON template string or repeatedly edit a template. Parsing and in-memory history grow with input size.
- Root cause: no maximum input length or history cap.
- Impact: memory pressure or UI stall; no code execution or file path traversal found. Severity Low because input is user-initiated and local.
- Proposed correction: enforce a maximum import size (for example 256 KiB) with a validation error; cap history snapshots and draft count; add rejection tests.

### SEC-03 — Installation identity metadata write deletes the old file before rename (Low; availability/integrity)

- Exact files and lines: `core/security/src/main/java/com/fot/core/security/InstallIdentity.kt:47-56` (`temp.writeText`; line 51 deletes existing `file` before line 52 rename).
- Reproduction: simulate process death or IO error after line 51 and before rename completes. The old metadata is gone and the temp file may remain. Next start returns `INSTALL_IDENTITY_METADATA_MISSING` and requires local data reset (`InstallIdentity.kt:114-124`).
- Root cause: delete-then-rename instead of atomic replace.
- Impact: fail-closed identity loss on a crash window during identity rewrite; no secret exposure. Key never leaves Keystore.
- Proposed correction: use `Files.move(temp, file, REPLACE_EXISTING, ATOMIC_MOVE)` with fallback, matching `JsonFileStore.replaceFile`. Add a write/read test.

### SEC-04 — Dependency vulnerability status is not audited (Informational / NOT VERIFIED)

- Exact files and lines: `gradle/libs.versions.toml:1-25`; `app/build.gradle.kts`; root `build.gradle.kts`. No dependency-check task, no `verification-metadata.xml`, no lockfiles.
- Root cause: project has no software-composition analysis step.
- Impact: cannot claim “no known dependency vulnerabilities”. Need an approved advisory scan in CI or local run with network access.
- Proposed correction: run a dependency vulnerability scanner in CI with an approved policy; record results. Do not invent CVE status here.

## 4. Threat model boundary and limitations

- **Backend, broker, market data and external AI**: NOT CONFIGURED. No real credentials, no live trading, no real-money order path exists.
- **Data at rest**: JSON files under app-private files dir are unencrypted. This is documented in P2.2.1 limitations and is acceptable for synthetic research data only; do not store real credentials there.
- **APK inspection**: NOT VERIFIED in this audit. No secrets were found in source, but a binary APK scan (for example `strings`/secret scanner) must be run on the built artifact by the main verification pass.
- **Dependency advisories**: NOT VERIFIED (SEC-04).
- **Device security / Keystore hardware backing**: NOT TESTED on real device (no device/emulator). Robolectric cannot prove Android Keystore hardware behavior.

No code or test files were changed by this auditor.

## 5. P2.2.2 closure status (Phase J)

- **APK secret scan performed:** both `app-debug.apk` and `chartbench-debug.apk` were scanned across DEX, XML, JSON, properties, text, native and asset entries for high-confidence credential patterns. Result: **0 high-confidence secret hits**. Generic Compose class names containing `Password` were false positives.
- **Source scan:** only deliberate test fixture strings for private-key redaction tests were found (`OutboxRepositoryTest.kt`, `LogRedactorTest.kt`). No real credentials or keys are in the repository or built APKs.
- `SEC-01` chartbench exported activity/WebView JS bridge: **ACCEPTED LIMITATION** (separate debug spike only).
- `SEC-02` unbounded template import and history: **ACCEPTED LIMITATION** (Low).
- `SEC-03` non-atomic installation identity metadata write: **ACCEPTED LIMITATION** (Low).
- `SEC-04` dependency vulnerability status: **NOT VERIFIED** — no scanner exists in the repository; no CVE claim is made.
- **Device security and Keystore hardware backing:** **NOT TESTED — BLOCKED** (no device/emulator).
- No login screen, live brokerage, real-money execution or external AI provider was added. No secrets appear in logs, docs, commits or APKs.
- `git diff --check` passed; all delivery guard scans passed.

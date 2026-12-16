# FOT P2.2.2.1 — Security and Dependency Audit

Date: 2026-12-16
Branch: `audit/p2-2-2-1-final-acceptance`
Base: `bf39abff9f984775a1483019c0848ae1ec69974d`

## 1. Application security posture

| Control | Observed state | Status |
|---|---|---|
| Permissions | `app` manifest requests only `android.permission.INTERNET`. No location, SMS, contacts, storage or notification permission. | VERIFIED |
| Cleartext traffic | `android:usesCleartextTraffic="false"` and `network_security_config.xml` sets `cleartextTrafficPermitted="false"`. | VERIFIED |
| Trust anchors | `network_security_config.xml` trusts only `system` certificates. No user CA trust, no custom pinning. | VERIFIED |
| Backup / transfer | `allowBackup="true"` with `backup_rules.xml` and `data_extraction_rules.xml` excluding `root`, `file`, `database`, `sharedpref` and `external` for cloud backup and device transfer. | VERIFIED |
| Exported components | Only `.MainActivity` is exported, with `MAIN`/`LAUNCHER` intent filter. The `androidx.startup` provider is `exported="false"`. | VERIFIED |
| Offline debuggable-only chart spike | `spike:chartbench` is a debug-only offline WebView/chart experiment. It has no `INTERNET` permission, `usesCleartextTraffic="false"`, `allowBackup="false"`, and one exported launcher activity. | ACCEPTED LIMITATION (SEC-01, Low; debug-only, not shipped in `app`) |
| App-private data | Paper session, terminal state and experimental data are stored in app-private files (`/data/data/com.fot.app/files/...`) and app-private storage. No external storage write was added. | VERIFIED |
| Installation identity write | `InstallIdentity` writes a temp file, then uses `Files.move(..., ATOMIC_MOVE)` with `REPLACE_EXISTING` fallback and cleans temp files. No delete-before-rename window. | FIXED AND TESTED (P2221-06) |
| Unsafe file overwrite | `JsonFileStore` and `ChartTemplates` quarantine corrupt/unreadable data to `.corrupt-*` backups and block writes on unsupported/newer schema or backup failure. | FIXED AND TESTED (P2221-02, P2221-05) |
| Template import bound | `MAX_IMPORT_CHARS = 256 * 1024`; larger imports return `IMPORT_TOO_LARGE` without changing the library. | FIXED AND TESTED (P2221-05) |
| Live brokerage / external AI / forbidden providers | No live order path, no brokerage SDK, no external AI provider configuration and no Dukascopy/OpenRouter/VectorBT/Bitfinex/Vibe-Trading integration. APK string check found only 3 explanatory UI strings that state Dukascopy is BLOCKED pending a written licence or no provider is selected; no such integration code exists. | VERIFIED |
| Secrets in build artifacts | Final debug APK (`app-debug.apk`, 196 entries) and chartbench APK (139 entries): 0 secret-token hits. Checked patterns: AWS access key, GCP API key, OpenAI-style key, GitHub PAT, Slack token, PEM/PKCS private-key blocks, JWT and forbidden-provider names. | VERIFIED |
| Private-key fixtures in source | Source tests contain deliberate private-key test fixtures. They are test-only and were not found in the APKs. | VERIFIED |

### Secret scan details

- App APK: 25,408,650 bytes; SHA-256 `e5b5b5f2eab5b5d6264a55618269d43104d7975d0a9bebbc50c66ed91eca06dc`; 196 entries; 0 credential hits; 3 expected `Dukascopy` UI-string hits (all state blocked/not selected).
- Chartbench APK: 12,853,501 bytes; SHA-256 `2334696b93837b87f0ed2c57d10cbc26f9cae5b2f91fbe4cd4d5a05cb43db312`; 139 entries; 0 credential hits.

## 2. Dependency inventory and SBOM

| Artifact | Content | Notes |
|---|---|---|
| `dependency_inventory_app_runtime.txt` | 81 external runtime coordinates for `app` and `spike:chartbench` | Runtime scan input. |
| `dependency_inventory_all_resolved.txt` | 584 lines: 573 external coordinates and 11 internal modules across all resolved configurations and build plugins | Full-toolchain scan input. |
| `sbom_app_runtime.cdx.json` | CycloneDX 1.6, 80 components | One runtime coordinate (`com.github.PhilJay:MPAndroidChart`) has an uppercase Maven group and fails PURL parsing; it is still covered by the 81-package OSV runtime lockfile scan. |
| `osv_runtime_results.json` | OSV-Scanner output for the runtime set | 81 packages, 0 vulnerabilities. |
| `osv_all_resolved_results.json` | OSV-Scanner output for all resolved configurations | 573 packages, 107 advisory records (56 unique IDs) in 17 tooling packages. |

Scanner: OSV-Scanner v2.7.1, binary SHA-256 `fb7dab19a8bd9bbe5c3189f09d4b7ee1820c9553a23bac202648a56efd2f6ee8`.

## 3. OSV scan results

### 3.1 App runtime dependency set

- **81 packages scanned, 0 vulnerabilities, 0 advisory records.**
- Clean.

### 3.2 Full resolved toolchain and build/test configurations

- **573 packages scanned. 107 advisory records (56 unique advisory IDs) in 29 package/configuration result records covering 17 unique packages.**
- Unique IDs by OSV `database_specific.severity`: 2 LOW, 28 MODERATE, 23 HIGH, 3 CRITICAL. Record-weighted counts (a package can appear in more than one configuration): 4 LOW, 49 MODERATE, 47 HIGH, 7 CRITICAL.
- Affected unique packages are build/test-tooling packages only (for example Guava, Netty, BouncyCastle, protobuf, commons-compress, jose4j, jdom2, OpenTelemetry API, Kotlin Gradle plugin). **None of these 17 packages overlaps the 81-package app runtime set.**
- The full-toolchain scan is **NOT clean**. It is not a shipped-runtime vulnerability result. No dependency upgrades were made in this acceptance pass because that would be a broad toolchain change outside the verified P2.2.2.1 scope and would require a full regression and CI pass.

## 4. Security findings and limits

- **FIXED AND TESTED:** P2221-02 (corrupt store quarantine and schema write blocking), P2221-05 (template backup/schema blocking and import cap), P2221-06 (atomic install identity replacement), P2221-07 (persistence warning honesty), P2221-08 (main-thread state publication).
- **ACCEPTED LIMITATION (SEC-01, Low):** the debug-only chartbench module has an exported launcher activity. It has no network permission and is not part of the `app` APK.
- **ACCEPTED LIMITATION:** this validation used debug APKs. Release signing, R8/ProGuard shrinking and release manifest behavior were not validated.
- **ACCEPTED LIMITATION:** no certificate pinning is configured; TLS uses system trust anchors. No live provider is configured in this phase.
- **NOT TESTED:** dynamic instrumentation, rooted-device checks, network interception against a live provider (no live provider exists), and multi-user/work-profile storage isolation.
- **OPEN FOR HUMAN REVIEW:** advisory remediation for the 17 build/test-tooling packages in the full-toolchain scan. They are outside the shipped app runtime; the runtime scan is clean.

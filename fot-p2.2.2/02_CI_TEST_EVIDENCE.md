# FOT P2.2.2 — CI and Test Evidence

Date: 2026-12-16
Branch: `audit/p2-2-2-final-integration-closure`
Base SHA: `2f1f26eef188b9e62f0ac0dc35135ba260f22419`

## Environment

- JDK 21: `/tmp/tools/jdk21`
- Android SDK: `/tmp/tools/android-sdk`
- Gradle user home: `/tmp/gradle-home`
- Local Android SDK contents: `build-tools`, `cmdline-tools`, `licenses`, `platform-tools`, `platforms`.
- Missing for device work: no connected device, no `emulator` binary, no `system-images`, no AVD.

## Canonical `main` CI before this phase

- GitHub Actions run `49872038200` on `main` at `2f1f26e`: **success**.
- URL: https://github.com/hamahasan441-png/FOT/actions/runs/49872038200

## Local Phase C run on the branch

### Full unit, Room, persistence, outbox, API, security, engine, controller, template and UI tests

Command:

```bash
export JAVA_HOME=/tmp/tools/jdk21 ANDROID_HOME=/tmp/tools/android-sdk GRADLE_USER_HOME=/tmp/gradle-home
rm -rf app/build/test-results app/build/reports/tests core/*/build/test-results core/*/build/reports/tests feature/*/build/test-results feature/*/build/reports/tests
./gradlew testDebugUnitTest :core:autonomous:test :core:common:test :core:model:test :core:charts:test :core:indicators:test :core:strategy:test :core:marketdata:test :core:intelligence:test :core:fixtures:test :core:network:test --no-build-cache --console=plain
```

Result: **BUILD SUCCESSFUL**, exit code `0`. Tests executed from new XML reports, not from cache.

| Module | Tests | Passed | Failed | Errors | Skipped |
|---|---:|---:|---:|---:|---:|
| `app` | 125 | 125 | 0 | 0 | 0 |
| `core/autonomous` | 85 | 85 | 0 | 0 | 0 |
| `core/charts` | 25 | 25 | 0 | 0 | 0 |
| `core/common` | 8 | 8 | 0 | 0 | 0 |
| `core/database` | 25 | 25 | 0 | 0 | 0 |
| `core/designsystem` | 6 | 6 | 0 | 0 | 0 |
| `core/indicators` | 20 | 20 | 0 | 0 | 0 |
| `core/intelligence` | 38 | 38 | 0 | 0 | 0 |
| `core/marketdata` | 27 | 27 | 0 | 0 | 0 |
| `core/network` | 14 | 14 | 0 | 0 | 0 |
| `core/security` | 17 | 17 | 0 | 0 | 0 |
| `core/strategy` | 54 | 54 | 0 | 0 | 0 |
| **Total** | **444** | **444** | **0** | **0** | **0** |

`core:model`, `core:fixtures` and `spike:chartbench` returned `NO-SOURCE` for unit tests. Their classes compile as part of the build.

Test categories covered by this run include:
- room migration and database tests (`core/database`)
- outbox and API tests (`core/network`, `core/database`)
- security and log redactor tests (`core/security`, `core/common`)
- indicator, strategy, market-data, intelligence and autonomous engine tests
- chart template and Template OS tests
- navigation, Compose UI, terminal, controller, paper, replay, backtest, walk-forward and learning tests
- new regression tests listed in `09_FIXES_AND_REGRESSIONS.md`

### Debug APK assembly

Command:

```bash
./gradlew :app:assembleDebug :spike:chartbench:assembleDebug --console=plain
```

Result: **BUILD SUCCESSFUL**, exit code `0`.

| APK | Size (bytes) | SHA-256 |
|---|---:|---|
| `app/build/outputs/apk/debug/app-debug.apk` | 25,007,519 | `1c42e6b5a6517589692ca34fd0b5c56e39c8458ea1384b332cd577a5d93da11f` |
| `spike/chartbench/build/outputs/apk/debug/chartbench-debug.apk` | 12,852,793 | `bbd5519b55e1fb53b823e2eea94adf59fab1e5fd14da9ab5433316bf5789baff` |

### Android lint

Command:

```bash
./gradlew :app:lintDebug --console=plain
```

Result: **BUILD SUCCESSFUL**, exit code `0`. Report: `app/build/reports/lint-results-debug.html` and `.txt`.
Counts: **0 errors, 29 warnings**.

### Roborazzi rendered screenshots (Robolectric, not real device)

Command:

```bash
./gradlew :app:recordRoborazziDebug --tests '*ScreenshotsTest*' --console=plain
```

Result: **BUILD SUCCESSFUL**, exit code `0`, no tracked screenshot files changed. These are JVM/Robolectric renders. They are **not** real-device screenshots.

### Delivery guards and artifact verifiers

All commands returned exit code `0`:

| Command | Exit |
|---|---:|
| `python3 tools/phase2/scan_phase2.py` | 0 |
| `python3 tools/phase21/scan_phase21.py` | 0 |
| `python3 tools/phase22/scan_phase22.py` | 0 |
| `python3 tools/phase2/verify_artifacts.py` | 0 |
| `python3 tools/phase21/verify_artifacts.py` | 0 |
| `python3 tools/phase22/verify_artifacts.py` | 0 |
| `python3 fot-p1/tools/validate_p1.py` | 0 |

### APK and source secret scan

- Command scanned DEX, XML, JSON, properties, text, native and asset entries in both APKs for high-confidence credential patterns (`AKIA...`, `ghp_...`, `sk-...`, private key headers, `AIza...`, quoted key/token/secret assignments).
- Result: **0 high-confidence secret hits** in both APKs.
- Source grep found only two test fixtures that deliberately contain a private-key header string for redaction/outbox tests (`OutboxRepositoryTest.kt`, `LogRedactorTest.kt`). These are not credentials.
- Generic Compose class names containing `Password` (for example `PasswordKt`) appear in DEX and are false positives, not secrets.

### Device tests

- No emulator or physical device exists.
- `adb devices -l` returned an empty device list.
- All device-dependent tests in `06_DEVICE_VALIDATION.md` are **NOT TESTED — BLOCKED**.
- Device screenshots, rotation, process-death, memory and frame-timing results are **NOT TESTED**.

## Branch CI and PR

- This branch must pass the repository workflow after push. The PR description records the exact final commit SHA and the GitHub Actions run for that SHA.
- No merge is performed by this work. Human review is required.

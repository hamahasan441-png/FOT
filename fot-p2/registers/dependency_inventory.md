# Phase 2 — Dependency and Licence Inventory

Canonical versions live in `gradle/libs.versions.toml`. This register summarizes what is shipped in `:app`, what is test/build-only, and what exists only in the non-shipped spike.

## Shipped in `:app` (production debug APK)

| Dependency | Version | Licence | Used by | Purpose |
|---|---|---|---|---|
| Kotlin stdlib / kotlinx-coroutines | 2.2.21 / 1.10.2 | Apache-2.0 | all Kotlin modules | Language runtime, coroutines |
| kotlinx-serialization-json | 1.9.0 | Apache-2.0 | `:core:network`, `:core:security` | JSON DTO serialization |
| AndroidX Core KTX | 1.17.0 | Apache-2.0 | `:app`, `:core:*`, `:feature:*` | Android KTX |
| AndroidX Activity Compose | 1.12.4 | Apache-2.0 | `:app` | `ComponentActivity.setContent` |
| AndroidX Lifecycle (runtime-compose, viewmodel-ktx, viewmodel-compose) | 2.9.4 | Apache-2.0 | `:app` | ViewModel + lifecycle-aware state |
| AndroidX Navigation Compose | 2.9.6 | Apache-2.0 | `:app` | `NavHost` for 26 routes |
| Jetpack Compose BOM (ui, ui-graphics, foundation, material3, material-icons-extended, tooling-preview) | 2025.12.01 | Apache-2.0 | `:app`, `:core:designsystem`, `:feature:*` | UI toolkit + design system |
| AndroidX Room (runtime, ktx) + KSP compiler | 2.8.5 / KSP 2.2.21-2.0.5 | Apache-2.0 | `:core:database` | Local DB v2, DAOs, schema export |
| AndroidX DataStore Preferences | 1.2.1 | Apache-2.0 | `:core:database` | Non-secret preferences |
| AndroidX WorkManager (work-runtime-ktx) | 2.11.2 | Apache-2.0 | `:core:database` | `OutboxWorker` periodic work |
| OkHttp + Retrofit + converter-kotlinx-serialization | 4.12.0 / 2.12.0 | Apache-2.0 | `:core:network` | TLS-only API client (lazy, never called in Phase 2) |
| AndroidX Compose Material Icons Extended | via BOM | Apache-2.0 | `:core:designsystem` | Icons |
| FOT fonts: Space Grotesk, Inter, JetBrains Mono (variable TTF) | bundled | SIL Open Font License 1.1 | `:core:designsystem` | Typography (licence texts in `core/designsystem/src/main/assets/licenses/`) |

No broker SDK, market-data SDK, AI provider SDK, analytics SDK, crash-reporting SDK, ads SDK or payment SDK is shipped. No chart library is shipped (renderer-neutral Canvas preview only).

## Build / test only (not shipped)

| Dependency | Version | Licence | Purpose |
|---|---|---|---|
| Android Gradle Plugin / Gradle wrapper | 8.13.2 / 8.14.9 | Apache-2.0 | Build |
| KSP | 2.2.21-2.0.5 | Apache-2.0 | Room codegen |
| Roborazzi plugin + roborazzi/roborazzi-compose | 1.82.0 | Apache-2.0 | Screenshot recording (Robolectric renders) |
| Robolectric | 4.16.1 | MIT | JVM Android runtime for tests/screenshots |
| JUnit 4 | 4.13.2 | EPL-1.0 | Unit tests |
| AndroidX Test Ext JUnit / Espresso Core | 1.3.0 / 3.7.0 | Apache-2.0 | Test libraries (espresso declared in catalog; instrumented tests not written in Phase 2) |
| Compose UI Test JUnit4 / Manifest | via BOM | Apache-2.0 | Compose UI tests |
| Room Testing | 2.8.5 | Apache-2.0 | Migration test helper |
| WorkManager Testing | 2.11.2 | Apache-2.0 | Outbox worker tests |
| okhttp-tls / MockWebServer / logging-interceptor | 4.12.0 | Apache-2.0 | TLS contract tests |
| kotlinx-coroutines-test / Turbine | 1.10.2 / 1.2.1 | Apache-2.0 | Coroutine/Flow tests |

## Spike only (`:spike:chartbench`, not a dependency of `:app`)

| Dependency | Version | Licence | Source | Notes |
|---|---|---|---|---|
| Vico `com.patrykandpatrick.vico:compose-m3` | 3.2.3 | Apache-2.0 | Maven Central | 3.4.0/3.3.x require compileSdk 37 and were rejected by AAR metadata check against the verified baseline |
| MPAndroidChart `com.github.PhilJay:MPAndroidChart` | v3.1.0 | Apache-2.0 | JitPack (`includeGroup("com.github.PhilJay")` only) | Low release cadence; v4.x line must be verified before approval |
| TradingView Lightweight Charts standalone JS | 5.4.0 (199,981 bytes) | Apache-2.0 | Bundled offline asset (`spike/chartbench/src/main/assets/lightweight-charts/`) + `LICENSE.txt` | No network permission in spike manifest |
| SciChart Android | — | Commercial | Not downloaded | NOT TESTED; no licence purchased |

## Licence review summary

- All shipped dependencies use Apache-2.0 or SIL OFL 1.1; test-only EPL-1.0 (JUnit 4) is not distributed in the app.
- Apache-2.0 obligations: include licence/notice text where required; third-party notices are bundled in `app/src/main/assets/licenses/THIRD_PARTY_NOTICES.md` and font OFL texts in `:core:designsystem` assets.
- No GPL/AGPL/SSPL/commercial-only code is present in shipped modules.
- Supply-chain note: JitPack is configured with a content filter limited to `com.github.PhilJay`; no other artifact is resolved from JitPack.

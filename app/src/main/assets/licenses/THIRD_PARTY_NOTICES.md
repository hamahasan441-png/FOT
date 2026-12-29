# FOT — Third-party notices (Phase 2 foundation)

FOT Phase 2 uses only open-source components with permissive licences. No paid, trial or
commercial-only dependency is included in the app module. Dependency versions are pinned in
`gradle/libs.versions.toml`; the CI dependency inventory is in `fot-p2/registers/dependency_inventory.md`.

| Component | Version | Licence | Use in Phase 2 |
|---|---|---|---|
| Kotlin / kotlinx.coroutines / kotlinx.serialization | 2.2.21 / 1.10.2 / 1.9.0 | Apache-2.0 | Language, coroutines, JSON |
| Android Gradle Plugin, Gradle | 8.13.2, 8.14.9 | Apache-2.0 | Build tooling (not shipped) |
| AndroidX Core, Activity, Lifecycle, Navigation | 1.17.0, 1.12.4, 2.9.4, 2.9.6 | Apache-2.0 | App shell, navigation, lifecycle |
| Jetpack Compose (BOM), Material 3, Material Icons Extended | 2025.12.01 | Apache-2.0 | UI toolkit, design system |
| Room, DataStore, WorkManager | 2.8.5, 1.2.1, 2.11.2 | Apache-2.0 | Persistence, preferences, outbox worker |
| OkHttp, Retrofit, okhttp-tls (tests) | 4.12.0, 2.12.0 | Apache-2.0 | TLS-only API client, contract tests |
| XZ for Java (`org.tukaani:xz`) | 1.13 | 0BSD | Unpacks LZMA data of BI5 files that the owner imports |
| LiteRT-LM (`litertlm-android`) | 0.19.1 | Apache-2.0 | Runs the model file that the owner imports, on the phone. The notices of the code inside it are in `licenses/LITERT-LM-NOTICES.txt` |
| Gson | 2.14.0 | Apache-2.0 | JSON for LiteRT-LM |
| Space Grotesk | variable TTF | SIL Open Font License 1.1 | Display / numeric headings |
| Inter | variable TTF | SIL Open Font License 1.1 | UI body text |
| JetBrains Mono | variable TTF | SIL Open Font License 1.1 | Tabular numerics |
| JUnit 4 | 4.13.2 | Eclipse Public License 1.0 | Unit tests (not shipped) |
| Robolectric, Roborazzi | 4.16.1, 1.82.0 | MIT, Apache-2.0 | JVM UI tests, screenshots (not shipped) |
| AndroidX Benchmark (Macrobenchmark), ProfileInstaller, Metrics Performance (JankStats), Tracing KTX | 1.5.0, 1.4.1, 1.0.0, 1.1.0 | Apache-2.0 | V5 G02 performance harness: Macrobenchmark journeys in `:benchmark` (not shipped), baseline profiles, JankStats (debug only) and debug/benchmark tracing (no release tracing) |
| AndroidX Test Runner, UI Automator | 1.7.0, 2.4.0 | Apache-2.0 | V5 G02 benchmark journey automation (test only, not shipped) |
| Vico | 3.2.3 | Apache-2.0 | Chart spike candidate only (spike module, not shipped). Vico 3.4.0 is excluded: its AAR requires compileSdk 37. |
| MPAndroidChart | 3.1.0 (JitPack) | Apache-2.0 | Chart spike candidate only (spike module, not shipped) |
| TradingView Lightweight Charts | 5.4.0 | Apache-2.0 | Chart spike candidate only (spike asset, not shipped) |

Font licence texts are bundled in the design-system assets (`core/designsystem/src/main/assets/licenses/`).

Not used: SciChart (commercial licence not purchased, NOT TESTED), any paid market-data SDK,
any broker SDK, any SDK of an AI provider, any analytics/crash SDK. All are UNDECIDED or out of scope.

FOT ships no AI model. A model file that the owner imports has its own licence; LFM3-1.7B comes under the
LFM Open License v1.0 of Liquid AI.

No dependency grants live trading, broker connectivity or market-data ingestion in Phase 2.

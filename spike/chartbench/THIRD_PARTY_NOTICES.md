# Chart renderer spike — third-party notices

This `:spike:chartbench` application is a Phase 2 technical-evaluation harness and is **not** part of the shipped `:app` module. It is not a renderer selection: D13-05 remains UNDECIDED.

| Component | Version used | Licence | Distribution | Notes |
|---|---|---|---|---|
| Vico (`com.patrykandpatrick.vico:compose-m3`) | 3.2.3 | Apache-2.0 | Maven Central | 3.3.0+/3.4.0 require compileSdk 37 and are outside the verified compileSdk 36 baseline; 3.2.3 is the latest compatible release evaluated in the harness. |
| MPAndroidChart (`com.github.PhilJay:MPAndroidChart`) | v3.1.0 | Apache-2.0 | JitPack (group-scoped repository in `settings.gradle.kts`) | Upstream has low release cadence (v3.1.0 tag; P1 notes a v4.0.1 line — verify coordinates/maintenance before any approval). |
| TradingView Lightweight Charts | 5.4.0 (standalone production JS, 199,981 bytes) | Apache-2.0 | Bundled offline asset under `src/main/assets/lightweight-charts/`; licence text alongside | Rendered inside a local-asset `WebView`; no network permission in the spike. |
| SciChart Android | — | Commercial | Not downloaded, not purchased | NOT TESTED — no licence purchased and no budget approval. |

The 199,981-byte Lightweight Charts standalone bundle is unmodified from the `lightweight-charts@5.4.0` npm package (`dist/lightweight-charts.standalone.production.js`), fetched from unpkg; its `LICENSE.txt` (Apache-2.0) is stored next to the bundle.

FOT production modules under `:app`, `:core:*` and `:feature:*` do **not** depend on any of these libraries; charts in the app shell use the renderer-neutral Canvas preview (`:core:charts` + `:core:designsystem`).

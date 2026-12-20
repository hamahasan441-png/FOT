# Known Limitations (P2.3.1)

## Data and market integration

1. **No live market data in the app.** The institutional terminal uses the deterministic synthetic demo fixture (explicitly labelled SYNTHETIC/DEGRADED). Live Crypto/Forex feeds, credentials and entitlements are NOT CONFIGURED / NOT TESTED.
2. **No trade events or book snapshots in demo.** Footprint in demo is a labelled OHLCV VOLUME approximation (not Bid×Ask, no delta/imbalances); delta/CVD/order flow classification is UNAVAILABLE; DOM, historical heatmap and Time & Sales are UNAVAILABLE. No aggressor, Big Trade, depth or T&S data is invented. *V5 H03 update:* imported tick, trade or quote datasets (H01 catalog) can now be replayed event by event through footprint, big trade, profile and liquidity heat (`core/p23/quant/replay/`). Each layer is gated by what the dataset holds: GENUINE footprint only with provider aggressor side, INFERRED (tick rule) without it, APPROXIMATED from quotes only, UNAVAILABLE otherwise. The demo fixture is unchanged, and no replay UI exists yet (W06).
3. **Forex Big Trade is proxy only.** `FOREX_PROXY_MODE` uses uncollapsed bar/tick pressure and is not institutional trade detection; Forex tick volume is not centralized global Forex volume.
4. **Crypto Big Trade is unavailable without provider-flagged trades.** `VERIFIED_TRADE_MODE` requires genuine trade events with provider aggressor side; no live venue tape is connected.
5. **Dukascopy network historical ingestion is BLOCKED** by license/EULA confirmation; JForex SDK adapter gate exists but SDK jar and credentials are NOT CONFIGURED and runtime connection NOT TESTED.
6. **Bitfinex adapter is unit-verified only** against mocks; live public connectivity is NOT TESTED and not wired into the Android app.
7. **VectorBT numerical parity is INCONCLUSIVE**; real vectorbt library run is NOT CONFIGURED / NOT TESTED. Only deterministic translation/comparator/worker-contract tests pass.

## Research and strategy

8. **Synthetic research results are diagnostics only.** Ablation/walk-forward/backtest verdicts on demo data are INCONCLUSIVE; no edge, profitability or statistical significance is claimed. Costs are explicit simulation assumptions, not observed venue spread/commission/slippage.
9. **Point-in-time Profile B selection** is recomputed per replay step in the UI retrospective view; hysteresis state is carried in dedicated replay/research tests and backtests. The UI chart layer is derived from the cached point-in-time step; very long histories are recomputed on demand rather than incrementally in the UI.
10. **OHLCV intrabar ambiguity** cannot be resolved without tick data; VectorBT parity and backtests report limitations. Profile/footprint distributions from OHLCV are approximations with explicit labels.
11. **Big Trade threshold model** is robust but sample-size dependent; absorption stays a hypothesis unless independent evidence exists; no guarantee of institutional intent.

## UI/UX and performance

12. **No on-device testing.** No Android emulator/device was available: touch, multi-touch pinch/drag, keyboard navigation, real GPU frame time, memory/CPU/battery and instrumentation tests are NOT TESTED. Screenshots are Robolectric JVM renders.
13. **R8 minification is disabled** in existing project Gradle config; R8 shrinking validation is NOT CONFIGURED. Release APK is unsigned (`app-release-unsigned.apk`).
14. **JVM performance numbers are not device frame times.** Incremental profile probe shows 1,318 updates/s on JVM; mobile performance is NOT TESTED.
15. **Master Trader action gating is stricter now:** paper entry requires both a valid traditional setup and institutional `ENTER_PAPER` with Risk PASS; with demo OHLCV/synthetic data it will usually be WAIT/ABSTAIN, which is intended fail-closed behaviour.
16. **AI is NOT CONFIGURED** (no OpenRouter key); model confidence is absent and never required. Gateway hardening tests use local mocks; live OpenRouter connectivity is NOT TESTED.
17. **Existing UI coverage** for old suites was targeted (P22/P23 UI + small-height chart); the entire repository test matrix and full lint were not re-run locally. CI will run its configured jobs after push.

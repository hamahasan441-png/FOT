# Phase 2.1 — Known Limitations and Decision Register Status

## 1. Decision register (D13)

All 20 D13 decisions remain **UNDECIDED** in `fot-p1/registers/decision_register.json` (verified by `tools/phase21/scan_phase21.py` and `tools/phase2/scan_phase2.py`). No P2.1 work changes a D13 status.

Decisions that directly bound P2.1 scope:

| Decision | Status | Effect on P2.1 |
|---|---|---|
| D13-03 / D13-04 (market data providers / licences) | UNDECIDED | Only the deterministic synthetic provider is active. Live providers, licences and entitlements are NOT CONFIGURED; `NotConfiguredLiveProvider` returns `LIVE_DATA_NOT_CONFIGURED`; feed switch to an unconfigured feed is rejected. |
| D13-05 (chart renderer) | UNDECIDED | Rendering uses Compose `Canvas` + pure-Kotlin `ChartEngine`; no renderer dependency chosen; P2 spike app untouched; on-device performance NOT TESTED. |
| D13-06 / D13-07 (AI providers / model policy) | UNDECIDED | No external AI calls, keys or model decisions. `DeterministicEngine` runs local deterministic rules only; roles report `RAN_RULES`/`SKIPPED_NO_DATA`/`NOT_CONFIGURED`; output is marked demo-only and not live-actionable. |
| D13-08 / D13-09 (backend / cloud sync) | UNDECIDED | No backend sync, accounts or attestation. Template/session persistence is local JSON under `filesDir/fot`. |

## 2. Explicit NOT CONFIGURED surfaces

- Live market data feed (header fact “Live data: NOT CONFIGURED”; pane/feed badge shows `SYNTHETIC DEMO FEED`).
- Broker connectivity / real order execution: absent; Virtual Positions panel is an explicit empty state stating order placement is not enabled and live trading is permanently out of scope; Trade Planning is virtual/paper review only.
- External order-flow/footprint/L2/depth/delta data: capabilities shown as `NOT AVAILABLE` (data absent) or `NOT CONFIGURED` (no licensed provider); only OHLCV session-volume-profile approximation is available.
- External AI model providers: AI panel states “Deterministic local rules (no AI model, no external provider)”; role status shows local rules / NOT CONFIGURED.
- Economic calendar / news / market events feed: Market Events panel states NOT CONFIGURED and generates no fake events.
- Production backend registration/attestation, Play signing/release: unchanged from P2 (not configured).

## 3. NOT TESTED (environment limits)

- **No emulator, system image or physical device** exists in this environment. APK install/launch, hardware rendering, multi-touch gestures (pan/pinch), foldable/multi-window layouts, TalkBack, font scaling and device performance are NOT TESTED.
- **On-device chart benchmarks NOT TESTED** (no latency/FPS/memory numbers claimed).
- **No instrumented (`androidTest`) suite** was added or run.
- Robolectric + Roborazzi renders are JVM-native-graphics renders (phone 412×915dp xhdpi; tablet 1280×800dp mdpi), not device screenshots.

## 4. Functional / visual limitations

- **Annotation density:** when many AI/SMC/risk layers are enabled together on a narrow chart, level labels can crowd or overlap. Default visibility keeps AI/SMC/strategy/risk/events layers OFF; users can toggle layers individually. P2.1 screenshots enable a representative subset.
- **Chart interaction scope:** tap crosshair/select, pan, zoom and drawing placement are implemented; pinch zoom is via transform gestures; no long-press context menus, no drag-handle editing on canvas (nudge/buttons handle edits), no indicator drag-to-reorder beyond layer order.
- **Replay:** step-back control only (no forward play/autoplay in this phase); replay truncates candles and recomputes deterministic analysis; future bars are hidden.
- **Workspace compact mode:** panel tabs and chart alternate in a bounded region; panel content scrolls internally (210dp panel height), so long panel content requires scrolling.
- **Header toolbars on phone:** symbol/timeframe/action rows are horizontally scrollable; some items (e.g., 1m chip, Immersive) are off-screen until scrolled — expected for 412dp width.
- **Template import/export:** JSON schema v1, unknown fields rejected on import; only local export panel (text) — no file picker/share sheet in this phase.
- **Strategy persistence:** custom strategies and DRAFT versions are held in the controller/session; no separate strategy file repository beyond session persistence. Promotion is blocked in demo.
- **AI analysis:** deterministic rule-based illustration only, uncalibrated probabilities/confidence, no model inference; it is not advice or evidence of future performance.
- **Market data storage:** file-backed JSON candle store; no Room schema change in P2.1; no real provider adapters.
- **Tests:** `TerminalUiTest.templateScreen...` scrolls the template screen with swipe gestures because `performScrollToNode` does not bring zero-bounds off-screen nodes into view under Robolectric; test-only helper, no production impact.
- **Screenshots:** P2 shell capture names were renamed to `shell_phone_chart_terminal` / `tablet_shell_chart_terminal` to reflect the new chart-first start; P2 visual artifacts under `fot-p2/` are preserved unchanged.
- **Fixture timestamps:** synthetic series use a fixed as-of timestamp (2026-12-14 00:00 UTC in demo labels); screenshots reflect the fixed synthetic fixture, not current market time.

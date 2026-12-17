# UI/UX Design Report

## Direction and tokens

`core/designsystem/theme/FotInstitutionalTheme.kt` defines a unique FOT institutional identity: Deep Obsidian `#07090C`, Graphite `#101419`, Charcoal `#171C22`, raised charcoal, Soft White `#E9EDF2`, Cool Grey `#9AA6B2`, muted grey, hairline borders, and restrained FOT gold `#D4AF37`. Semantic colours: Emerald bullish/PASS, Crimson bearish/BLOCKED, Slate neutral/UNKNOWN, Amber warning/degraded, Blue informational. No neon, heavy glow, gradients or oversized cards.

Typography: sans-serif screen/section/compact labels + monospace price/volume/metric styles with `fontFeatureSettings = "tnum"` for tabular numerals. Spacing/radii/elevation tokens plus `InstitutionalChartPalette`, `dataQuality` visuals and reduced-motion aware `Motion` durations (`effective(baseMs, animationsEnabled)` consults Android `ANIMATOR_DURATION_SCALE`). Existing FOT components (`FotBadge`, `FotButton`, etc.) and `FotTheme` remain the shared library; no separate inconsistent component library was added.

## Screen architecture (chart-first)

- `InstitutionalTerminalScreen` (route `institutional-terminal`) on top of the existing `FotChartPane`; the chart keeps the largest area and all original gestures, crosshair, drawings, chart types, indicators, SMC, scenarios, risk overlays and pan/zoom.
- **Premium top bar**: FOT identity mark, instrument selector (EURUSD/XAUUSD/NAS100/BTCUSD demo universe), market badge (FOREX/CRYPTO), timeframe selector, synthetic/demo feed status, data-quality badge, current session label, workspace selector, overlay/template/settings buttons, side-panel toggle.
- **10 workspaces**: Trading Focus, Footprint, Order Flow, Volume Profile, Big Trade, Liquidity, Master Trader, Strategy Research, Replay, Paper Trading. Wide layout uses a top workspace strip; phone layout uses bottom navigation (Focus, Footprint, Flow, Profile, BigTrade, More) with a modal bottom sheet listing all 10 workspaces and Overlays/Templates/Settings shortcuts.
- **Desktop layout**: chart + draggable resize handle (248–420 dp, double-tap/settings reset) + collapsible analytics panel (default 316 dp). Panel content transitions use restrained fade/slide (140 ms, disabled under reduced motion).
- **Mobile layout**: chart-first vertical split; collapsible analytics bottom panel with handle; expandable chart (toggle icon); gesture-friendly 44 dp+ targets, compact instrument/timeframe controls, wrapped status chips and responsive footprint ladders.
- **Overlay controls**: enable/disable, opacity slider, colour presets, thickness ±, settings summary, per-layer reset, reset all, template defaults reset, user preset save/apply/delete; all persisted in `p2_3_1/institutional_terminal.properties` without touching existing templates/layouts.
- **Templates**: dialog lists all six “Adaptive Dual-HVN + Big Trade Pro” templates (Crypto Full, Crypto Conservative, Forex Full, Forex Proxy, Cross-Market Balanced, Research Ablation Suite) with market/preset/session/expected Big Trade mode/notes; applying preserves user overlay customisations.

## Workspace content

- **Trading Focus**: decision action/risk/data quality, Profile A/B summaries, adaptive selection info, chart layer toggles.
- **Footprint**: mode/quality/approximation notice, delta & imbalance stats, compact bid/price/ask ladder with POC/stacked flags, imbalance controls, Time & Sales status.
- **Order Flow**: classification/note/proxy flag, CVD/delta/aggression, absorption hypotheses with status badges (never confirmed from trades alone), flow hypotheses, Big Trade clusters, DOM/heatmap/T&S status.
- **Volume Profile**: Profile A and B values/windows/reasons/stability/confidence/audit/candidates, confluence calculation and parameter map, histogram.
- **Big Trade**: active mode badge, true-data/proxy flags, threshold model, metrics, clusters/events with interpretation labels or honest unavailable state.
- **Liquidity**: DOM sync/staleness/observed book tables or unavailable state, heatmap frames/walls/hypotheses or unavailable state, sweep events, T&S, market structure metrics.
- **Master Trader**: current hypothesis/scenarios (bullish/bearish/neutral) with conditions and invalidation, evidence, counter-evidence/critique, risk verdict, paper decision, strategy status, run-cycle button, Master Trader report with institutional summary, decision history.
- **Strategy Research**: template info, run A–G ablation + walk-forward, ablation rows A–G with verdict INCONCLUSIVE on synthetic data, walk-forward folds/OOS, adaptive backtest metrics/config hash/data fingerprint, JVM performance probe.
- **Replay**: replay label, enter/exit, step ±1/±5, point-in-time guard, Profile B/audit/structure as-of indices, data-mode provenance notes, reconstruction checklist.
- **Paper Trading**: research/paper-only notice, decision summary, risk checks/reasons, fail-closed ticket request button (enabled only for ENTER_PAPER + Risk PASS), simulated ticket log marked “NO BROKER ORDER”.

## Chart overlays (same engine)

`FotChartPane` draws the optional `InstitutionalChartLayer` inside the existing canvas using `ChartGeometry`: observed DOM heat bands (right edge, only when book snapshots exist), footprint cells (bid left/ask right, POC outline, stacked marker, grey “approx” cells for OHLCV approximation), auto-scaled CVD strip + VWAP, POC/VAH/VAL/HVN/LVN and session levels with compact labels, Big Trade diamonds and hatched PROXY markers, and limited latest structure markers (8). Every overlay respects its enable flag, opacity, colour and thickness. Drawing tools remain the original `DrawingTool` set (horizontal/vertical/trendline/rectangle/Fibonacci/price zone etc.).

## Animations

Short, restrained transitions (workspace 140 ms, panel expand 160 ms, layer updates 120–180 ms, big-trade highlight budget 420 ms, skeleton shimmer 900 ms) with reduced-motion check. No constant pulsing/glowing; animations never gate price updates.

## Verification and gaps

- Screenshots in `fot-p2.3.1/visual/` are genuine Robolectric Compose renders (10 desktop workspaces + 2 phone). Phone and desktop layouts were viewed after rendering; the first phone render had a collapsed chart and was fixed (chart/panel weights) before re-capture.
- No Android emulator/device is available: real-device touch/multi-touch/keyboard/gpu frame behaviour is NOT TESTED.
- Instrument selector/timeframe/chart-type/overlay dialog interactions are covered by Robolectric tests; visual polish beyond screenshots was not exercised on-device.

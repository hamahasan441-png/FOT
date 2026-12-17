# Adaptive Dual-HVN Methodology

Engine: `core/p23/src/main/kotlin/com/fot/core/p23/quant/DualHvnEngine.kt`.

## Selected configuration

- **Profile A**: Active Session / Developing Volume Profile.
- **Profile B**: Adaptive Composite / Adaptive Reference Profile.

## Sessions and DST

`SessionDefinition` / `SessionCalendar` use `java.time.ZoneId` with explicit start/end times, weekdays and DST handling. Crypto uses `CRYPTO_UTC_24H`; Forex uses zone-based sessions (e.g. `FOREX_LONDON` Europe/London with DST). Session window selection handles date conversion and wall-clock transitions; tests cover a DST transition day. Crypto and Forex session semantics remain separate.

## Profile A (developing)

Computes volume distribution over visible session bars/trades (OHLCV uniform-range approximation when no trades, clearly labelled), developing POC/VAH/VAL from configurable `ProfileConfig(valueAreaPct, bucketTicks, hvnThreshold, lvnThreshold, distribution)`, HVN/LVN price levels, session high/low, total volume, developing flag, approximation flag/note, migration vs previous profile (POC/VAH/VAL shifts, direction, value acceptance/rejection state) and concentration. Value-area expansion follows configured percentage of total volume.

## Profile B (adaptive reference)

Candidate windows: prior sessions (count configurable), rolling window (ms), composite N sessions, fixed start/end range, volatility-adjusted range, regime-based windows. Each candidate is scored from volume distribution/stability/coverage; `AdaptiveProfileConfig` controls prior sessions, composite count, rolling window, fixed bounds, volatility reference/window, minimum bars, candidate lookback and hysteresis (`minObservations`, `minStabilityScore`, `switchMargin`, `cooldownMs`, `minBarsInCurrentSelection`, `challengeWinsRequired`), user lock and manual override, regime.

Selection output: selected window ID/label/start/end, selection reason, stability score, confidence, previous selection, proposed selection, transition state, lock/manual flags, version, and versioned audit entries. Hysteresis requires stability + margin + minimum observations/bars + cooldown + repeated challenge wins before switching; lock/manual override is respected. Candidate/selection state is point-in-time: only completed prior windows before `nowMs`, no future bars.

## Confluence

`ProfileConfluence` exposes actual values and parameters: POC proximity (ticks/score), HVN overlap %, LVN alignment score, value-area overlap %, profile divergence %, migration agreement score, structural confluence/bias, parameter map, notes. Confluence is a diagnostic, not a guaranteed edge.

## Strategy / UI / tests

Strategy uses both profiles with confluence + order flow + Big Trade + structure + deterministic Risk Engine; profile B state is passed through replay. Volume Profile workspace shows Profile A/B values, window info, selection reason, stability/confidence, previous/proposed/transition/version/audit, HVN/LVN, histogram, confluence parameter map. Chart draws enabled POC/VAH/VAL, HVN/LVN and session levels with per-overlay toggles. Tests cover Profile A/B, adaptive selector hysteresis/manual lock, DST, confluence and migration/value acceptance.

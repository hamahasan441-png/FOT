# QX AI discovery v1

Base main: f5d111c7c83a141d2a953f3e63c8fc1ced10a48f. PR #29 merged; previous CI passed. PR #25 and #28 remain separately under review.

## Delivered
- User-selected exact model, existing P23 gateway facade (budget, audit, privacy), explicit external request with instrument/timeframe/research question only. No raw candle payload, tools or silent fallback. Require verified privacy, reject wrong model or malformed result.
- One bounded long-only OHLC proposal: EMA crossover, EMA crossover plus RSI confirmation or RSI reversion, with validated periods, thresholds, ATR stop and R target. Typed existing strategy DSL; no arbitrary generated source. Draft only, no promotion or broker execution.
- Bind proposed recipe to catalog dataset identity, symbol, timeframe, model ID and audit reference. Freeze through existing research bridge and persistent plan store; legacy rule-based paths preserved. Existing scientific protocol executes candidate versus baseline on explicitly selected development data.
- Five new tests authored: exact model, privacy and fallback, invalid output, configuration fingerprint, frozen-plan restore and identity. Latest CI and physical-device verification pending.

## Limits and next step
This is constrained AI-assisted hypothesis generation, not unrestricted discovery, full market understanding, a novel indicator/formula engine, or a profitable strategy claim. No historical candles are sent to the model. The AI has not observed the data. A configured existing gateway and endpoint supporting required privacy are needed; direct Android provider API remains unimplemented. Model calls not verified against a real provider in this delivery. No protected final holdout certification, cross-run novelty/deduplication or complete autonomous iteration. Configuration key is a primitive for future dedup; the existing trial registry is not certified to count all cross-run attempts. The full 67-role wiring count is not increased merely by this source addition. No automatic merge.

Next: introduce explicit bounded discovery queue and negative-knowledge lookup across attempts, preserve every rejected candidate, then add additional validated rule grammar and evidence-informed context. Reconcile open PR #25 (shared controller path) and #28 before release.

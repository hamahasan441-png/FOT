# Footprint Methodology

Engine: `core/p23/src/main/kotlin/com/fot/core/p23/quant/FootprintEngine.kt`.

## Data contract

Inputs are `TradeEvent` items with timestamp, price, quantity, instrument, venue, provider ID, optional sequence/trade ID, aggressor side, classification method, estimated-side flag and `QuantProvenance` (source kind, synthetic flag, volume semantics, quality, license, notes). OHLCV bars are never converted into `TradeEvent`s.

Processing steps: validate tick alignment (`QuantMath.isQuantizeValid`; invalid increments counted), normalize quantity step when configured, reject duplicate trade IDs and duplicate provider sequences, sort by timestamp for aggregation while counting out-of-order arrivals, track provider sequence gaps and reconnection events, apply late-event policy if configured, and keep unknown-side volume separate (never counted as BUY or SELL and excluded from delta). Bar bucketing uses the requested `QuantTimeframe`; configurable `maxLevelsPerBar` bounds the ladder.

## Modes

`BID_ASK`, `DELTA`, `VOLUME`, `IMBALANCE`, `COMBINED`, `STACKED_IMBALANCE`, `SESSION`, `HISTORICAL` (all eight required modes exist in `FootprintMode`).

## Per-level and per-bar outputs

Per price level: bid volume, ask volume, unknown volume, total volume, delta, trade counts (total/bid/ask/unknown), buy/sell ratio (null when undefined), relative volume, buy/sell imbalance ratios, buy/sell imbalance flags, stacked buy/sell flags, POC flag. Per bar: levels, POC price, totals, delta, trade count, last trade price, imbalance signals with ratio/min-volume/sample validation/consecutive count/stacked flag, failed/reversed imbalance tracking, stacked imbalance groups, provenance, warnings. Per result: quality, approximation flag, unavailable fields, duplicate/out-of-order/late/invalid/unknown/sequence-gap counts, settings, compute time.

## Imbalance methods and settings

Configurable `ImbalanceMethod` supports horizontal bid/ask ratio and diagonal one-tick/two-tick comparison. `FootprintSettings` exposes `tickSize`, `imbalanceRatio`, `minImbalanceVolume`, `minSampleSize`, `stackedMinLevels`, `method`, `maxLateMs`, `maxLevelsPerBar`, `quantityStep`, `allowOhlcvApproximation`. `FootprintSettingsLibrary.forMarket` supplies Crypto/Forex defaults; no single ratio is hard-coded across instruments. A level passes imbalance only when ratio, minimum volume and sample size all pass. Stacked imbalance needs `stackedMinLevels` consecutive qualifying levels on one side; failed/reversed tracks price trading back through an imbalance level.

## OHLCV fallback (strictly labelled)

`FootprintEngine.approximateFromOhlcv` returns an empty result unless `allowOhlcvApproximation=true`. In the research/replay context it is enabled only when no trade events exist and always produces `approximation=true`, `approximationUsed=true`, `isTrueFootprint=false`, `unavailableFields` containing Bid×Ask/delta/aggressor fields, `VOLUME` mode, quality DEGRADED/UNKNOWN as appropriate and explicit warnings. The UI shows “FOOTPRINT: OHLCV APPROX” and “NO — OHLCV APPROXIMATION”, disables delta/imbalance claims, and states “Not genuine Bid × Ask / delta”.

## UI mapping

`FotChartPane` draws footprint cells with bid on left, ask on right, intensity by volume, gold POC outline, stacked markers; compact mode switches to delta/flag bars when bars are narrow; approximation cells use neutral grey and “approx” text. The Footprint workspace panel shows mode, quality, event counts, imbalance settings, ladder, gaps/duplicates/unknown-side counts and Time & Sales status. Historical footprint is limited to visible genuine trade windows; with no trade feed, historical footprint stays approximation or unavailable (no invented aggressor data).

## Tests

`InstitutionalQuantEnginesTest`: aggregation, dedupe/sequence gaps/off-tick/unknown side/out-of-order, horizontal + stacked imbalance + OHLCV fallback guard. Replay tests confirm no trade events ⇒ labelled approximation; genuine trade fixtures produce `isTrueFootprint=true`.

# Big Trade Methodology

Engine: `core/p23/src/main/kotlin/com/fot/core/p23/quant/BigTradeEngine.kt`.

## Adaptive threshold model

`BigTradeRequest` carries symbol, venue, market type, session, timeframe, trades, optional bars, as-of time and cluster gap. Threshold inputs include rolling trade-size distribution (bounded window), median, MAD (robust dispersion), percentile, MAD multiplier, volatility regime, sample size, threshold method and confidence — exposed in `BigTradeThresholdModel`. Thresholds are per symbol/venue/market/session/timeframe, never a single global size.

## Event and cluster detection

- Deduplication and provider sequence validation are applied; unknown aggressor side is never classified BUY or SELL.
- Individual trades ≥ adaptive threshold become `BigTradeEvent` (side, notional, threshold multiple, classification, provenance).
- Trades within `clusterGapMs` group into `BigTradeCluster` with side, counts, buy/sell volume, net delta, average size, aggregate notional, duration, first/last price, price displacement, price impact bps, expected direction, strength, confidence, interpretation, proxy flag, data quality.
- Absorption hypothesis: large buying with inadequate upward progress yields `POTENTIAL_BUY_ABSORPTION`; large selling with inadequate downward progress yields `POTENTIAL_SELL_ABSORPTION`; confirmed is never claimed from trades alone (`absorptionConfirmed=false` without independent evidence). Other interpretations remain hypotheses with notes.

## Honest modes

| Mode | When | Meaning |
|---|---|---|
| `VERIFIED_TRADE_MODE` | Provider-supplied trade events with verified provenance (synthetic provenance is explicitly degraded/warned; any provider-flagged trade subset uses this mode with unknown-side trades excluded and quality reduced) | True trade-event analytics with stated quality |
| `FOREX_PROXY_MODE` | Forex with no verified trade events (OHLCV bar/tick volume only) | Explicit uncollapsed bar/tick pressure proxy, `proxyUsed=true`, `isTrueTradeData=false`; not institutional trade identification and not centralized Forex volume |
| `UNAVAILABLE_MODE` | Crypto (or other markets) without trade events | No events/clusters fabricated; explicit warning |

## Metrics and confidence

Counts (big buy/sell), volumes, net delta, average trade size, aggregate notional, average cluster duration, average displacement and impact; data quality and confidence are separate. `isTrueTradeData` and `proxyUsed` are always reported.

## Strategy and UI usage

`AdaptiveDualHvnBigTradeStrategy` treats Big Buy/Big Sell as supporting evidence only; Big Buy alone never triggers BUY and Big Sell alone never triggers SELL (tested). The Big Trade workspace shows active mode badge, true-trade-data/proxy flags, threshold model, metrics, clusters/events with interpretation labels and the mode policy statement. The master chart draws verified big-trade diamonds and hatched “PROXY” markers only when the overlay is enabled. Default synthetic demo has no trades: Forex shows `FOREX_PROXY_MODE`, Crypto shows `UNAVAILABLE_MODE`; no synthetic big-trade events are generated.

## Tests

`InstitutionalQuantEnginesTest`: adaptive threshold, cluster/absorption hypothesis and mode selection; `InstitutionalStrategyResearchTest`: Big Buy alone/Big Sell alone never enter; UI/controller tests verify Forex proxy and Crypto unavailable modes on synthetic demo data.

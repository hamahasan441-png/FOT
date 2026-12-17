# Order Flow Methodology

Engine: `core/p23/src/main/kotlin/com/fot/core/p23/quant/OrderFlowAnalytics.kt` (with footprint input from `FootprintEngine`).

## Side classification and honesty

`SideClassificationLabel`: `PROVIDER_VERIFIED` (provider aggressor/maker-taker classification), `ESTIMATED` (estimated up-tick/quote rule; record method, reduce confidence, preserve uncertainty), `UNAVAILABLE` (e.g. OHLCV approximation). Delta and CVD are computed only where side classification exists; unknown-side volume is excluded from delta and reported separately. With no trade events the UI labels delta/CVD unavailable and shows no fake CVD curve (the CVD strip is only populated when order-flow points exist).

## CVD and delta

`CvdConfig(resetMode=NONE/SESSION_UTC/ROLLING, rollingWindowBars, slopeWindowBars, swingLookback)`. Outputs: cumulative CVD points (delta, cumulative delta, rolling delta, volume, unknown volume, reset marker), session delta, rolling delta, cumulative delta, slope + statement, divergence type (`BULLISH/BEARISH/NONE` checked for price/CVD disagreement), warnings. Historical reconstruction uses visible bars/trades only; session reset and configurable reset modes supported.

## Aggression, absorption and hypotheses

- `AggressionSummary`: buy/sell/unknown volume, shares (when valid), net delta, dominant side, classification and note.
- Absorption requires significant activity (percentile/z-threshold vs window) AND inadequate price progress relative to activity and minimum observations. `AbsorptionEvent` keeps `HypothesisStatus` (`HYPOTHESIS`, `CONFIRMED`, `UNKNOWN`, etc.); confirmation requires independent evidence (`AbsorptionIndependentEvidence`, independent book evidence reference). Trades alone never produce `CONFIRMED`; UI badges distinguish hypotheses from confirmed.
- Additional features: exhaustion, failed auction, liquidity sweep, price displacement, trade clustering, volume acceleration and price-impact analysis (`PriceImpactPoint`: return bps, volume, impact per volume, relative baseline), each as labelled hypotheses with evidence/counter-evidence/confidence. No setup is mandatory; empty lists are normal.

## UI

Order Flow workspace shows classification/note/proxy flag, delta/CVD metrics and reset mode, aggression breakdown, absorption hypotheses with status badges and confidence, flow hypotheses, Big Trade clusters, DOM status (unavailable unless observed synchronized snapshot), heatmap status (unavailable unless captured book events), and Time & Sales status. `cvd_vwap` overlay draws CVD in an auto-scaled lower strip (clearly labelled “not price scale”) and VWAP on the price scale using visible bars.

## Tests

`InstitutionalQuantEnginesTest`: order-flow classification, CVD reset/slope, absorption hypotheses vs independent-evidence confirmation, sweeps/exhaustion availability. Replay tests confirm OHLCV-only inputs yield UNAVAILABLE classification and no fabricated CVD points.

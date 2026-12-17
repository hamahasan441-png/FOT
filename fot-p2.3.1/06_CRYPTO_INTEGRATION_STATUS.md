# Crypto Integration Status

## Status matrix

| Capability | Status | Evidence / boundary |
|---|---|---|
| Crypto instrument model (BTCUSD demo) | IMPLEMENTED | Synthetic fixture instrument; Crypto market type detected from `AssetClass.CRYPTO`; templates include Crypto Full/Conservative/Balanced/Research. |
| Venue/trade provenance contract | IMPLEMENTED | `QuantProvenance` preserves provider, venue, feed, source kind, volume semantics, quality, license and notes; `TradeEvent` carries trade/sequence ID, aggressor side and classification method. |
| Venue deduplication, out-of-order/late/gap handling | IMPLEMENTED + unit tested | `FootprintEngine` rejects duplicate ID/sequence, counts gaps/out-of-order, preserves unknown side; `BigTradeEngine` uses provider sequence validation. |
| Maker/taker semantics | IMPLEMENTED (contract) | `TradeClassificationMethod.PROVIDER_MAKER_TAKER_FLAG` supported; no live crypto feed connected. |
| Bid×Ask footprint / delta / CVD | IMPLEMENTED + unit tested with trade fixtures | UI demo has no trade stream: shows labelled OHLCV approximation, delta/CVD unavailable. |
| Big Trade | IMPLEMENTED; default demo `UNAVAILABLE_MODE` | Crypto without verified trade events never fabricates Big Trade; UI/test asserts `UNAVAILABLE_MODE` and `isTrueTradeData=false`. With provider-flagged trade events it switches to `VERIFIED_TRADE_MODE`. |
| Order book / DOM / heatmap | IMPLEMENTED (observed snapshots only); NOT CONFIGURED live | No captured book snapshots in demo: DOM/heatmap UNAVAILABLE; depth never reconstructed from candles. |
| Bitfinex public adapter | IMPLEMENTED + Go tests; live NOT TESTED | Public ticker/candles/trades/book WS with sync state/recovery/quality; no private/trading API; not connected in Android app. |
| Crypto session semantics | IMPLEMENTED | `CRYPTO_UTC_24H` 24h UTC session; separate from Forex. |
| Live crypto market data | NOT CONFIGURED / BLOCKED | No exchange credentials/entitlements or live connectivity verified; synthetic demo only. |

## Data semantics

Crypto volume uses the provider's declared semantics (`REAL_TRADE_VOLUME`, `REAL_BASE_VOLUME`, `REAL_QUOTE_VOLUME`) when genuine events exist; synthetic demo uses `SYNTHETIC_VOLUME`. Instrument spec normalization uses tick size from the selected instrument; tick misalignment, quantity step and duplicates are handled in the footprint engine. No venue-merged order book is fabricated.

## Conclusion

Crypto quant analytics are IMPLEMENTED and unit-tested on deterministic fixtures. Real venue integration (Bitfinex or other) is NOT CONNECTED in the app and live status is NOT TESTED.

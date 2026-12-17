# FOT P2.3 — Shared Market Data Contract

## 1. One canonical model

All P2.3 providers normalize into the canonical contract in `core/p23/src/main/kotlin/com/fot/core/p23/marketdata/MarketDataContracts.kt`. No separate chart or indicator data model is introduced. The existing FOT chart/market stack stays authoritative and is bridged through `LegacyMarketDataBridge` into `CanonicalDataset`.

Canonical event metadata (`CanonicalMarketEvent`):
- Event ID, event kind (QUOTE, TRADE, CANDLE, ORDER_BOOK, HEARTBEAT).
- Instrument ID, canonical symbol, provider symbol, asset class.
- Provider identity, feed identity, provider version and data provenance (source ref, license label, fetch time, optional checksum).
- Event timestamp and receive timestamp in UTC milliseconds; timeframe; session metadata.
- Bid, ask, spread (derived only when bid and ask exist), bid/ask volume when supplied.
- Trade price, size and side when supplied.
- Candle OHLCV when supported, with candle-to-legacy-candle validation.
- Order-book bids/asks, completeness flag, sequence when supported, checksum when supported.
- Quality state, quality flags, synthetic marker, feed mode (HISTORICAL, STREAMING, SYNTHETIC).

Set of quality states: VALID, STALE, DELAYED, DISCONNECTED, GAP_DETECTED, DUPLICATE, CLOCK_SKEW, INVALID, SYNTHETIC, NOT_CONFIGURED. Unknown data quality is never treated as valid. `DataQualityState` and `ProviderConnectionState` are distinct: a configured provider that is unreachable is not CONNECTED.

## 2. Provider descriptors and mapping

`ProviderDescriptor` declares provider ID, display name, asset classes, supported capabilities (historical candles, streaming, ticks, bid/ask, order book), volume semantics, license note, public-market-data-only flag and routing priority.
- Synthetic demo fixture: built-in deterministic data, synthetic marker, no bid/ask or order book, never labeled live.
- Dukascopy: FX/METAL provider descriptor only; network provider is BLOCKED/unconfigured in this runtime; Forex volume semantics are broker tick volume, no centralized order book.
- Bitfinex: Crypto provider descriptor; public market data only; live adapter transport is NOT CONFIGURED in Android.
- `InstrumentMappingRegistry` maps canonical symbols to provider symbols and asset classes (for example `BTCUSD -> tBTCUSD`). Unknown symbols fail closed.

## 3. Routing, selection and provenance

`MarketDataRouter` supports provider priority, explicit user selection, provider health, data-source provenance, historical/live separation, cross-provider comparison and timestamp alignment.
- The router never silently merges incompatible feeds and never switches provider without recording the change. `automaticFallbackCount` stays zero: automatic failover is not implemented.
- Explicit selection is recorded (`selectProvider(..., explicit = true, reason = "...")`). Only a successful explicit routed fetch is persisted as the preferred provider by `AutonomousController.selectP23DataSource`.
- Blocked/unconfigured providers fail closed with typed codes (`PROVIDER_BLOCKED`, `PROVIDER_NOT_CONFIGURED`) before any provider call. The previous selection stays intact.
- Switching records include instrument, from/to provider, explicit flag, reason and timestamp.
- `compareProviders` aligns timestamps and returns compatibility plus an explanatory note; incompatible feeds are not merged.

## 4. Data quality engine

`DataQualityEngine` checks:
- Gap detection for bar streams using expected timeframe spacing.
- Duplicate detection (never silently removed; flagged).
- Out-of-order detection.
- Stale / delayed thresholds relative to receive time (unknown age is not VALID).
- Clock skew when event time is in the future beyond tolerance or receive time precedes event time.
- Invalid rows (missing/non-finite values, non-positive prices, high/low inconsistencies, crossed bid/ask).
- Synthetic marker propagation. Synthetic gap behavior is reported honestly and synthetic data never becomes live.

Provider-specific quality checks (for example Bitfinex book completeness and sequence-gap limitations) live inside the adapters and map into these canonical states. The canonical quality report carries issues, gaps and fingerprint inputs for Run Cards.

## 5. Legacy compatibility and tests

- `LegacyMarketDataBridge.fromMarketSeries(series, nowMs)` converts active chart `MarketSeries` to `CanonicalDataset` with provenance `synthetic-demo-fixture` when synthetic; `P23Facade.validateSeries` uses it.
- `SyntheticLegacyProvider` serves demo data through the same router/provider contract; it never supplies bid/ask or order book and labels quality SYNTHETIC.
- Status labels are integrated through `ProviderHealth` and `StatusRegistry`; a provider is CONNECTED/VERIFIED only with live evidence and evidence reference.
- Tests: `core/p23/src/test/kotlin/com/fot/core/p23/MarketDataContractTest.kt` covers contract validation, router explicit selection/no silent merge, blocked/unconfigured fail-closed behavior, cross-provider comparison, synthetic marker, quality checks (gap, duplicate, stale, clock skew, invalid, unknown), and legacy bridge. Android tests `P23ControllerTest` cover explicit provider selection/failure and configuration persistence.

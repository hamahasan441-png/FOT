# FOT P2.3 — Bitfinex Go Public Market-Data Adapter

Reference repositories and docs: `https://github.com/bitfinexcom/bitfinex-api-go` and `https://docs.bitfinex.com/`.

## 1. Versions and licenses

| Library | Version / commit | License | Usage |
|---|---|---|---|
| `github.com/bitfinexcom/bitfinex-api-go` | `v0.0.0-20250819165618-fe55c5aaaf5d` (commit `fe55c5aaaf5d34a394b84359a4281f7b31dd87c6`) | MIT (Copyright 2016 iFinex INC) | Official REST transport and models for public market data only |
| `github.com/gorilla/websocket` | `v1.4.2` | BSD-2-Clause | Public WebSocket v2 protocol at `wss://api-pub.bitfinex.com/ws/2` |
| Go module | `github.com/fot/services/bitfinex_adapter`, `go 1.24` | FOT code | Adapter library in `services/bitfinex_adapter` |

Public REST base: `https://api-pub.bitfinex.com/v2/` through the official library REST client with the public host only. No API key, API secret, private account endpoint or order function exists in the package.

## 2. Implemented capabilities

- Explicit crypto symbol mapping: `BTCUSD -> tBTCUSD`, `ETHUSD -> tETHUSD`, `ETHBTC -> tETHBTC`; unknown symbols fail closed. Bitfinex is a Crypto provider and is never mixed with Dukascopy Forex data.
- Public REST: historical candles (`candles/trade:<timeframe>:<symbol>/HIST` with uppercase `HIST`), public ticker and trades where supported by the public API. No exchange timestamp exists on REST ticker; `TimestampMs` uses local receive time and `TimestampSource` is flagged `receive_fallback_no_exchange_timestamp` with a quality issue.
- Public WebSocket v2 subscriptions: ticker, trades, book (P0 aggregated) and candles. Channel count is bounded (maximum 25 public channels). Callers cannot subscribe to private or account frames.
- Order book: snapshot plus updates; partial snapshots, updates before a snapshot, crossed books and malformed updates fail closed. Reconnect discards depth and requires a fresh snapshot. No partial snapshot is presented as complete market depth.
- Reconnection: bounded reconnect with fresh subscriptions; per-subscription candle gap detection survives reconnect. Context cancellation closes the connection.
- Quality engine: VALID, STALE, GAP_DETECTED, DUPLICATE, CLOCK_SKEW, INVALID, DISCONNECTED, NOT_CONFIGURED. UTC timestamps, duplicate detection, out-of-order handling, gap detection and stale-data detection are implemented. Unknown quality is never VALID.
- Semantics preserved separately: exchange trades, order-book levels, candle volume, best bid/ask and derived spread. Volume and order-book depth are never fabricated. Trade amounts and book updates retain exchange sign convention.

## 3. Sequence limitation (ACCEPTED LIMITATION)

Bitfinex public book updates for P0/P1/P2/P3 do not expose a monotonic sequence number in the way some exchanges do (checksum is not a sequence number). The adapter therefore does not fabricate a sequence number. Snapshot/update consistency is enforced through snapshot-before-update rules, count/price/size validation and reconnect resets. Any future sequence-based guarantee requires an explicitly supported API field; this remains an accepted limitation.

## 4. Security boundary

- Public market data only. No API credentials are required or accepted in this phase.
- No private account operations, wallets, funding, margin, order submission, cancellation or real-money execution.
- `tools/phase23/scan_phase23.py` checks production Go files for forbidden private endpoint literals and order-execution functions.
- The adapter is a bounded Go package/library; it is not embedded in the Android APK. Android integration transport to a running adapter is NOT CONFIGURED.

## 5. Verification and status

- 11 Go tests pass offline against local mocks (`cd services/bitfinex_adapter && go test ./...`): httptest mock exchange REST endpoints, local WebSocket test server, symbol mapping, ticker timestamp source, trades sign handling, candle history and gap detection across reconnect, book snapshot/update/partial/crossed failure, duplicate/stale/clock-skew quality rules, channel limit, private channel rejection, context cancellation and reconnect behavior.
- Status: adapter IMPLEMENTED and mock-tested. Live Bitfinex connection: NOT CONFIGURED / NOT TESTED. No live provider response is claimed.
- Configuration boundary: when a future deployment enables live public ingestion, it must use the public API hosts above and record connection health and provenance. No secrets are needed for public data.

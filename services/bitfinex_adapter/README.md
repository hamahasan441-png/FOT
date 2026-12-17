# FOT Bitfinex public market-data adapter (Go)

Bounded Go adapter for **public** Bitfinex market data only. It is intentionally not a trading or
account service: there are no API-key fields, no private endpoints and no order functions.

- Upstream library: `github.com/bitfinexcom/bitfinex-api-go` commit `fe55c5aaaf5d34a394b84359a4281f7b31dd87c6` (v4.0.0 line, MIT).
- WebSocket: `github.com/gorilla/websocket` (BSD-2-Clause) for the documented public WS v2 protocol at `wss://api-pub.bitfinex.com/ws/2`.
- Public REST base: `https://api-pub.bitfinex.com/v2/` through the official library REST client.
- Symbols: explicit mapping `BTCUSD -> tBTCUSD`, `ETHUSD -> tETHUSD`, `ETHBTC -> tETHBTC`; unknown symbols fail.
- Supported channels: ticker, trades, book (P0 aggregated, snapshot + updates) and candles. Max public channels: 25.
- Quality: VALID / STALE / GAP_DETECTED / DUPLICATE / CLOCK_SKEW / INVALID / DISCONNECTED / NOT_CONFIGURED. Keeps exchange trades, order-book levels, candle volume, best bid/ask and derived spread separate; never fabricates volume or depth.
- Book: partial snapshots, updates before a snapshot, crossed books and malformed updates fail closed; reconnect discards depth and requires a fresh snapshot. Public P0/P1/P2/P3 updates expose no monotonic sequence number, so no sequence number is fabricated (accepted limitation documented in `fot-p2.3/04_BITFINEX_GO_ADAPTER.md`).
- REST ticker has no exchange timestamp; `TimestampMs` is local receive time and clearly flagged.

Run tests (offline, httptest mock exchange + local WS server):

```
cd services/bitfinex_adapter
go test ./...
```

Status: IMPLEMENTED and tested against local mocks. Live connection status: NOT CONFIGURED / NOT TESTED — no live Bitfinex connection has been configured or verified in this phase.

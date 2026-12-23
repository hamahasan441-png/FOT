# Phase 04 increment — live crypto candles

Status: reachable in the app (Research data → "Live crypto candles"), off by default. Tested against
an in-memory exchange that answers like the documented API, and on 23 December 2026 against the real
address (`PHASE13_VERIFICATION.md`).

## What it does

The owner accepts the Binance terms, switches live data on and adds a symbol. The exchange confirms
the symbol and gives its price step. The symbol then appears next to the demo instruments on the
chart. The phone asks the exchange directly; there is no server, no account and no key.

| Part | Where |
|---|---|
| Requests and answers | `core/p23/.../marketdata/live/BinanceSpotProvider.kt` |
| Schedule, pauses, reconnect | `LiveMarketFeed` in `LiveMarketFeed.kt` |
| Thread, choices on disk | `LiveFeedRunner`, `LiveFeedStore` in the same file |
| Validation, gaps, freshness, connection state | the existing `MarketDataPipeline`, one per series |
| Chart, research roles, tools | `TerminalController.snapshotFor`, `AutonomousController.activeSeries` |

## Rules

- Only finished candles become part of a series. "Finished" is measured with the clock of the
  exchange, so a wrong phone clock does not matter. The running candle gives the last price for
  display and nothing else.
- A new candle is requested when it ends. Between candles one request a minute shows that the
  exchange still answers.
- After a lost connection only the missing candles are requested. If more than 1000 are missing, the
  series starts again, so it never has a hole.
- The pause after a failure grows up to a minute. `Retry-After` is honoured and holds back every
  series. HTTP 451 (not offered at this location) ends the feed; nothing is tried to get around it.
- The feed runs only while the app is on the screen, for the instruments the panes show.
- "LIVE" needs a connected feed and a fresh candle. A replay is labelled "REPLAY OF REAL DATA".
- A live instrument without data shows an empty chart. The demo generator refuses real instruments,
  so demo candles can never stand in for them.
- At most 5000 candles for each series and 20 symbols are kept.

## The contract of a symbol

The exchange also states the step, the smallest and the largest amount of an order. FOT reads them when a symbol is
added and again after a month. Symbols of older versions get them the next time live data runs.

- The risk of a live market was always UNKNOWN, because only the demo instruments had a contract. It is now decided
  with the contract of the exchange and the same assumed costs as in paper trading: 0.1 % fee per fill, a spread of
  one price step and 0.02 % slippage. Without a contract it stays UNKNOWN.
- A trade whose target is smaller than these costs is blocked.
- An amount that the exchange would refuse is blocked. A planned amount is rounded down to a step.
- Analysis runs used a price step of 0.00001 for every live market and dataset. They now use the real one.
- The smallest value of an order (5 USDT for most symbols) is not checked.
- An accepted request is still only a record for paper trading. No order can reach an exchange.

## Repaired on the way

- Chart indicators were cached by the number of bars. A series that moves on with the same number of
  bars would have shown old values. The key now has the last bar, and the caches are bounded.
- The higher timeframe of an observation came from a separate demo series, also in a replay, where it
  showed bars after the replay point. It is now built from the bars the chart shows.
- Chart analyses were always marked as synthetic input.

## Classification of the source

| Point | Finding |
|---|---|
| Reference | `binance/binance-spot-api-docs` at `2ec5e9ca69bc71f5826e0bf69b052832a0ee766b` |
| Terms | The Binance product terms, linked in the app. The owner accepts them before the first request. |
| Decision | REFERENCE (the documented interface). No code or dependency was taken. |

## Not covered

- Streaming over a socket: new candles come by request, a few seconds after they end.
- Futures and any market that is not on Binance spot. Single trades and the order book are in
  `PHASE04_TRADES_AND_BOOK.md`.
- Paper trading on these candles is described in `PHASE10_LIVE_PAPER_TRADING.md`.
- Live candles are not saved as a dataset. For research on longer history use the archive download.
- FX, metals, indices and stocks have no live source. They need a licensed provider and the owner's choice.

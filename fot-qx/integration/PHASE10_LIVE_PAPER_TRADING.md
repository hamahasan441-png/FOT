# Phase 10 increment — paper trading on live candles

Status: connected in the app. Tested with an in-memory exchange that answers like the documented API.
No order can reach an exchange; there is no code for that.

## What it does

When the active chart shows a live instrument, "Start" in Paper Trading opens a session that follows it.
The candles that are already known only warm the indicators up. The first bar the session trades is the
next one that ends, so its result is a forward test and not a backtest.

| Part | Where |
|---|---|
| Session that takes new bars | `PaperTradingEngine` with `openEnded = true`, `append` |
| Bars of the session on disk | `PaperBarStore` (uses the existing `FileCandleStore`) |
| Following the feed, restart, pause | `AutonomousController` (`followPaper`, `feedPaper`) |
| Missing bars | `BinanceSpotProvider.barsSince` |

## Rules

- New bars give the same trades and the same equity as one run over all bars. A test compares them.
- An entry decided on the newest bar waits, and fills at the open of the next one.
- A pause stops decisions, not the collection of bars. On resume the bars are processed in order.
- After a restart the session goes on by itself when its chart is shown. A session that the owner paused
  waits for the owner.
- Bars that ended while the app was closed are requested and processed in order. If they cannot be
  fetched, the session stops with a message; it never continues over a hole.
- A saved session is used only with its own bars. The first bar and the last processed bar must match,
  because positions and orders are stored by bar number.
- A session cannot start in a replay.
- A session drops its oldest bars when it holds more than 5000, and goes on. See `PHASE15_PAPER_DESK.md`.
- Costs are the ones in `PHASE09_TRADING_COSTS.md`.

## Limits

- The app must be on the screen to receive bars for this session. Bars that ended meanwhile are processed later, at their
  own prices, but nothing is decided or shown in the meantime.
- Only one session of the chart is active at a time. Up to ten strategies run on the paper desk
  (`PHASE15_PAPER_DESK.md`), also with the app closed.
- Fills come from bars. The order of prices inside a bar is unknown, and the engine assumes the stop
  before the target.
- Promotion of a strategy still needs the existing gates. A paper result alone promotes nothing.

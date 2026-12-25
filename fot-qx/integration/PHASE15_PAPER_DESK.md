# Phase 15 — the paper desk: ten strategies, one account, also with the app closed

Status: connected in the app (Research > Paper Trading > Paper desk). Tested with an exchange in memory that answers like
the documented API of Binance. Not tried on a real phone yet. Everything is simulated; there is no code that sends an order.

## What it does

| Part | Where |
|---|---|
| Ten slots, one account, the record of trades | `core/p23` `com.fot.core.p23.desk`: `PaperDesk`, `DeskAccount`, `DeskTradeLog` |
| The simple rules for comparison | `DeskObservers` |
| When to ask for candles, waiting, the owner's buttons | `DeskController` |
| Screen | `DeskSection` |
| Running with the app closed | `DeskService`, `DeskStart`, `DeskWorker` in `app` |

A slot is one strategy on one market and one timeframe.

- **Contender:** a rule from a research mission that passed its tests. It risks 1 % of its share in a trade. When the rule is
  rejected or replaced, its slot ends.
- **Observer:** a known simple rule. It risks 0.1 %. It can never be approved; it is there to compare with and to collect trades.
  "Fill free slots with observers" adds the base trend rule on 1H for BTC, ETH, SOL, XRP and PAXG, a Donchian breakout on 4H for
  BTC and PAXG, and a Bollinger reversion on 15M for ETH, SOL and XRP.

## Rules

- The account starts at 100,000. Each slot sizes its trades on 10,000, and a gain or loss of any slot counts for all.
- No slot opens a trade after a loss of 2 % in a day, 5 % in a week (both UTC), or 10 % from the highest value. A reached limit
  stays reached until the next day or week. After the 10 % the owner has to start the count again.
- Candles of all slots are taken in by the time they ended. So the shared limits see the account as it was at that moment, and a
  desk that was off for days gives the same trades as one that never stopped. A test compares both.
- Candles from before a slot began only warm its indicators up. Its results are forward tests.
- If candles are missing and cannot be fetched, only that market waits, and the screen says why. Nothing continues over a hole.
- Old candles are dropped in steps. The trades stay in `trades.jsonl`. This ends the limit of 5,000 candles, for the session of
  the chart too (`PaperSessionRoll`).
- Every trade carries `PaperTradingEngine.ENGINE_VERSION`. After an update that trades differently, older trades are shown but not
  counted together with new ones. A test with a fixed result fails when somebody changes the engine and forgets the version.
- Below 30 trades the screen says that the number says nothing yet. The correction for ten rules that compete is a later step (O2).

## With the app closed

It is off until the owner switches it on.

- A foreground service shows a notification with "Stop everything". It sleeps between two candles; an alarm wakes the phone when
  the next one has ended. Android may delay such an alarm in deep sleep, about nine minutes or more. The candles that
  ended meanwhile are taken in then, so the delay changes no trade.
- "Only while it charges" lets it wait for the charger.
- It starts again after the phone was switched off and after an update of the app.
- Some phones end background apps all the same. Then a job of Android looks about once an hour, and the next start of the app
  takes in what is missing, up to 20,000 candles for each market.
- "Stop everything" also pauses a research mission and the session of the chart. The desk then asks for no candles. After "Start
  again" it takes the time between in: open trades had their stop and target all along, and no trade was opened.
- It needs five permissions more than internet. They are listed in V5-DEC-18, and `tools/phase2/scan_phase2.py` allows no others.

## On real prices

`./gradlew :core:p23:realDataCheck --args="--accept-terms --steps=desk --days=60"`, 25 December 2026: the ten observers on the
candles of Binance of the last 60 days. Looked at every hour, with the saved desk opened again every 200 looks, and in one go
after 60 days without a look, they made the same 257 trades and ended with the same account. Catching up took half a second on
the build machine. The desk needed 5 MB on the disk.

| Observer | Trades | Mean |
|---|---|---|
| Trend, 1H: BTC, ETH, SOL, XRP, PAXG | 16, 26, 13, 22, 32 | -0.29, -0.02, -0.01, -0.01, -0.66 R |
| Donchian breakout, 4H: BTC, PAXG | 6, 7 | -0.71, -0.77 R |
| Bollinger reversion, 15M: ETH, SOL, XRP | 45, 43, 47 | -0.19, -0.27, -0.26 R |

All of them lost after costs, the account 0.67 %. That is what a simple rule is there for: a contender has to do better than this at
the same time and at the same costs.

## Limits

- Only markets of Binance. JForex needs its own app beside FOT, so the desk does not offer it. Nothing below 15 minutes.
- On 15 minutes the assumed fee is often larger than the gain of a simple rule. Such slots are expected to lose; they show it.
- Costs are assumptions, not a measured spread, and fills come from candles: the stop is assumed before the target. Checking with
  one-minute candles is part of O2.
- The desk and the session of the chart are separate. They do not share an account.
- The session of the chart still opens no trade when a rule puts its stop between about 1 % and 1.25 % away, because
  its older limit calls a position of 80 to 100 % of the allowed size a warning. The desk does not have this gap.
- The use of battery was not measured.

# Phase 12 — power, storage, performance and security

Status: connected in the app.

## One set of controllers

`FotControllers` holds the controllers for the whole process. Before, every new activity made its own
set. After a change of the system language or font size a second set worked on the same files while the
first one still ran a mission.

## Long research and the phone

A mission stops at its next safe point when the phone needs a rest and goes on by itself later. The
state is saved as "Waits for the phone", so it is not mixed up with a pause of the owner.

| Reason | Waits | Goes on |
|---|---|---|
| Battery | below 20 % without a charger (0, 20 or 40 %) | 5 % more, or a charger |
| Setting "Only while it charges" | without a charger | with a charger |
| Heat | Android reports SEVERE, or the battery has 46 °C | normal temperature |
| Free storage | below 200 MB | 250 MB |

The wish of the owner counts more: a mission that the owner paused does not start by itself.

`MissionWorker` (WorkManager) keeps the app alive for a mission and goes on with it after Android ended
the app. It needs no new permission. Android gives a worker about ten minutes and starts it again
later. Every step and every tested rule is saved, so only the piece of work that ran is done again.
Work that ended the app three times is not started again without the owner.

A study that the owner starts by hand takes seconds to minutes and is not held.

The outbox worker ran every 15 minutes although no backend is approved. It does not run periodically
any more (96 wake-ups a day before, 0 now). A waiting item is tried when the app starts and keeps its
own retry.

## Storage

Market data may take 1, 2 or 5 GB (Settings → Power and storage). An import that would exceed the
limit, or leave less than 200 MB free, is refused before anything becomes visible. Removed datasets
count until the owner deletes them for good; the audit log keeps the deletion.

## Performance

Measured on the build machine, not on a phone: one mission over 75,000 five-minute bars, on
"Gold M5: study support and resistance levels", 661 trades.

| | Before | After |
|---|---|---|
| Memory that was allocated | 9,162 MB | 5,881 MB |
| Processor time | 10.4 s | 10.3 s |
| Report hash | 56bac2a5178c | 56bac2a5178c |

The failure analysis computed three indicators over the whole history for every trade. It reads them
from one pass now; `SignalBarReadingsTest` compares every value with the old way. What is
left in the profile is mostly the backtest itself.

The caches of the chart, the walk-forward reports and the replay have a limit (16 to 256 entries).

DuckDB, Arrow and Parquet are not used. Reading the bars from the CSV store took 9 % of the samples of
such a mission (49 of 549), so another file format could save about a second at most.

## Security

| Point | State |
|---|---|
| API key | AES-256-GCM with a key in the Android Keystore; file outside of every backup; never in a log, an export or the chat |
| Entry of the key | Password field, not kept over a new activity, bytes are wiped after use |
| Network | TLS only, system certificates only; no client follows a redirect; the answers of the AI provider, the gateway, the model list and the downloads have a size limit and a time limit |
| Gateway | Followed redirects and read answers of any size until now; both are closed |
| Generated strategies | Data of a typed language that FOT evaluates. There is no script engine, no loaded class and no process start |
| Permissions | INTERNET is the only one that FOT asks for |

## Very cheap markets

147 of the 1,389 symbols that trade on Binance Spot have a price step below 0.00001. `PriceScaleTest` moves the same candles to a millionth of their price and compares the results.

| Compared | Result |
|---|---|
| Structure marks, observations, answers of the roles, visits of levels | the same |
| Trades of a backtest with four strategies, trades on paper | the same |
| Profiles, order flow, big trades, decisions of the replay | the same |
| All indicators | the same, or moved with the price |
| 294 factors that read one instrument | 283 give the same order of the bars, 11 do not |

- The 11 factors compare a price with a fixed amount, or add a price to a number without a unit. Their authors wrote them for shares. The formulas stay as published, and a study judges them on the prices of the market itself. The test lists them, so a new one is noticed. Factors that rank several instruments were not part of this comparison.
- `alpha101_054` and `gtja191_171` divided by the fifth power of a price. For a cheap coin nothing was left of that number. They now use the fifth power of open/close, which is the same formula.
- Texts showed 0.00000712 as 0.00001. `PriceFormatter.text` keeps five decimals and at least five digits that count. Panels, observations, structure marks, exits and failure reports use it.
- The records of research runs on other markets did not change, so `ResearchProtocol.ENGINE` stays 3.

## Not done

- Nothing was measured on a phone. Heat, battery use and frame times need a real device.
- There is no notification at the end of a mission, because it needs a permission of the owner.

# Phase 07: what several markets risk together

The role "Portfolio Risk & Optimization" (B55) had no engine. It now uses the tool `InspectPortfolio`. The
owner finds it under Master AI, Risk, "Markets together", and can ask Master AI "Do my markets move together?".

## What it says

- The usual move of all positions together in one day, as a share of the capital.
- What it would be if the markets were unrelated, and how many unrelated markets carry the same risk.
- The share of every market in the common risk, the closest pair, and the worst of the measured days.
- The amounts that would give every market the same risk of its own.

It reads the open simulated positions on live candles when there are at least two, with their amount and side.
Otherwise it reads the live markets of the owner, with the same amount in each. Every paper session counts as the
same capital.

It uses the last 90 finished days that all markets have in common, and refuses below 60. In a replay it uses only
days that were over at that time, and leaves the positions of today out. The bars come from the exchange when the
owner asks, once per market and day.

## The test

The rule was that the role gets an engine only if it beats the simple ways on real prices. The test was fixed
before its first run: 200 random portfolios of two to six markets, half only long and half long and short, and 70
separate windows of 30 days. Each estimate saw only the 90 days before its window. The markets are BTC, ETH, BNB,
SOL, XRP, ADA, LTC, LINK, EUR and PAXG against USDT, with daily candles from Binance from September 2020 to
December 2026.

The error is the mean absolute logarithm of the risk that came divided by the estimate. Lower is better.

| Estimate | All | Only long | Long and short |
|---|---|---|---|
| Risks added up | 0.640 | 0.348 | 0.989 |
| Markets treated as unrelated | 0.461 | 0.409 | 0.523 |
| **With their correlation** | **0.318** | **0.301** | **0.340** |

For portfolios that are only long, the risk that came was 1.35 times (median) the one of unrelated markets. Ten
markets together now carry the risk of 1.3 unrelated ones.

These numbers come from the code of the app. `:core:p23:realDataCheck` with `--steps=portfolio` repeats them in half
a minute. An earlier script with the same plan drew other portfolios and gave 0.584, 0.448 and 0.300. There the
gain over unrelated markets was 0.149, with a 95 % interval from 0.115 to 0.182. Looking back 60 or 180 days
instead of 90 gave the same order.

## Other methods

The script also compared these. The app does not repeat them, except the first.

| Method | Result | Decision |
|---|---|---|
| Amounts for the same own risk (inverse volatility) | Largest share of the risk above an even one: 0.09 instead of 0.16 | Shown as a comparison |
| Equal risk contribution | No better than the line above (+0.001, from -0.002 to +0.005) | Not added |
| Minimum variance | Worse: 0.57 | Not added |
| Shrunk correlation | No better than the plain one (+0.002) | Not added |

## Limits

- It measures risk on past days. It says nothing about return, and correlations change.
- It opens, sizes and limits nothing. The risk engine still decides about every single trade.
- It needs live data. Imported datasets and gold as XAUUSD have no part in it; PAXGUSDT is a token backed by gold.
- Two paper sessions on one market count as one amount.

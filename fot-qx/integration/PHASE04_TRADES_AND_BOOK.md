# Phase 04: single trades and the order book

Nine roles had engines but no data: footprint, delta, big trades, volume at price, order book, absorption,
exhaustion, imbalance and microstructure. For live crypto markets they now read the public trades and the order
book of Binance. This is the same address, consent and clock as in `PHASE04_LIVE_DATA.md`.

## What the owner sees

The panels Footprint, Order Flow, Volume Profile, Dual HVN, Big Trades and Liquidity have a switch "Single trades
and order book". It is off at first. While it is on and the panel is visible, the phone asks every five seconds for
what is new. Master AI answers "What is the order flow?" and "What is the spread?" from the same data, once per question.

| Part | Where |
|---|---|
| Requests and answers | `BinanceSpotProvider.trades`, `.book` and `.depth` |
| What is kept, and the calculations on it | `TradeTape` |
| Thread, switch and the strip over the panels | `TradeFlowSection.kt` |
| Tools | `InspectOrderFlow` (new), `InspectSpread`, `GetOrderBook` |

## Rules

- The exchange states who took each price. Nothing is guessed from the direction of the price.
- A bar counts only when it is over and every trade of it is there. The numbers of the trades show a hole.
- After a pause only the missing trades are loaded. If they are too many, the tape starts again.
- At most 40,000 trades, 60 bars and 60 looks at the book are kept, and nothing is stored on the disk.
- When a bar of the chart holds too many trades, the panels use shorter bars and say which.
- Several price steps share one row when a bar has many prices. The panel shows the height of a row.
- A replay, a dataset, a demo chart and another market never show these trades. Trades that were not renewed for a
  minute disappear.
- The chart, the strategies and the backtests still use candles only.

## Checked against the exchange

`:core:p23:realDataCheck` with `--steps=trades` compares every finished bar with the candle of the exchange. In two
runs on BTC, ETH, XRP and PAXG none of 139 and none of 134 bars differed in volume, bought volume, high or low. No
trade was missing. The first load took 1.4 to 5.6 seconds, a later one 0.4 to 0.7, and the calculation at most
0.3 seconds. This was measured in the build container and not on a phone.

The same run shows what the estimate from candles is worth. It puts 14 % to 48 % of the volume at a wrong price
(BTC 28 %, ETH 31 %, XRP 14 %, PAXG 48 %).

## Do the marks predict?

The test was fixed before its first run: 17 days from April 2023 to May 2024, 25 days apart, all single trades of
BTC, ETH and XRP, in bars of five minutes. A mark was right when the price moved one average range in its direction
before it moved one against it, within four hours. A rule had to be better than 50 % in both halves, with a z-value of
2.5 or more, counted by days.

| Mark | Cases | Right | z |
|---|---|---|---|
| Stacked imbalances | 4,474 | 49.4 % | -0.81 |
| Strong delta | 1,412 | 49.9 % | -0.05 |
| Big trades | 1,802 | 49.2 % | -0.45 |
| Absorption (price against delta) | 171 | 47.4 % | -0.62 |

None of them held. The panels, the tool and Master AI say so, and no strategy uses the marks. The script of this test
and the prices are not in the repository.

## Repaired on the way

- The compact footprint showed only the twelve lowest prices of a bar, upside down.
- The heatmap called a price "gone" when it had only left the part of the book that was loaded. It also took trades
  from before an order was seen for trades against it.
- Amounts in the compact footprint had one decimal, so 0.04 BTC was shown as 0.0.
- Analysis runs asked for the order book only on demo prices, where there is none.

## Limits

- Only live crypto markets of Binance spot. Currencies have no central order book, and gold as XAUUSD has no source.
- The book is a look at the best 100 prices every few seconds. Orders between two looks are not seen, and it is not
  known whether an order that is gone was cancelled or traded.
- No free history of the order book was found, so its marks could not be tested.
- The first load asks for up to about 20,000 trades, 1,000 with each request. In a very busy moment it needs more.

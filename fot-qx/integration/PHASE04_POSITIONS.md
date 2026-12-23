# Phase 04: positions of large traders

The CFTC, an authority of the United States, publishes who holds the futures of gold, silver, currencies,
indices, bitcoin and more. `CftcPositions` reads this report from the public service of the CFTC, without an
account or a key. It is off until the owner switches it on under Settings or Research data.

The role "Sentiment & Positioning" (B11) had no engine before. It now uses the tool `InspectPositioning`, and
Master AI answers questions such as "How are hedge funds positioned in gold?".

## What it says

- Long and short contracts of the funds: managed money for metals and oil, leveraged funds for the rest.
- Their difference as a share of all open contracts, compared with the report before and with the past year.
- For USDJPY, USDCHF, USDCAD and USDMXN the contract is the second currency. The answer says that long then
  means a lower pair.
- PAXGUSDT counts as gold and EURUSDT as the euro. Crosses such as EURGBP have no report.

## No look into the future

A report counts the positions of one day and is published two or three days later. The service states when it
stored each report. FOT uses that time, not the day of the count. This matters: during the shutdown of 2025 the
report of 30 September came on 19 November. A chart that ends on 18 November gets the one of 23 September.

Reports from before September 2022 were stored together in that month, so they count as published then. A
chart that ends earlier gets no answer.

Since 16 December 2026 the report comes [twice a week](https://www.cftc.gov/PressRoom/PressReleases/9336-26).
FOT asks when at least two days have passed since the newest report, and at most every six hours.

## It is no signal

Two rules were fixed before the test: the change since the last report, and the distance from the mean of a
year. Both were compared with the return from one publication to the next, on 222 reports from September 2022
to December 2026. The prices came from Binance.

| Futures | Prices | Change: correlation (t) | Level: correlation (t) |
|---|---|---|---|
| Gold | PAXGUSDT | -0.15 (-2.30) | -0.10 (-1.42) |
| Euro | EURUSDT | +0.09 (+1.34) | +0.11 (+1.70) |
| Bitcoin | BTCUSDT | -0.08 (-1.18) | -0.08 (-1.18) |
| Ether | ETHUSDT | -0.13 (-1.91) | -0.04 (-0.58) |

Eight looks need a t-value of about 2.7, and none reaches it. So no rule, formula or model of FOT uses the
report. It is shown as a description, and the answer says so. The denser reports since December 2026 are too
few for a test.

## Tests

`CftcPositionsTest`, `PositionsUiTest`, `ChatAnswersTest`, `ChatRouterTest`, `MarketReadToolsTest`.
`./gradlew :core:p23:realDataCheck --args="--accept-terms --steps=positions"` loads all 21 markets.

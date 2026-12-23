# Phase 04 increment — ZIP and BI5 files on the phone (gold, silver, FX)

Before this change the app read only plain CSV files. BI5 needed a Python tool on a computer.

## What can be chosen under Research > Data > "Choose file"

| File | Result |
|---|---|
| CSV | as before |
| CSV export of Dukascopy (`Gmt time`, `31.01.2024 13:00:00.000`) | read as UTC, because the column says so |
| The same with `Local time` and `GMT+0200` behind each time | read with that offset |
| The same with `Local time` and no offset | refused: the time zone would be a guess |
| ZIP with one or more CSV files with equal columns | joined in the order of their names |
| ZIP with BI5 files in their folders | bars of the chosen timeframe |
| A single BI5 file | refused: it states neither symbol nor date |

## BI5

Folder layout, where the month counts from 00:

- `XAUUSD/2024/00/31/13h_ticks.bi5` (ticks of one hour)
- `XAUUSD/2024/00/31/BID_candles_min_1.bi5` (one day), `XAUUSD/2024/00/BID_candles_hour_1.bi5` (one month),
  `XAUUSD/2024/BID_candles_day_1.bi5` (one year)

Rules:

- Bars use bid prices. ASK candle files are used only when there are no BID files.
- Volume of bars from ticks is the **number of quotes**. Volume of candle files is **quoted volume**, a new
  label. Neither is traded volume, so formulas and engines that need exchange volume do not run on them.
- The average spread of the ticks is stored with the dataset. Backtests, level studies and missions on it
  pay this spread. Before, imported gold and FX had no spread at all. A CSV with `bid` and `ask` columns
  beside its bars gets the same treatment.
- The source fills minutes without a quote with the last price and volume 0. These candles are left out.
- A bar at the start or end that the files do not cover whole is left out. Files that are missing in between
  are counted by hours, without the weekend.
- Price scales are known for 108 symbols: FX, gold, silver, platinum, palladium, oil, indices and some
  crypto. Another symbol is refused, because a wrong scale shifts every price by a power of ten.
- One damaged file refuses the whole import and is named.

Unpacking is limited: 100,000 files, half of the free storage, 64 MB for the decoder and 128 MB per file.
The library is XZ for Java 1.13 (0BSD, 169 KB).

Speed on the build machine: 9.6 million ticks (38 MB ZIP) in 7.7 s. Not measured on a phone.

## Download from Dukascopy

Not built. No published terms were found that allow a third-party app to load this feed, and the newest `dukascopy-node` has to pass
a browser check of the site. FOT reads only files that the owner already has.

The layout and the scales were checked against the source of `dukascopy-node` 1.40.0 (MIT). No real file of
Dukascopy was available here. The tests use files written by two different LZMA encoders.

## Repair in the Python tool

`services/dukascopy_ingestor` read the time of a candle as seconds since 1970. Real files count from the
start of the day, month or year, so the tool refused them. It now needs that start.

## Tests

`DatasetFileImporterTest` (8), `H02DatasetControllerTest`, `services/dukascopy_ingestor/tests` (16).

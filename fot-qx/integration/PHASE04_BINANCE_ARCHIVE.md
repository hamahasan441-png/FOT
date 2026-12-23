# Phase 04 increment — crypto history from the public Binance archive

Status: reachable in the app (Research data → "Download crypto history"). Tested against an
in-memory copy of the archive layout. The real host was not reachable from the build environment,
so no live download has been checked yet.

## What it does

The owner chooses market, symbol, timeframe and months, accepts the publisher's terms and starts the
download. The phone fetches the monthly candle files directly; there is no server and no API key.

1. `<file>.zip.CHECKSUM` is fetched, then the ZIP. The ZIP is opened only if its SHA-256 matches.
2. `BoundedZipExtractor` extracts one CSV with fixed size limits.
3. Rows are checked (layout, month, bar length) and converted to milliseconds. Spot files count
   microseconds from January 2025.
4. All months go through `CsvDatasetImporter` as one dataset with quality report and manifest.

After an outage a bar can start before the one before it is complete (BTCUSDT 1H on 11 February 2018).
A decision at the close of the short bar would trade at an earlier price, so the import leaves it out and
the quality report counts it. This holds for every CSV file.

A missing month fails the request instead of leaving a hole. At most five requests per second are
sent. Failures that can pass are repeated up to four times, and `Retry-After` is honoured.

Cancelled, failed or killed runs keep the verified months. The screen offers to continue or to
delete them. The download runs on its own thread, so other research stays available.

## Classification of the source

| Point | Finding |
|---|---|
| Reference | `binance/binance-public-data` at `65789b9bdaf74e065f9db6540296b148be0eac0a` |
| Scripts | MIT. Not used; only the documented file layout. |
| Data terms | Binance Vision Dataset Terms 1.1 (21 December 2026): CC BY-NC-SA 4.0 plus a permission for personal trading with own funds. No sharing, no commercial product. |
| Consequence | The data is never bundled with the app or this repository. Each request needs the owner's acceptance, and the manifest stores licence and attribution. |
| AI providers | Section 4.6 allows a provider to process the data only without keeping it or training on it. The owner must choose a model provider with such terms before sending results derived from it. |
| Decision | PORT (the file format), no dependency added |

## Traded value and taker buy volume

The dataset format stores both when a source has them (`turnover`, `taker_buy_volume`). Traded value
divided by volume is the bar's VWAP. A value that contradicts its bar (VWAP outside low..high, more
bought than traded) is left out and counted in the quality report; the bar stays. Both columns are
part of the dataset ID, so datasets imported earlier keep their ID and a new import of the same
months is a separate, richer dataset.

## What the volume means

`EXCHANGE`: base-asset volume executed on this one venue. It is not the volume of the whole market.
Spot and USD-M perpetual are separate instruments. COIN-M is left out because its volume is counted
in contracts.

## Not covered

- The trade count in the files is not stored.
- Buy volume at each price. What the bars give is described in `PHASE04_BUY_VOLUME.md`.
- Dated futures, trades and order-book files.
- Months that are not over yet. Live candles are a separate source, see `PHASE04_LIVE_DATA.md`.

# Phase 04: decisions about the listed data sources

Checked on 23 December 2026. "Read" means that the terms themselves were read. "Search" means that only a
search result was available, because the site cannot be reached from the build environment.

| Source | Access and price | Terms | Decision |
|---|---|---|---|
| Binance archive (`data.binance.vision`, `binance-public-data`) | Free, no key | CC BY-NC-SA 4.0 with personal trading allowed (read) | Built. The owner accepts the terms, and nothing is bundled or shared |
| Binance spot API (`data-api.binance.vision`) | Free, no key, limit by weight | The same owner, market data only | Built: finished candles. Not tried against the real address |
| Dukascopy | Free feed without a documented agreement for apps | No terms found that allow an app to load it | Files of the owner are imported (BI5, ZIP, CSV). No download |
| `Touhid-HZ/xauusd-tick-data-2024` | Unknown | Not found by search. The repository could not be read here | Not used. The owner can import its files when their licence allows it |
| `yllvar/fx-historical-data` | Unknown | Not found by search. The repository could not be read here | Not used, same as above |
| Tardis (`tardis-node`) | Paid key. The first day of each month is free (search) | Licence agreement, also for free samples (search) | Not built. One day of each month is no basis for research, and a paid key is a decision of the owner |
| Databento | Paid key, plus fees of the exchange for live data (search) | Passes on the terms of each exchange (search) | Not built, for the same reason |
| FRED and ALFRED | Free with a key of the owner | Storing, caching and the development of machine learning with the API are not allowed since June 2024 (search) | Not built. FOT stores its data and fits models, so the terms do not fit |
| CFTC Commitments of Traders | Free, weekly | Data of a US authority; the page about copyright could not be read here | Fits the role "Sentiment & Positioning". Needs access to the pages of the CFTC first, see below |
| Myfxbook community outlook | Free account, 100 requests a day (search) | The terms could not be read | Not built. The numbers cover the accounts of one website, and there is no history to test them |
| XM sentiment | No public API found | Unknown | Not built. Reading web pages without permission is not an option |

## What a use of the CFTC report must respect

- It counts the positions of a Tuesday and is normally published on Friday at 15:30 in New York. A test may
  use it from the publication on, not from the Tuesday.
- It was not published during the shutdown from 1 October to 12 November 2025, and the missing reports came
  later one by one (search). A fixed delay of three days would therefore look into the future. The import needs
  the real publication dates.
- It is weekly. Ten years hold about 520 reports, so only strong effects can be proven.

## Paid or licensed files

A file from any source can be imported through "Choose file". The owner states the licence, and FOT refuses
research on a file whose licence is unknown.

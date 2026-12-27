# Phase 04: decisions about the listed data sources

Checked on 23 December 2026. "Read" means that the terms themselves were read. "Search" means that only a
search result was available, because the site cannot be reached from the build environment.

| Source | Access and price | Terms | Decision |
|---|---|---|---|
| Binance archive (`data.binance.vision`, `binance-public-data`) | Free, no key | CC BY-NC-SA 4.0 with personal trading allowed (read) | Built. The owner accepts the terms, and nothing is bundled or shared |
| Binance spot API (`data-api.binance.vision`) | Free, no key, limit by weight | The same owner, market data only | Built: finished candles, single trades and the order book. Checked against the real address |
| Dukascopy | Free feed without a documented agreement for apps | No terms found that allow an app to load it | Files of the owner are imported (BI5, ZIP, CSV). The free feed is not downloaded. Since 24 December 2026 past bars come through the owner's own login with the official SDK (V5-DEC-14), since 26 December tests download them by themselves (V5-DEC-25), and since 27 December pairs are named and found and live charts load older bars as in FoxTrader, but not through its jetta bot-check route (V5-DEC-26) |
| `Touhid-HZ/xauusd-tick-data-2024` | Unknown | Not found by search. The repository could not be read here | Not used. The owner can import its files when their licence allows it |
| `yllvar/fx-historical-data` | Unknown | Not found by search. The repository could not be read here | Not used, same as above |
| Tardis (`tardis-node`) | Paid key. The first day of each month is free (search) | Licence agreement, also for free samples (search) | Not built. One day of each month is no basis for research, and a paid key is a decision of the owner |
| Databento | Paid key, plus fees of the exchange for live data (search) | Passes on the terms of each exchange (search) | Not built, for the same reason |
| FRED and ALFRED | Free with a key of the owner | Storing, caching and the development of machine learning with the API are not allowed since June 2024 (search) | Not built. FOT stores its data and fits models, so the terms do not fit |
| CFTC Commitments of Traders (`publicreporting.cftc.gov`) | Free, no key, twice a week since 16 December 2026 (search) | Published by a US authority. Its catalog entry names no licence (read). The pages of `www.cftc.gov` refuse automatic reading | Built for the role "Sentiment & Positioning": `PHASE04_POSITIONS.md` |
| Myfxbook community outlook | Free account, 100 requests a day (search) | The terms could not be read | Built later for the OMEGA contract, with the owner's own account (V5-DEC-23). The numbers cover the accounts of one website, and there is no history to test them, so FOT shows them and claims nothing |
| XM sentiment | No public API found | Unknown | Not built. Reading web pages without permission is not an option |

## Paid or licensed files

A file from any source can be imported through "Choose file". The owner states the licence, and FOT refuses
research on a file whose licence is unknown.

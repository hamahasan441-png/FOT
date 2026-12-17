# Forex Integration Status

## Status matrix

| Capability | Status | Evidence / boundary |
|---|---|---|
| Forex session definitions with DST | IMPLEMENTED + unit tested | `SessionCalendar` uses `ZoneId` (e.g. Europe/London) with DST-aware windows; `FOREX_LONDON` template; DST transition covered in tests. |
| Forex tick/bar volume semantics | IMPLEMENTED (honesty) | `BROKER_TICK_VOLUME` stated as broker tick volume, not centralized global Forex volume; never represented as order-flow/institutional executed volume. |
| Bid/Ask handling | IMPLEMENTED (contract) | Dukascopy BI5 tick decoder preserves bid/ask/spread and associated bid/ask volume; `BookSnapshot`/DOM require observed synchronized snapshots. |
| Big Trade | IMPLEMENTED; default demo `FOREX_PROXY_MODE` | Without verified trade sides, uses explicitly labelled uncollapsed bar/tick pressure proxy (`proxyUsed=true`, `isTrueTradeData=false`); no institutional Forex Big Trade claim. |
| Footprint | IMPLEMENTED; demo labelled OHLCV approximation | Forex providers generally do not supply trade-level aggressor sides; footprint default disabled for Forex template; approximation labels visible when enabled by research/replay context. |
| Order flow / CVD | IMPLEMENTED; UNAVAILABLE without side-classified trades | Classification label/notes shown; no estimated delta presented as verified. |
| DOM / heatmap | IMPLEMENTED (observed snapshots only); UNAVAILABLE in demo | Forex template notes that DOM/heatmap require genuine authorized book feed; missing depth never fabricated. |
| Dukascopy offline BI5 ingestor | IMPLEMENTED + 11 Python tests | Tick/candle decode, chunked resume, checksums, CSV/JSON, quality manifest. |
| Dukascopy network ingestion | BLOCKED | Hard-gated by `FOT_DUKASCOPY_LICENSE_CONFIRMED=YES`; no network request made without license confirmation. |
| JForex adapter | IMPLEMENTED (gate only); NOT CONFIGURED / NOT TESTED | `JForexAdapter` read-only gate behind feature flag/license/eligibility/SDK/credentials; SDK absent, runtime connection never attempted. |

## Honest limitation

No centralized Forex tape, Level 2 book or verified aggressor stream is available in this project. Forex analytics therefore stay proxy/approximation/unavailable as appropriate, and all labels say so. Live Forex data and JForex SDK access remain NOT CONFIGURED / BLOCKED.

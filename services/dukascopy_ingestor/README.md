# FOT Dukascopy historical ingestor (Stage A)

Offline-first BI5 decoder and chunked ingestion pipeline. Standard library only for offline use.

- `bi5.py`: BI5 LZMA decoding for ticks (20-byte records `>IIIff`: hour-offset timeMs, ask, bid, askVol, bidVol; requires `hour_start_ms` anchor for UTC epoch) and candles (24-byte records `>IIIIIf`: seconds since the start of the file, open, close, low, high, volume; pass that start as `hour_start_ms`). Explicit price scale (100000 FX, 1000 JPY/metals).
- `ingestor.py`: chunk specs, bounded retries, resume from manifest, SHA-256 checksums, atomic JSON and CSV normalized outputs, optional Parquet output when `pyarrow` is installed (otherwise manifest note `NOT_CONFIGURED`, JSON/CSV remain available), UTC normalization, data-quality manifest (gaps, duplicates, out-of-order, invalid rows).
- Network sources (`https://`, `s3://`) are hard-gated by `FOT_DUKASCOPY_LICENSE_CONFIRMED=YES` after written license confirmation. No undocumented endpoints are scraped.

A completed chunk is replayed from verified BI5 bytes stored beside its manifest in
`<manifest>.chunks/`. Keep that directory with the manifest for offline resume. If a
checkpoint is missing or damaged, the original source must match the recorded checksum.
The row count, quality report and exports cover the complete requested series on every run.
For UTC-normalized ticks, pass the source hour as the fifth spec field, for example
`--spec 'h1|local://ticks.bi5|tick||1699999200000'`.

Run tests:

```
cd services/dukascopy_ingestor
python3 -m unittest discover -s tests -v
```

Status: offline decode/ingest IMPLEMENTED and tested; network ingestion BLOCKED by Dukascopy license/EULA; JForex live NOT CONFIGURED (see `fot-p2.3/06_DUKASCOPY_INTEGRATION.md`).

P2.3.1: an isolated read-only JForex adapter gate lives in `core/p23/src/main/kotlin/com/fot/core/p23/marketdata/JForexAdapter.kt`. It is disabled by default, requires the official SDK on the classpath plus explicit license/eligibility confirmation and environment-only credentials, separates historical and streaming gates, exposes no order API, and never represents Forex tick volume as centralized order flow. SDK/runtime connection remains NOT TESTED and live access remains NOT CONFIGURED.

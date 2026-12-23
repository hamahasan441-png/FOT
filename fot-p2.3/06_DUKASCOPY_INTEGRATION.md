# FOT P2.3 — Dukascopy Integration

Official resources reviewed:
- Historical data export: `https://www.dukascopy.com/api/data/get/historical-data-export`
- Historical market data: `https://www.dukascopy.com/swiss/english/marketwatch/historical/`
- JForex SDK: `https://wiki.dukascopy.com/en/development/get-started-api/use-jforex-sdk/download-jforex-sdk`
- Historical data overview: `https://wiki.dukascopy.com/en/development/strategy-api/historical-data/overview-historical-data/`

License/distribution position: Dukascopy historical data and JForex SDK use Dukascopy terms/EULA and may require written confirmation/credentials. No SDK jar is bundled. No undocumented private endpoint is scraped. Automatic network ingestion is disabled unless the operator explicitly sets `FOT_DUKASCOPY_LICENSE_CONFIRMED=YES` after written license confirmation. The code makes no request when the gate is closed.

Update: the app now reads BI5 files itself, see `fot-qx/integration/PHASE04_BI5_ZIP_IMPORT.md`. The tool below is optional.

## 1. Stage A — Historical ingestion (IMPLEMENTED, offline tested)

Implementation: `services/dukascopy_ingestor/dukascopy_ingestor/{bi5.py,ingestor.py,__main__.py}` with tests in `services/dukascopy_ingestor/tests`.

- BI5 decoding: LZMA-alone decompression with strict record size validation.
  - Tick record: 20 bytes, big-endian `>IIIff` — hour-offset timeMs, ask, bid, askVolume, bidVolume. Tick times are offsets within an hour and require an explicit `hour_start_ms` anchor on `ChunkSpec`/`decode_ticks` for UTC epoch normalization; unanchored decoding retains raw offsets and reports them honestly.
  - Candle record: 24 bytes, big-endian `>IIIIIf` — timeSec, open, close, low, high, volume (Dukascopy field order). The source counts the seconds from the start of the file (day, month or year), so that start is required; an earlier version of the tool read them as epoch seconds and refused real files.
  - Explicit price scale required (for example 100000 for FX, 1000 for JPY/metals). No automatic price-scale guessing.
- Chunked ingestion: `ChunkSpec` (id, local/`https://`/`s3://` source, kind, optional start/end, expected SHA-256, tick hour anchor), maximum 10,000 chunks, maximum 16 MiB per chunk, maximum 3 attempts (bounded retries) per chunk.
- Resume and integrity: existing manifest completed chunks are reused without re-reading source; failed chunks remain retryable; SHA-256 source checksum and deterministic rows checksum; atomic JSON writes (temp file + fsync + rename); failed/corrupt chunks do not claim completion.
- Outputs: atomic normalized JSON (instrument, timeframe, provider, sorted rows, checksum), atomic normalized CSV, and optional Parquet when `pyarrow` is installed. If `pyarrow` is absent, the manifest records `Parquet normalization NOT_CONFIGURED` and no Parquet file is written; JSON/CSV remain available. Local environment has no pyarrow, so Parquet is NOT CONFIGURED (tested fallback).
- Quality manifest: UTC normalization, gap detection, duplicate count, out-of-order count, invalid-row checks (for example crossed bid/ask), issue list, provider identity, license status and source mode.
- Network source gate: `https://` and optional S3 requester-pays (`s3://` with `boto3`, NOT CONFIGURED unless installed) are blocked with status `BLOCKED` and note "No request was made" unless `FOT_DUKASCOPY_LICENSE_CONFIRMED=YES`. This phase status for network ingestion is BLOCKED, not tested against Dukascopy servers.

## 2. Stage B — JForex integration (BLOCKED, not implemented)

Planned design only; no code claims live or SDK connectivity:
- Java adapter using licensed JForex SDK interfaces (`IClient`, `IHistory`, `ITesterClient`) with asynchronous historical reads for large windows, `onTick()` and `onBar()` event ingestion, reconnect/recovery and feature-flagged live subscriptions.
- Requires owner-supplied SDK acceptance/license evidence and authorized Dukascopy credentials. Without them, Stage B is BLOCKED. No subscription is started.
- When implemented later, it must preserve bid, ask, spread, associated volumes, source timestamp and provider identity.

## 3. Data semantics (strict)

- Dukascopy Forex data is not a complete centralized global Forex order book. FOT does not fabricate Level 2 market depth or institutional order flow.
- Tick volume is broker tick volume, not exchange volume; the manifest states this.
- Forex and Crypto data are never silently merged. Cross-provider comparison aligns timestamps and reports incompatibility; provider switches are explicit and recorded.

## 4. Verification and status

- Python tests: 11 pass offline (`cd services/dukascopy_ingestor && python3 -m unittest discover -s tests -v`), covering tick decoding with hour anchor, candle decoding and field order, corrupt BI5, chunk checksum mismatch, chunk resume without re-reading, network license gate with no request, quality rules (gap/duplicate/out-of-order/invalid/crossed spread), CSV normalization and optional Parquet fallback.
- Statuses: offline BI5 decode/ingest IMPLEMENTED and verified by tests; normalized JSON/CSV IMPLEMENTED; Parquet optional (NOT CONFIGURED without pyarrow); Dukascopy network ingestion BLOCKED by license gate; JForex SDK/live adapter BLOCKED (no SDK/credentials); live connection NOT TESTED.

## 5. P2.3.1 update — isolated JForex adapter gate

- `core/p23/src/main/kotlin/com/fot/core/p23/marketdata/JForexAdapter.kt` adds an isolated, read-only configuration gate for the official JForex SDK. No SDK jar, broker DLL or broker SDK dependency is added to the project; `com.dukascopy.api.IEngine` is probed reflectively and is NOT present.
- Gates (all default off): `FOT_JFOREX_ENABLED=YES` feature flag, `FOT_DUKASCOPY_LICENSE_CONFIRMED=YES`, `FOT_JFOREX_ACCOUNT_ELIGIBILITY=YES`, SDK present on classpath, and credentials supplied only as environment variables (`FOT_JFOREX_ACCOUNT_ID`, `FOT_JFOREX_PASSWORD`, `FOT_JFOREX_PIN`). Secret values are never returned, logged or persisted; the redacted summary contains booleans and reason strings only.
- Historical data and live read-only streaming are separate access decisions. Even when all gates pass, status is `CONFIGURED (SDK present; runtime connection NOT TESTED)`; no runtime authentication or subscription is attempted in this phase.
- No order, execution or account-mutation API exists in the adapter. Forex tick volume is always warned as provider tick activity, not centralized global Forex volume; official authorized access only, no bypass endpoints.
- `JForexAdapterTest` (4 tests) verifies fail-closed defaults, BLOCKED on missing license, explicit allowed state only with all gates + SDK, missing-SDK NOT CONFIGURED, and secret redaction.

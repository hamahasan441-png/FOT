# Phase 04 increment — availability-time column in CSV import, catalog and replay

Status: library and storage change delivered with JVM unit tests. No UI change.

## What was added

### CSV import (`catalog/CsvDatasetImporter.kt`)

A CSV file can have an optional availability column. Header aliases:
`available_at`, `availableat`, `availability` (lowercase, as other headers).
Each value is an event timestamp in epoch ms, epoch s or ISO-8601 with offset.
An empty value means "no availability time" (stored as `null`, never guessed).

- A value that does not parse is rejected with row code `INVALID_AVAILABILITY`.
- A value earlier than the row's event time is rejected with row code
  `AVAILABILITY_BEFORE_EVENT`.
- Rejected rows are counted and listed like other row errors; if no row is valid the
  import is rejected with `NO_VALID_ROWS` and nothing is written.

Availability is delivery metadata, not price content. It is not part of the dataset
fingerprint or dataset ID. The same rows with and without the availability column get the
same dataset ID (each catalog keeps its own stored records); inside one catalog the first
import still wins on deduplication.

### Record storage (`DatasetManifest.kt`, `RecordTable.kt`, `DatasetCatalog.kt`)

- `DatasetRecord` has a new trailing field `availableAtMs: Long? = null`, so existing
  constructors are unchanged.
- `RecordTable` stores availability in a primitive `LongArray` with a "no value"
  sentinel; `availableAt(i)` returns `Long?`. `sameValues` now compares availability, so
  duplicate rows with different availability count as conflicting duplicates.
- `records.csv` has a new trailing column `available_at`. Old files with the former
  11-column layout still load with `availableAtMs = null`. Writing always emits the new
  column (empty when unknown). The streaming `candles()` reader is unchanged; it reads
  only the first six fields.

### Replay (`quant/replay/EventReplayer.kt`)

`CatalogEventSource` passes the stored availability time into `ReplayTrade` and
`ReplayQuote` (`availableAtMs`). Rows without a value stay `null` and use their event time
against an `asOfMs` cap, as described in
[PHASE04_REPLAY_AVAILABILITY.md](PHASE04_REPLAY_AVAILABILITY.md).

## Tests

New `core/p23/src/test/kotlin/com/fot/core/p23/marketdata/AvailabilityColumnImportTest.kt`
(5 tests):

1. Availability column with epoch ms, ISO-8601 and empty values imports, round-trips
   through `records.csv`, and drives the replay `asOfMs` cap.
2. Bad availability values give `INVALID_AVAILABILITY` and `AVAILABILITY_BEFORE_EVENT`;
   an all-bad file is rejected with `NO_VALID_ROWS`.
3. An old 11-column `records.csv` file still loads with `availableAtMs = null` and intact
   values.
4. Availability does not change the fingerprint or dataset ID. (Changed later: it is part of the
   dataset ID, see [PHASE03_POINT_IN_TIME_REPAIRS.md](PHASE03_POINT_IN_TIME_REPAIRS.md).)
5. Duplicate rows that differ only in availability count as conflicting duplicates;
   identical duplicates do not.

Commands and results in this workspace:

| Check | Result |
|---|---|
| targeted tests (`AvailabilityColumnImportTest`, `DatasetCatalogTest`, `ReplayAvailabilityIdentityTest`) | `BUILD SUCCESSFUL`, exit 0; 38 tests, 0 failures |
| `./gradlew :core:p23:test` | `BUILD SUCCESSFUL`, exit 0; 360 tests, 7 skipped, 0 failures |
| `python3 tools/phase2/scan_phase2.py` … `tools/phase24/scan_phase24.py` | PASS (6, 8, 7, 9, 9 checks; 0 failed) |

## Remaining Phase 04 work

- No provider adapter change. A pure feed call policy for rate limits, retry backoff and
  stale-feed freshness exists (see [PHASE04_FEED_CALL_POLICY.md](PHASE04_FEED_CALL_POLICY.md)),
  but no live or streaming adapter calls it yet.
- No import screen field for availability (CSV column only).
- An explicit exchange calendar (sessions, holidays, early closes) was added for gap
  detection later (see [PHASE04_EXCHANGE_CALENDAR.md](PHASE04_EXCHANGE_CALENDAR.md));
  intraday break handling is still not covered.
- Corporate-action adjustment status was added in a later increment (see
  [PHASE04_CORPORATE_ACTIONS.md](PHASE04_CORPORATE_ACTIONS.md)); there is no UI field for it yet.
- No device or instrumentation test.

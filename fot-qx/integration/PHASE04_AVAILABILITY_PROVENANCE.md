# Phase 04 increment — canonical availability time and source revision

Status: library and catalog change delivered with JVM unit tests. Not wired to a UI.

## What was added

### Canonical event fields (`MarketDataContracts.kt`)

`CanonicalMarketEvent` has two new fields with defaults, appended after `provenance` so existing
constructors and JSON stay valid:

- `availableAtMs: Long? = null` — earliest time the event could be known to a decision.
- `sourceRevision: String? = null` — source revision for the event.

`DataProvenance` has a new field `sourceRevision: String? = null` (file revision, upstream
commit, export id). Existing JSON without these fields decodes with `null`.

### Normalizer (`MarketDataNormalizer.normalize`)

- Availability time: a source-supplied `availableAtMs` is kept. When it is missing, the
  normalizer fills it with the event's receive time (when FOT first had the event). That value
  never looks ahead and is not a market-time guess.
- A supplied `availableAtMs` earlier than `eventTimestampMs` is impossible; the event gets the
  `CLOCK_SKEW` flag and its quality is not `VALID`.
- Source revision is trimmed; blank text becomes `null`. An event with no revision uses
  `provenance.sourceRevision`. A revision on the event is also copied into the provenance when
  the provenance had none.

### Catalog import and adapters

- `CsvImportRequest` has a new optional `sourceRevision`.
- `DatasetSemanticsGuard` rejects a bad revision with `INVALID_SOURCE_REVISION`: blank text,
  more than 128 characters, or ISO control characters. Valid text is trimmed.
- `DatasetManifest` has a new optional `sourceRevision` (added with a default; schema version
  stays `1`).
- The importer stores the revision in both the manifest and `qualityReport.provenance`
  (`DataProvenance.sourceRevision`). `DatasetAdapters.toCanonicalDataset` keeps it in the
  fallback provenance and `provenanceNote` adds `; source revision …` when present.
- Source revision is not part of the dataset ID: the same bytes from the same instrument and
  venue still deduplicate to the existing dataset and keep its first manifest, like licence.

## Tests

New `core/p23/src/test/kotlin/com/fot/core/p23/marketdata/CanonicalAvailabilitySourceRevisionTest.kt`
(5 tests):

1. Normalizer fills availability from receive time, keeps explicit source values, and trims or
   nulls source revision.
2. Availability before the event time sets `CLOCK_SKEW` and quality is not `VALID`.
3. Canonical event JSON round trip; old JSON without the new fields decodes with `null`.
4. Importer stores the trimmed revision in manifest, provenance, provenance note and canonical
   dataset; old manifest/provenance JSON without the field decodes with `null`; dedup keeps the
   first manifest; a fresh catalog stores `null` rather than an empty string.
5. Invalid revisions are rejected before reading the file and write nothing; the maximum length
   of 128 characters is accepted.

Commands and results in this workspace:

| Check | Result |
|---|---|
| Targeted tests (`CanonicalAvailabilitySourceRevisionTest`, `DatasetSemanticsGuardTest`, `MarketDataContractTest`, `DatasetCatalogTest`) | `BUILD SUCCESSFUL`, exit 0; 43 tests, 0 failures |
| `python3 tools/phase2/scan_phase2.py` | PASS (6 passed, 0 failed) |
| `./gradlew :core:marketdata:test :core:autonomous:test :core:p23:test` | `BUILD SUCCESSFUL`, exit 0; 539 tests, 8 skipped, 0 failures |
| `./gradlew :feature:autonomous:compileDebugKotlin` | `BUILD SUCCESSFUL`, exit 0 |
| `python3 tools/phase21/scan_phase21.py` … `tools/phase24/scan_phase24.py` | PASS (8, 7, 9, 9 checks; 0 failed) |

### Full affected-module run

After this increment the three affected JVM modules report 539 tests, 8 skipped
(benchmarks), 0 failures; `CanonicalAvailabilitySourceRevisionTest` adds 5. The Android feature
module still compiles. No existing test needed a change.

## Remaining Phase 04 work

- The import screen now sends `sourceRevision` and `instrumentType` (see
  [PHASE04_IMPORT_UI_FIELDS.md](PHASE04_IMPORT_UI_FIELDS.md)); it was not viewed on a device.
- Replay events and `ReplayIdentity` gained availability time, `instrumentType` and
  `sourceRevision` in later increments (see
  [PHASE04_REPLAY_AVAILABILITY.md](PHASE04_REPLAY_AVAILABILITY.md)). Catalog replay still uses
  row order. CSV import and the catalog now store a per-row availability time, and catalog
  replay passes it to replay events (see
  [PHASE04_AVAILABILITY_COLUMN.md](PHASE04_AVAILABILITY_COLUMN.md)).
- An explicit exchange calendar (sessions, holidays, early closes) was added for gap
  detection later (see [PHASE04_EXCHANGE_CALENDAR.md](PHASE04_EXCHANGE_CALENDAR.md));
  intraday break handling is still not covered.
- A pure feed call policy exists for rate limits, reconnects and stale feeds (see
  [PHASE04_FEED_CALL_POLICY.md](PHASE04_FEED_CALL_POLICY.md)); no live adapter uses it yet.
- Corporate-action adjustment status was added in a later increment (see
  [PHASE04_CORPORATE_ACTIONS.md](PHASE04_CORPORATE_ACTIONS.md)).
- No device or instrumentation test.

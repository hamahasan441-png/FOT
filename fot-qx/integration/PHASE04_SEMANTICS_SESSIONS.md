# Phase 04 increment — dataset semantics guard and FX session gaps

Status: library capability delivered with JVM unit tests. Not wired to a UI and not a
complete exchange calendar.

## What was added

### Instrument, venue and volume-meaning guard (`catalog/DatasetSemanticsGuard.kt`)

The CSV importer now refuses metadata that could let two different instruments look like
one dataset. The check runs before the file is read; a rejection writes nothing.

| Code | Rule |
|---|---|
| `MISSING_METADATA` | Instrument, venue and source must not be blank. |
| `INVALID_TIMEZONE` | `timezoneOfSession` must be `UTC`/`GMT`/`Z`/`Etc/UTC` or an IANA region such as `Europe/London`. Fixed offsets (`+02:00`), abbreviations (`EST`) and unknown names are refused. |
| `VENUE_INSTRUMENT_TYPE_CONFLICT` | A known futures-exchange venue token (`COMEX`, `CME`, `NYMEX`, `CBOT`, `ICE`, `EUREX`, `LIFFE`, `TOCOM`, `SHFE`, `DCE`, `CZCE`, `INE`, `DGCX`, `CBOE`, `CFE`) requires `instrumentType = FUTURES`. Spot gold and COMEX gold futures are different instruments. Unknown venues are not guessed. |
| `SPOT_EXCHANGE_VOLUME` | Spot FX and spot metals (`assetClass` FX or METAL, `instrumentType` not FUTURES) cannot claim `volumeSemantics = EXCHANGE`. Use `TICK_COUNT`, `UNKNOWN`, `ABSENT`, or declare `FUTURES` for an exchange-traded contract. |
| `SYNTHETIC_EXCHANGE_VOLUME` | A synthetic dataset cannot claim exchange-reported volume. |
| `SYNTHETIC_VOLUME_ON_REAL_DATA` | A non-synthetic dataset cannot claim synthetic volume. |

`CsvImportRequest` has a new optional `instrumentType` (default `UNKNOWN`). `DatasetManifest`
has a new optional `instrumentType` field (default `UNKNOWN`); the schema version stays `1`
because the field is additive and existing manifests decode with the default.

Dataset IDs now include the instrument identity: instrument, asset class, venue and
`instrumentType` (not only fingerprint, symbol and resolution). The same candles imported as
spot gold and as COMEX gold futures, or from two venues, get two dataset IDs and both stay
in the catalog. Re-importing the identical request still deduplicates to the same ID.
Existing catalog entries keep their stored IDs and remain readable.

### DST-aware FX weekend closure (`marketdata/MarketSessions.kt`, `DataQualityEngine.kt`)

- `MarketSessions.isFxWeekendClosure(timestampMs)` marks Friday 17:00 (inclusive) to Sunday
  17:00 (exclusive) in `America/New_York` local time. Zone rules move the UTC boundary with
  US daylight saving time: Friday 22:00 UTC to Sunday 22:00 UTC in winter; 21:00 UTC in
  summer.
- `DataQualityValidator.validateSeries` accepts an optional `expectedClosure` test
  (default `null`, so existing callers and provider paths are unchanged). Missing bar slots
  inside an expected closure are counted in the new `SeriesQualityReport.expectedClosureBars`
  field and are not added to `gaps` or `GAP_DETECTED`. A mixed gap keeps only the unexpected
  missing-bar count.
- The importer applies the rule only to non-synthetic FX datasets whose `instrumentType` is
  not `FUTURES`. Synthetic FX data and futures keep the plain gap rule.

Limits: holidays and intraday broker rollover breaks are not covered (no licensed calendar
is available). Spot metals, futures sessions and exchange holidays are not covered. A bar
present during a closure is not rejected. The gap range of a mixed gap still spans the
closure; only the missing-bar estimate excludes closure slots.

## Tests

New `core/p23/src/test/kotlin/com/fot/core/p23/marketdata/DatasetSemanticsGuardTest.kt`
(6 tests):

1. Timezone validation table and rejection before reading the file; `Europe/London` stored.
2. Futures venues require `FUTURES`; spot FX/metals refuse exchange volume; honest
   combinations import with the declared type.
3. Synthetic flag and volume meaning must agree; blank instrument or venue refused.
4. Same candles for spot and futures gold (and different declared types) get separate
   dataset IDs; re-import still deduplicates; schema version unchanged.
5. FX weekend gaps are excluded in both winter (EST) and summer (EDT), proving the DST
   boundary; quality is `VALID` with `expectedClosureBars = 48`.
6. A weekday FX gap, a futures gap and a synthetic FX gap still report `GAP_DETECTED`.

Commands and results in this workspace:

| Check | Result |
|---|---|
| `./gradlew :core:p23:test --tests "com.fot.core.p23.marketdata.DatasetSemanticsGuardTest" --tests "com.fot.core.p23.marketdata.DatasetCatalogTest" --tests "com.fot.core.p23.marketdata.PointInTimeCatalogTest"` | `BUILD SUCCESSFUL`, exit 0 |
| `python3 tools/phase2/scan_phase2.py` | PASS (6 passed, 0 failed) |
| `./gradlew :core:marketdata:test :core:autonomous:test :core:p23:test` | `BUILD SUCCESSFUL`, exit 0; 534 tests, 8 skipped, 0 failures |
| `./gradlew :feature:autonomous:compileDebugKotlin` | `BUILD SUCCESSFUL`, exit 0 |
| `python3 tools/phase2/scan_phase2.py` … `tools/phase24/scan_phase24.py` | PASS (6, 8, 7, 9, 9 checks; 0 failed) |

### Full affected-module run

After this increment the three affected JVM modules report 534 tests, 8 skipped
(benchmarks), 0 failures; `DatasetSemanticsGuardTest` adds 6. One existing test failed
first: `ResearchProtocolTest.theCommittedExampleDossierMatchesTheSchemaAndTheMarkdownExport`,
because the committed R04 example dossier embeds the dataset ID and derived hashes. The
example was regenerated with the test's own `FOT_WRITE_R04_EXAMPLE=1` hook and the test
passes again. In the diff only IDs and hashes changed; the dataset fingerprint
`fp2:3f245a17601e…` stayed the same. The regenerated files are
`fot-v5/delivery/examples/R04_example_dossier.json` and `.md`.

## Remaining Phase 04 work

- The import screen gained venue, instrument type and source revision fields in a later
  increment (see [PHASE04_IMPORT_UI_FIELDS.md](PHASE04_IMPORT_UI_FIELDS.md)); it was not
  viewed on a device. There is still no automatic instrument-type guess.
- An explicit exchange calendar (sessions, holidays, early closes) was added for gap
  detection later (see [PHASE04_EXCHANGE_CALENDAR.md](PHASE04_EXCHANGE_CALENDAR.md)); no
  holiday list is bundled and intraday break handling is still not covered.
- A pure feed call policy exists for rate limits, reconnects and stale feeds (see
  [PHASE04_FEED_CALL_POLICY.md](PHASE04_FEED_CALL_POLICY.md)); no live or streaming adapter
  uses it yet.
- Follow-up increment (see [PHASE04_AVAILABILITY_PROVENANCE.md](PHASE04_AVAILABILITY_PROVENANCE.md))
  adds canonical event availability time and source revision, with catalog provenance.
- No device or instrumentation test.

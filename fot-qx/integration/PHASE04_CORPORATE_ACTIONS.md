# Phase 04 increment — corporate-action adjustment status

Status: library and catalog change delivered with JVM unit tests. No UI field.

## What was added

### Enum and manifest (`catalog/DatasetManifest.kt`)

New `CorporateActionAdjustment` enum:

| Value | Meaning |
|---|---|
| `NOT_APPLICABLE` | The instrument has no corporate actions (for example spot FX or crypto). |
| `UNADJUSTED` | Raw prices; splits and dividends are not adjusted. |
| `ADJUSTED` | Prices are adjusted for corporate actions by the source. |
| `UNKNOWN` | Adjustment status unknown. |

`DatasetManifest` has a new trailing field `corporateActionAdjustment` with default
`UNKNOWN`. The schema version stays `1`; old manifests decode with `UNKNOWN`.

### Import request and guard (`CsvDatasetImporter.kt`, `DatasetSemanticsGuard.kt`)

- `CsvImportRequest` has a new optional `corporateActionAdjustment` (default `UNKNOWN`).
- `CORPORATE_ACTION_STATUS_REQUIRED`: a non-synthetic equity dataset (`assetClass =
  EQUITY` or `instrumentType = EQUITY`) must state `ADJUSTED` or `UNADJUSTED`. `UNKNOWN`
  and `NOT_APPLICABLE` are rejected before the file is read, and nothing is written.
- `SYNTHETIC_CORPORATE_ACTION_STATUS`: synthetic data cannot claim `ADJUSTED` or
  `UNADJUSTED`; use `NOT_APPLICABLE` or `UNKNOWN`.

### Storage, quality report and provenance

- The importer stores the chosen status in the manifest.
- An unadjusted non-synthetic equity dataset gets a quality-report issue: "Prices are
  unadjusted for corporate actions: a split or dividend can look like a price jump."
- `DatasetAdapters.provenanceNote` adds `; corporate actions: <label>` when the status is
  not `UNKNOWN`. Notes for datasets with the default stay unchanged.
- The status is not part of the dataset fingerprint or dataset ID. Re-importing the same
  bytes with another status deduplicates to the first manifest, like licence and source
  revision.

No corporate-action dates, split factors or dividend amounts are stored or applied yet.

## Tests

New `core/p23/src/test/kotlin/com/fot/core/p23/marketdata/CorporateActionAdjustmentTest.kt`
(5 tests):

1. Equity import rejects `UNKNOWN` and `NOT_APPLICABLE` with
   `CORPORATE_ACTION_STATUS_REQUIRED` and writes nothing; `ADJUSTED` and `UNADJUSTED`
   import, with the expected note and the unadjusted-price issue.
2. Synthetic data cannot claim `ADJUSTED` or `UNADJUSTED`; `NOT_APPLICABLE` and `UNKNOWN`
   are accepted.
3. Manifest JSON round trip keeps the value; JSON without the field decodes as `UNKNOWN`.
4. Adjustment status is not part of the dataset ID; dedup keeps the first manifest.
5. Non-equity FX import keeps `UNKNOWN` and has no corporate-action note or issue.

Commands and results in this workspace:

| Check | Result |
|---|---|
| targeted tests (`CorporateActionAdjustmentTest`, `DatasetSemanticsGuardTest`, `AvailabilityColumnImportTest`) | `BUILD SUCCESSFUL`, exit 0; 16 tests, 0 failures |
| `./gradlew :core:p23:test` | `BUILD SUCCESSFUL`, exit 0; 370 tests, 7 skipped, 0 failures |
| `python3 tools/phase2/scan_phase2.py` … `tools/phase24/scan_phase24.py` | PASS (6, 8, 7, 9, 9 checks; 0 failed) |

## Remaining Phase 04 work

- No corporate-action adjustment calculation (split/dividend factors, ex-dates); the
  status is a declaration only.
- The import screen gained a corporate-action status field and the builder now sets
  `AssetClass.EQUITY` for `InstrumentType.EQUITY` (not viewed on a device).
- An explicit exchange calendar (sessions, holidays, early closes) was added for gap
  detection (see [PHASE04_EXCHANGE_CALENDAR.md](PHASE04_EXCHANGE_CALENDAR.md)); intraday
  break handling is still not covered.
- No live adapter calls the feed call policy yet.
- No device or instrumentation test.

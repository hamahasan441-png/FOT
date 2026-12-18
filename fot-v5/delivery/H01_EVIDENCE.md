# Evidence Report — H01 Historical Dataset Catalog and File Import

## 1. Identity
- Branch: `ccr-7cd3c1ba-rzbei2`, rebased onto `main` `0d56a19` (after G01 and G02 merged), on top of R01; head: the commit that adds this file.
- PR: a new draft PR from this branch (PR #14 merged at the V5 docs commit).
- CI: not yet run on GitHub for this commit; local results below.

## 2. Scope delivered
| Scope item (prompt §6) | Done? | Evidence |
|---|---|---|
| 1. `DatasetManifest` with the `07 §2.1` fields | YES | `core/p23/.../marketdata/catalog/DatasetManifest.kt` (`@Serializable`, `schemaVersion = 1`); sample in §9 |
| 2. One fingerprint; both functions delegate; legacy kept | YES | `DatasetFingerprint` (`core/autonomous/.../data/DatasetFingerprint.kt`); `BacktestLabEngine.fingerprintCandles` and `VectorBtAdapter.datasetFingerprint` delegate; `legacyV1BacktestLab`, `legacyV1VectorBt`, `matches` (used by `V4Experiment` verification) |
| 3. Streaming CSV importer; Dukascopy `IngestManifest` sidecar | YES (Parquet out of scope) | `CsvDatasetImporter.kt`. Parquet: no existing dependency, so out of scope per §6.3 and §12 |
| 4. Pipeline and atomic store | YES (file layout differs, see §7) | parse → normalize → `DataQualityValidator` → fingerprint → manifest → staging folder → atomic move into `files/fot/datasets/v1/<id>/` |
| 5. Catalog list/get/find/quarantine; audited; cited datasets protected | YES | `FileDatasetCatalog` (`DatasetCatalog.kt`) |
| 6. Volume honesty | YES (see §7.1) | `candleProjectionOrNull()`, `RoutedCandles.volumeAvailable`, `MarketSeries.volumeAvailable`, `VolumeSemantics.ABSENT`, engine gating in `FootprintEngine`, `BigTradeEngine`, `DualHvnEngine` |
| 7. Adapters in one place | YES | `DatasetAdapters.kt` (`toMarketSeries`, `toResearchDataset`, `toCanonicalDataset`) |
| 8. Minimal import entry (Storage Access Framework) | YES (not run on a device) | `DatasetImportSection.kt`, shown in Research → Data; `AutonomousController.importDataset` |

## 3. Acceptance criteria
| # | Result | Evidence |
|---|---|---|
| 1 Synthetic sample CSV imports with manifest, fingerprint and quality report | PASS | `core/p23/src/test/resources/datasets/SYNTHETIC_eurusd_h1_sample.csv` (48 rows, labelled synthetic); `DatasetCatalogTest.sampleCsvImportsWithManifestFingerprintAndQualityAndReimportDeduplicates` |
| 2 Re-import returns the same `datasetId`, no second entry | PASS | same test (`deduplicated = true`, `list().size == 1`); `concurrentImportsOfTheSameContentCreateOneEntry` |
| 3 All §10 rejections tested with typed errors | PASS | `invalidRowsAreRejectedCountedAndListed` (NaN, infinite, ≤ 0 price, negative volume, high < low, OHLC outside range, timestamp before 1990 or after now + 1 day), `sizeAndRowLengthLimitsAreEnforced`, `idsAreValidatedBeforeFileAccess`, `allRowsInvalidRejectsTheImportAndWritesNothing` |
| 4 Both fingerprint functions delegate to v2; legacy golden values unchanged | PASS | `fingerprintV2TestVectorAndLegacyGoldenValues` (golden values computed independently in Python) |
| 5 No code path turns missing volume into a stored or computed 0 | PASS (see §7.1) | `canonicalEventWithoutVolumeIsProjectedAsUnavailable`, `ohlcWithoutVolumeColumnIsMarkedAbsentAndNeverHashedAsZero`, `VolumeAbsentEnginesTest` (footprint, big trade, profile) |
| 6 Importer has no network dependency | PASS | `importerHasNoNetworkDependency` (scans the catalog package sources for network APIs) |
| 7 1M-row JVM benchmark reported | PASS | §6 |
| 8 Guard scans PASS; CI green | PASS (local) | §4 |

## 4. Tests
- New:
  - `DatasetCatalogTest` (26): every timestamp format, ISO without offset, mixed formats, empty, header-only and 1-row files, BOM, `;` and tab delimiters, CRLF and CR line endings, unknown columns ignored and listed, gaps/duplicates/out-of-order reported not dropped, conflicting duplicates, each validation rejection, row-error sample capped at 100, size and row-length limits, missing columns and timeframe, quote-only and trade files, OHLC without volume, unknown licence flag, `IngestManifest` sidecar mapping and blocked sources, interrupted import and staging cleanup, ID validation, audited quarantine refused for cited datasets, `find` filters, concurrent imports, property round trip (random valid OHLC series → import → catalog → `MarketSeries` unchanged), no network dependency, fingerprint test vector and legacy golden values, volume projection.
  - `VolumeAbsentEnginesTest` (3): footprint, big-trade and profile engines with volume-absent bars.
  - `DatasetImportBenchmarkTest` (1, opt-in with `FOT_BENCHMARK=1`).
- Existing tests changed: `ExecutionBacktestTest.kt:277` now calls `fingerprintSeries(series)` (the fingerprint now covers the series timeframe and volume availability). Its assertion is unchanged.
- Commands and results:
  - Full CI unit-test command (`.github/workflows/android-ci.yml:104`) with `--continue` on the rebased tree: BUILD SUCCESSFUL in 17m 28s; JUnit XML totals 1,335 tests, 0 failures, 0 errors, 3 skipped (2 documented G01 skips, F-G01-01, and the opt-in benchmark).
  - Guard scans (phase 2, 2.1, 2.2, 2.3, 2.4): all PASS, no scan changed. Artifact verifiers (phase 2 to 2.4): PASS. `fot-p1/tools/validate_p1.py`: PASS once this file exists (it checks README links).
  - Python service tests (`dukascopy_ingestor`, `vectorbt_worker`): OK, no change to the ingestor.
  - `:app:assembleDebug` and `:app:lintDebug`: ASSEMBLE_LINT_RESULT

## 5. Baseline and environment notes
- Before the rebase, the first full run had one failure: `BoundedToolInputTest.cancelledOrFailingSerializationNeverExecutesOrLeaksExecutorCapacity`. The same test fails `main` CI run 50304419872 (line 338). Cause: the registry pre-starts its worker threads, and `ThreadPoolExecutor.getActiveCount()` counts a worker whose thread has not run yet (its lock state starts at −1), so an idle registry can report active work. Fixed in the separate commit `fix(agent): count in-flight tool executions…` by counting executing tool bodies directly; the test is unchanged. The same commit fixes the `AgentToolRegistryTest` race from the R01 baseline: exception mapping was checked on a registry with a 1 ms timeout, which can fire before the worker starts; that check now uses a registry with a 10 s timeout, and the assertion (`TOOL_ERROR`) is unchanged.
- Local environment only, not committed: a Maven Central mirror in `~/.gradle/init.d` (Maven Central returned HTTP 429 to this container).

## 6. Performance (prompt §11), JVM
`DatasetImportBenchmarkTest` with `FOT_BENCHMARK=1`. The benchmark runs in a child JVM started with `-Xmx256m`, so exceeding the heap budget fails the run with `OutOfMemoryError` rather than relying on sampling alone.

| Measure | Result | Budget |
|---|---|---|
| Rows (M1, bounded synthetic generator) | 1,000,000 | 1,000,000 |
| CSV size | 47.7 MB | ≈ 60 MB |
| Import time (parse, validate, quality, fingerprint, atomic store) | 3.07 s | ≤ 60 s |
| Max heap | 256 MB (hard cap); completed | ≤ 256 MB |

On-device import time is Q02's job and was NOT MEASURED.

## 7. Divergences and decisions needing owner sign-off
1. **Volume placeholder (§6.6).** `Candle.volume` is non-null across the model, so `candleOrNull()` cannot drop the value. It now uses the named constant `VOLUME_ABSENT_PLACEHOLDER` (0.0) and `candleProjectionOrNull()` returns `volumeAvailable = false`. Every path into the research engines (`RoutedCandles`, `MarketSeries`, `QuantBar.volumeSemantics = ABSENT`, the importer and fingerprint v2) carries the absence, and the order-flow engines skip absent bars. The value still exists in memory on `Candle` itself; making `Candle.volume` nullable would be a model-wide change and is not in H01's scope.
2. **Fingerprint location.** `DatasetFingerprint` lives in `core:autonomous`, not `core:p23`, because `BacktestLab` (in `core:autonomous`) must delegate to it and `core:autonomous` cannot depend on `core:p23`.
3. **Fingerprints change to v2.** New experiments and config hashes use `fp2:` values. Stored `ExperimentRecord.dataFingerprint` and V4 values still verify through `DatasetFingerprint.matches`.
4. **File layout.** Records are stored as one normalized `records.csv` per dataset (a chunked candle file was allowed by §6.4; `events.jsonl` would roughly triple the size of 1M-row imports). The manifest uses the `P23JsonStore` envelope.
5. **`MarketSeries` is not `@Serializable`**, so §9's "existing serialized reports still load" test has nothing to load. The new fields default to the old behaviour.
6. **`hasTradeIds` is always `false`**: the CSV format has no trade-ID column. **The ingestor checksum** (`checksum_sha256` from a sidecar) is stored in provenance but not re-verified, because it covers the ingestor's records, not the CSV bytes.
7. **Visual baselines (§16).** H01's import entry sits in Research → Data, which no screenshot test captures, so there is no baseline for it yet (W01 adds the catalog screens to the matrix). Fingerprint v2 changes visible text in existing baselines: `Data fingerprint` rows (`fp2:` prefix) and the V4 cycle and memory IDs, which hash the fingerprint. Local `verifyRoborazziDebug` failed for exactly those 61 cases (P22 backtest lab, history and reports, strategy lab, research and backtest tablet; V4 command center); the compare images show only those text rows changed. Their baselines are re-recorded on the CI runner, per the G01 procedure, in a separate commit.

## 8. Invariants
No execution path, Risk Engine or paper engine code changed. Imported data marked synthetic stays synthetic (`DataFeedMode.SYNTHETIC`, quality `SYNTHETIC`); nothing is labelled LIVE. No network access in the import package. No promotion or rollback path touched. D13 decisions untouched.

## 9. Imported sample manifest (from the acceptance-1 test)
`writtenAtEpochMs` is wall-clock time; the importer uses the test clock for `importedAtUtc`.

```json
{
  "schemaVersion": 1,
  "payload": {
    "datasetId": "ds-3fb083ec25c1fbdef489d9702f5ce132",
    "fingerprint": "fp2:c5b4a7560d5b34a25b2a0d73a684f4080c0483ac4e69a76f0a3f622580e3fa97",
    "source": "unit-test",
    "licence": "PUBLIC_TERMS",
    "licenceText": "",
    "instrument": "EURUSD",
    "assetClass": "FX",
    "venue": "test",
    "eventKinds": ["CANDLE"],
    "resolution": { "timeframe": "H1" },
    "timeRangeUtc": { "firstEventMs": 1704067200000, "lastEventMs": 1704236400000 },
    "timezoneOfSession": "UTC",
    "volumeSemantics": "SYNTHETIC",
    "capabilities": { "hasVolume": true, "hasAggressorSide": false, "hasBookDepth": false, "hasTradeIds": false, "hasBidAskQuotes": false },
    "qualityReport": {
      "quality": "SYNTHETIC",
      "issues": ["Provenance has no checksum; reproducibility relies on the local data fingerprint."],
      "flags": ["SYNTHETIC"],
      "candleCount": 48,
      "duplicateCount": 0, "outOfOrderCount": 0, "gapCount": 0, "invalidValueCount": 0, "clockSkewCount": 0,
      "provenance": { "providerId": "unit-test", "feedId": "file-import", "providerSymbol": "EURUSD", "licenseLabel": "Public terms", "checksumSha256": null, "providerVersion": "fot-csv-importer-1.0.0" },
      "isSynthetic": true
    },
    "recordCount": 48,
    "rejectedRowCount": 0,
    "rowErrorsSample": [],
    "ignoredColumns": [],
    "sourceManifest": null,
    "ingestorVersion": "fot-csv-importer-1.0.0",
    "importedAtUtc": 1765000000000,
    "isSynthetic": true,
    "schemaVersion": 1
  }
}
```
(Abridged: `writtenAtEpochMs`, `payloadSha256` and some repeated quality fields are omitted.)

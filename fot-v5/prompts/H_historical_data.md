# Track H — Historical Data Foundation Prompts

Issue each prompt as: Global Preamble (`09 §3`) + prompt (re-baselined per `09 §4`) + Evidence Report (`09 §5`).
Baseline: commit `b61b08d`, 2026-12-18. Audit: `02_INTELLIGENCE_AND_RESEARCH_AUDIT.md`. Target design: `07_HISTORICAL_INTELLIGENCE_ARCHITECTURE.md §2`.

D13-04 (historical data providers) is UNDECIDED. Track H therefore adds **no network data source**. The only way data enters is a file the owner already holds and imports. Dukascopy stays behind its existing licence gate (`FOT_DUKASCOPY_LICENSE_CONFIRMED`, `services/dukascopy_ingestor/dukascopy_ingestor/ingestor.py:21`).

---

## H01 — Historical Dataset Catalog and File Import

**Track** H · **Depends on** — · **Owner decisions** D13-04 only for network sources (file import is not blocked) · **Size** L

### 1. Task objective
Let the owner import a historical market-data file into an immutable, fingerprinted dataset with a mandatory licence and provenance record and a quality report. Every research engine can then cite exactly which data it used.

### 2. Product context
Directive §1 (historical data intelligence: "use historical data as the foundation of learning"). Today all research runs on synthetic fixtures (`02 §2`). Roadmap `08` H01, Wave 0.

### 3. Existing architecture
- Canonical contract (target): `CanonicalDataset` (`core/p23/marketdata/MarketDataContracts.kt:174-187`), `CanonicalMarketEvent` (`:105-150`), `DataProvenance` (`:69-78`, has `licenseLabel` and `checksumSha256`), `SeriesQualityReport` (`:213`), `CanonicalEventKind` (`:35`), `DataFeedMode` (`:32`), `InstrumentMapping` (`:57-66`, `tickSize`, `sessionProfile`).
- Quality: `DataQualityEngine` (`core/p23/marketdata/DataQualityEngine.kt`). The P2 equivalents are `MarketDataNormalizer`, `TimestampValidator`, `DuplicateDetector`, `GapDetector` and `DataQualityReport` (`core/marketdata/NormalizationAndQuality.kt`).
- Research-facing types: `ResearchDataset` (`core/p23/research/ResearchContracts.kt:26-38`); `MarketSeries` (`core/autonomous/execution/BacktestLab.kt:14-24`, already carries `isSynthetic`, `volumeSemantics`, `dataWarnings`).
- Fingerprints (duplicated, `02 §5`): `BacktestLabEngine.fingerprintCandles` (`BacktestLab.kt:289`) and `VectorBtAdapter.datasetFingerprint` (`ResearchContracts.kt:219`) give different hashes for the same candles.
- Storage patterns: `P23JsonStore` (`core/p23/storage/P23JsonStore.kt`, load/save/quarantine with backup) and `FileCandleStore` (`core/marketdata/FileCandleStore.kt`).
- Offline producer: the Python Dukascopy ingestor writes CSV/JSON/Parquet with an `IngestManifest` (`ingestor.py:80-97`: `license_status`, `checksum_sha256`, quality summary).
- Defect: `CanonicalMarketEvent.candleOrNull()` substitutes `volume ?: 0.0` (`MarketDataContracts.kt:147`); `Candle.volume` is non-null (`core/model/Market.kt:95`). See `02 §5.1`.

### 4. Relevant files and modules
**NEW** `core/p23/src/main/kotlin/com/fot/core/p23/marketdata/catalog/` (`DatasetManifest.kt`, `DatasetCatalog.kt`, `CsvDatasetImporter.kt`, `DatasetFingerprint.kt`); `MarketDataContracts.kt`; `DataQualityEngine.kt`; `ResearchContracts.kt`; `BacktestLab.kt` (`fingerprintCandles`); `core/marketdata/*` (adapters only); `feature/autonomous` or `feature/settings` (minimal import entry, see §8); tests in `core/p23/src/test/.../marketdata/`.

### 5. Current implementation evidence
```
grep -rn "data class CanonicalDataset\|data class ResearchDataset\|data class MarketSeries" core --include=*.kt
grep -rn "fun fingerprintCandles\|fun datasetFingerprint" core --include=*.kt          # two implementations
sed -n 142,149p core/p23/src/main/kotlin/com/fot/core/p23/marketdata/MarketDataContracts.kt   # volume ?: 0.0
grep -rn "DatasetCatalog\|DatasetManifest" core feature --include=*.kt                # no match: catalog does not exist
grep -n "LICENSE_ENV\|class IngestManifest" services/dukascopy_ingestor/dukascopy_ingestor/ingestor.py
```

### 6. Exact scope
1. `DatasetManifest` with the fields in `07 §2.1`: `datasetId`, `fingerprint`, `source`, `licence` (`USER_ASSERTED_LICENSED | PUBLIC_TERMS | UNKNOWN` + free text), `instrument`, `assetClass`, `venue`, `eventKinds`, `resolution`, `timeRangeUtc`, `timezoneOfSession`, `volumeSemantics` (`EXCHANGE | TICK_COUNT | SYNTHETIC | UNKNOWN | ABSENT`), `capabilities` (`hasVolume`, `hasAggressorSide`, `hasBookDepth`, `hasTradeIds`, `hasBidAskQuotes`), `qualityReport` (existing `SeriesQualityReport`), `ingestorVersion`, `importedAtUtc`, `isSynthetic`, `schemaVersion`.
2. **One fingerprint.** `DatasetFingerprint.v2` over canonical normalized records (timeframe, timestamp, OHLC, volume or an explicit absent marker). Both existing functions delegate to it. The old algorithms stay available as `legacyV1BacktestLab` and `legacyV1VectorBt`, so existing `ExperimentRecord.dataFingerprint` values still verify.
3. **CSV importer** (required). Accepted columns: `timestamp` (epoch ms, epoch s, or ISO-8601 with offset), `open`, `high`, `low`, `close`, optional `volume`, optional `bid`, `ask`, optional trade columns (`price`, `size`, `side`). Streaming parse with bounded memory. The importer also reads a Dukascopy `IngestManifest` JSON when one sits beside the CSV, and maps its `license_status` and `checksum_sha256`. Parquet is optional and only allowed through an existing dependency; if none exists, it is out of scope and the evidence report says so.
4. **Pipeline:** parse → normalize to `CanonicalMarketEvent` → `DataQualityEngine` report → fingerprint → manifest → atomic store under `files/fot/datasets/<datasetId>/` (`manifest.json` + `events.jsonl` or a chunked candle file) using the `P23JsonStore` atomic-write/backup pattern.
5. **Catalog:** list, get, find by instrument, resolution, range or capability, and delete. Delete moves the dataset to a quarantine folder and is audited; it never hard-deletes a dataset an experiment cites.
6. **Volume honesty.** Remove the `volume ?: 0.0` fill. `candleOrNull()` keeps returning a `Candle` (non-null volume, to avoid a model-wide break), but the dataset manifest carries `capabilities.hasVolume = false`, `MarketSeries.volumeSemantics` is set from the manifest, and a new `MarketSeries.volumeAvailable: Boolean` (default `true` for backward compatibility) lets volume-based engines return UNAVAILABLE instead of computing on zeros. Add tests for profile, footprint and big-trade engines given `volumeAvailable = false`.
7. **Adapters:** `CanonicalDataset ↔ ResearchDataset ↔ MarketSeries` conversions in one place, carrying `datasetId`, fingerprint, `isSynthetic`, licence and capabilities.
8. **Minimal import entry**: a system-file picker (Storage Access Framework) action in the existing Data Providers surface, showing progress, the resulting manifest summary and quality report. The full catalog UI is W01; this is only the entry point needed to test end to end.

### 7. Required behaviour
- Importing a valid CSV produces exactly one catalog entry. Importing the same content again returns the existing `datasetId` (content-addressed) and creates no duplicate.
- A file with gaps, duplicates or out-of-order rows imports with those issues in the quality report and `quality` set accordingly. Rows are never silently dropped: rejected rows are counted and listed (first 100) in the report.
- A dataset whose licence is `UNKNOWN` imports and carries a visible "Licence unknown: findings capped at tier 4" flag (enforced later by R03).
- A quote-only file yields `hasVolume = false`, `hasBidAskQuotes = true`, `hasAggressorSide = false`.

### 8. UI/UX requirements
Only the import entry point (§6.8). It uses `FotProgress`, `FotDecisionCard`/`FotDataTable` (D03) if merged, otherwise existing components, with no new private components. The licence choice is required before import starts (no default selected). Copy follows `06 §7`; the quality report uses D04 formatters if merged.

### 9. Data and API contracts
- `DatasetManifest` (`@Serializable`, `schemaVersion = 1`), `DatasetCatalog` interface (`register`, `get`, `list`, `find(query)`, `quarantine(id, reason)`), `ImportResult = Success(manifest) | Rejected(code, message, rowErrors)`.
- On-disk layout is versioned (`files/fot/datasets/v1/...`).
- `MarketSeries.volumeAvailable` is a new field with a default; existing serialized reports still load (test).
- Fingerprint v2 is documented with a test vector. The legacy fingerprints keep their old outputs (golden tests).

### 10. Security requirements
- File input is untrusted: maximum file size (configurable, default 2 GiB) and maximum row length (default 4 KiB), streaming only, no full-file reads into memory.
- Reject NaN, infinite, negative or zero prices and negative volume, and rows where high < low or OHLC lies outside [low, high]. Timestamps must fall between 1990-01-01 and now + 1 day; anything else is rejected and counted.
- Paths are confined to the app's private storage; dataset IDs are validated against `^ds-[0-9a-f]{16,64}$` before any file access (no path traversal).
- No network access in this package (a test asserts the importer has no network dependency).
- Licence text is stored as given; it is not interpreted as a permission.

### 11. Performance requirements
Import of 1,000,000 M1 rows (≈ 60 MB CSV) completes in ≤ 60 s on JVM, with peak heap ≤ 256 MB (measured in a unit benchmark with `Runtime` heap sampling; report as JVM). On-device import time is measured in Q02.

### 12. Dependencies
None to merge first. Existing `kotlinx.serialization` only. Parquet support only through an existing dependency (justification and licence in the evidence report if one is added; default is no new dependency).

### 13. Edge cases
Empty file; header only; BOM; `;` or tab delimiters; Windows line endings; mixed timestamp formats in one file (reject); timestamps with offsets crossing DST; duplicate timestamps with conflicting values (`DuplicateClassification.CONFLICT`); a 1-row file; a file larger than the limit; import interrupted by process death (no partial catalog entry: atomic commit, temp folder cleaned on next start); disk full during import; the same file imported concurrently twice; an unknown extra column (ignored and listed).

### 14. Failure behaviour
Every failure returns a typed `Rejected` with code and message, writes nothing to the catalog, and deletes temp files. Partial imports are never registered. If the quality report cannot be computed, the import fails; a dataset without a quality report is never registered.

### 15. Testing requirements
- Unit: CSV parsing (each timestamp format, each edge case above), validation rejections, fingerprint v2 test vector, legacy fingerprint golden tests, content-addressed de-duplication, atomic commit and recovery after a simulated crash, `IngestManifest` mapping, adapter round trips, `volumeAvailable = false` behaviour in profile, footprint and big-trade engines.
- Property: random valid OHLC series round-trip through import → catalog → `MarketSeries` unchanged.
- Existing `MarketDataContractTest`, `MarketDataFoundationTest`, `ExecutionBacktestTest`, `CrossEngineParityTest` stay green.
- Python: no change to the ingestor; its tests stay green.

### 16. Visual verification requirements
Baselines for the import entry: idle, licence selection, progress, success with report, rejection. Compact and Expanded; font 1.0 and 2.0.

### 17. Acceptance criteria
1. A sample CSV (committed under `core/p23/src/test/resources/datasets/`, synthetic and labelled synthetic) imports into a catalog entry with manifest, fingerprint and quality report (test).
2. Re-import returns the same `datasetId` and creates no second entry (test).
3. All §10 rejections are covered by tests and return typed errors.
4. `fingerprintCandles` and `datasetFingerprint` both delegate to v2; legacy golden values unchanged (tests).
5. No code path turns missing volume into a stored or computed 0: `MarketDataContracts.kt:147` is fixed, and engine tests for `volumeAvailable = false` pass. The comparison `(event.bidVolume ?: 0.0) < 0.0` in `DataQualityEngine.kt:63` is a validation check, not a fill, and is exempt.
6. The importer has no network dependency (test or dependency check).
7. The 1M-row JVM import benchmark is reported against the §11 budget.
8. All guard scans PASS; CI green.

### 18. Explicit exclusions
No network downloading (D13-04). No engine rewiring to the catalog (H02). No tick replay into order-flow engines (H03). No knowledge ledger (R03). No catalog browser UI beyond the import entry (W01). No Room migration.

### 19. Documentation updates
`02 §2` and `§5` status rows; `fot-p2.3/07_SHARED_MARKET_DATA_CONTRACT.md` gains a "Dataset manifest" section; delivery record; a README line on how to import a file.

### 20. Final evidence report
Per `09 §5`, plus the imported sample manifest (JSON) and the benchmark output labelled JVM.

---

## H02 — Point-in-Time Historical Access for Every Research Engine

**Track** H · **Depends on** H01, R01 · **Owner decisions** — · **Size** M

### 1. Task objective
Every research engine (Backtest Lab, walk-forward, Institutional research, Hypothesis engine, Replay) can run on a catalog dataset through one point-in-time access path, and every artefact it produces records the dataset ID and fingerprint.

### 2. Product context
Directive §1 (backtest as learning; reproducibility; no look-ahead). Roadmap `08` H02. Without it, the catalog (H01) is not connected to research.

### 3. Existing architecture
- `PointInTimeSeries` (`core/autonomous/execution/PointInTime.kt:13`) exposes only bars `0..index`.
- `BacktestLabRequest.series: MarketSeries` (`BacktestLab.kt:26-37`), `ReproducibilityRecord.dataFingerprint` (`:43`), `pointInTimeData = true` (`:54`).
- `WalkForwardOptimizationRequest.series` (`WalkForwardOptimizer.kt:186`); `WalkForwardOptimizer.run` (`:225`).
- `InstitutionalBacktester` (`core/p23/quant/InstitutionalResearch.kt:335`), which delegates to the shared kernel at `:407` (verify at re-baseline).
- `HypothesisEngine` computes fingerprints at `HypothesisEngine.kt:700-709`, `:823`, `:969`.
- `ExperimentStore` record `dataFingerprint` (`ExperimentStore.kt:18`); `ResearchRunManifest.datasetId/datasetFingerprint` (`ResearchContracts.kt:126-133`).
- Replay: `ReplayController(candles)` (`core/marketdata/TimeSeriesRepository.kt:84`); terminal replay in `TerminalController`.
- Run Cards: `core/p23/agent/RunCards.kt`.

### 4. Relevant files and modules
`core/autonomous/execution/{PointInTime.kt, BacktestLab.kt, WalkForwardOptimizer.kt}`, `core/autonomous/research/{HypothesisEngine.kt, ExperimentStore.kt}`, `core/p23/quant/InstitutionalResearch.kt`, `core/p23/agent/RunCards.kt`, `core/marketdata/TimeSeriesRepository.kt`, `feature/workspace/terminal/TerminalController.kt`, `feature/autonomous/AutonomousController.kt`, **NEW** `core/autonomous/execution/DatasetSource.kt`.

### 5. Current implementation evidence
```
grep -n "class PointInTimeSeries" core/autonomous/src/main/kotlin/com/fot/core/autonomous/execution/PointInTime.kt
grep -rn "series: MarketSeries" core --include=*.kt | grep -v /test/
grep -rn "datasetId" core/autonomous/src/main/kotlin --include=*.kt | head      # expect few or none: engines carry fingerprints, not dataset IDs
grep -rn "SyntheticMarketGenerator\|syntheticSeries\|demoSeries" core/autonomous/src/main/kotlin --include=*.kt | head
```

### 6. Exact scope
1. `DatasetSource` = `Catalog(datasetId, range?)` | `Synthetic(seed, label)`. It resolves to a `MarketSeries` with `datasetId`, fingerprint, licence and capabilities filled. It is the only way engines obtain series.
2. Each engine request (`BacktestLabRequest`, `WalkForwardOptimizationRequest`, Institutional research request, Hypothesis experiment context) accepts a `DatasetSource`. The existing `MarketSeries` parameters stay as deprecated overloads that wrap a `Synthetic` source, so existing call sites and tests keep working.
3. Point-in-time enforcement: engines read through `PointInTimeSeries`. A debug-only guard throws when any code reads index > current. A test injects a look-ahead strategy and asserts the run fails with `LOOK_AHEAD_DETECTED`.
4. Provenance propagation: `ReproducibilityRecord`, `ExperimentRecord`, `ResearchRunManifest` and Run Cards record `datasetId`, `fingerprintVersion`, `fingerprint`, `licence`, `isSynthetic`. New fields have defaults (`datasetId = "synthetic:<seed>"` for legacy records). Each store gets a schema version bump and migration.
5. Replay over catalog datasets: `ReplayController` and terminal replay accept a `DatasetSource`.
6. UI selection: a dataset picker (catalog entries plus the synthetic demo) in Backtest Lab, WFO and Replay. It uses existing components (W02 redesigns it later).

### 7. Required behaviour
- A backtest run on a catalog dataset shows the dataset name, licence and fingerprint prefix in its report and Run Card.
- Re-running the same request on the same dataset gives byte-identical metrics and the same config hash (reproducibility test).
- A synthetic run stays labelled synthetic in every artefact.

### 8. UI/UX requirements
Dataset picker: one control used in all three surfaces; shows name, instrument, resolution, range, licence badge and SYNTHETIC badge where it applies. On Compact it opens as a bottom sheet. Tokens and components only.

### 9. Data and API contracts
Schema bumps for the `ExperimentStore` file, Run Card store and research manifest, each with a migration and a load-previous-version test. `DatasetSource` is serializable so experiments can record how data was selected.

### 10. Security requirements
Global invariants; dataset IDs validated before resolution; a missing or quarantined dataset never falls back to synthetic silently.

### 11. Performance requirements
Resolving a catalog dataset of 1,000,000 bars into a `MarketSeries` takes ≤ 5 s on JVM, with no more than one in-memory copy (benchmark, reported as JVM). The point-in-time guard is compiled out or no-op in release (verify with a release-variant unit test).

### 12. Dependencies
H01 (catalog), R01 (consolidated engines, so the source is wired once).

### 13. Edge cases
Dataset deleted after an experiment cited it (the experiment stays readable; re-run reports "dataset unavailable"); a range outside the dataset; a dataset with gaps (engines see gaps, nothing is filled); multi-timeframe requests derived from one dataset; legacy records without `datasetId`; process death mid-run.

### 14. Failure behaviour
Unresolvable source → typed failure, no run starts. A look-ahead detection aborts the run and records the abort in the experiment store with reason. Nothing is reported as PASS.

### 15. Testing requirements
Look-ahead injection test per engine; reproducibility test per engine; migration tests for each store; legacy overload parity (old `MarketSeries` path equals the `Synthetic` source path); existing `SharedKernelTest`, `WalkForwardTest`, `ExecutionBacktestTest`, `CrossEngineParityTest`, `HypothesisHardeningTest`, `InstitutionalStrategyResearchTest` green.

### 16. Visual verification requirements
Baselines for the dataset picker (empty catalog, several entries, quarantined entry) and for report headers showing dataset provenance. Compact and Expanded.

### 17. Acceptance criteria
1. All five engines accept `DatasetSource` (tests).
2. The look-ahead injection test fails the run in every engine.
3. Every new artefact records `datasetId` and fingerprint; migrations load previous versions (tests).
4. Reproducibility tests pass on a catalog dataset.
5. No silent fallback from a catalog source to synthetic (test).
6. Existing research tests green; guard scans PASS.

### 18. Explicit exclusions
No new statistics (R02). No knowledge ledger (R03). No orchestrator (R04). No tick-level order-flow replay (H03). No Backtest Lab redesign (W02).

### 19. Documentation updates
`02 §3` (15-step mapping, step 2 dataset selection); `07 §2`; delivery record.

### 20. Final evidence report
Per `09 §5`, including a Run Card excerpt showing dataset provenance.

---

## H03 — Tick and Trade-Level Historical Replay into Order-Flow Engines

**Track** H · **Depends on** H02 · **Owner decisions** D13-04 (any network source) · **Size** L

### 1. Task objective
Replay imported tick, trade or quote datasets event by event through the footprint, big-trade, profile and liquidity engines. Each output is labelled by what the data can actually support.

### 2. Product context
Directive §1 and §5 (order-flow learning from history). Today order-flow engines only see synthetic or OHLCV-approximated input (`02 §2`, `03 §2`). Roadmap `08` H03.

### 3. Existing architecture
- Engines: `FootprintEngine`, `BigTradeEngine`, `DualHvnEngine`, `LiquidityMarketStructure`, `OrderFlowAnalytics` (`core/p23/quant`).
- Incremental accumulators: `IncrementalProfileAccumulator` (`InstitutionalPerformanceProbe.kt:160`).
- Book tracking: `OrderBookSequenceTracker` (`DataQualityEngine.kt:267`).
- Events: `CanonicalMarketEvent` kinds `TRADE`, `QUOTE`, `ORDER_BOOK` (`MarketDataContracts.kt:35`).
- Capability model: `OrderFlowCapability` (`core/charts/orderflow/OrderFlow.kt:15`); dataset capabilities from H01.
- Measured JVM throughput: footprint 138k events/s, big trade 218k events/s (`fot-p2.3.1/13`).

### 4. Relevant files and modules
`core/p23/quant/*`, `core/p23/marketdata/DataQualityEngine.kt`, the H01 catalog, the H02 `DatasetSource`, `core/charts/orderflow/OrderFlow.kt`, `InstitutionalTerminalController.kt` (replay hook), **NEW** `core/p23/quant/replay/EventReplayer.kt`.

### 5. Current implementation evidence
```
grep -n "fun \(on\|accept\|process\|ingest\)" core/p23/src/main/kotlin/com/fot/core/p23/quant/FootprintEngine.kt core/p23/src/main/kotlin/com/fot/core/p23/quant/BigTradeEngine.kt | head
grep -n "class IncrementalProfileAccumulator" core/p23/src/main/kotlin/com/fot/core/p23/quant/InstitutionalPerformanceProbe.kt
grep -n "enum class OrderFlowAvailability" -A 5 core/charts/src/main/kotlin/com/fot/core/charts/orderflow/OrderFlow.kt
```

### 6. Exact scope
1. `EventReplayer`: streams catalog events in timestamp order (stable ordering for equal timestamps by sequence, then by `eventId`) into registered engine sinks, with play, pause, step(n), seek(time) and speed.
2. **Capability gating** before each engine runs:
   - footprint GENUINE only with trades that have an aggressor side; INFERRED (tick rule) with trades without side; APPROXIMATED with quotes only; UNAVAILABLE otherwise.
   - big trade needs trade sizes.
   - liquidity heat needs book depth.
   - profile needs volume (`hasVolume`).
   The gating result is attached to every output and flows to C02's `LayerQuality`.
3. Seek uses checkpoints (engine state snapshots every N events) so seeking never replays from the start.
4. Output parity: replaying a dataset event by event gives the same final engine state as batch processing (parity test).
5. Replay is available in the Institutional workspace for catalog datasets that hold tick, trade or quote data.

### 7. Required behaviour
- Replaying a quote-only FX dataset shows footprint as APPROXIMATED everywhere and big trades UNAVAILABLE ("no trade sizes in this dataset").
- Seeking to any time yields the same state as playing to that time (test).
- Pausing freezes all engine outputs; nothing advances in the background.

### 8. UI/UX requirements
Replay transport reuses the existing replay controls (W06 unifies them later). Capability states show in the C02 legend. No new private components.

### 9. Data and API contracts
`EngineSink` interface (`accept(event)`, `snapshot()`, `restore(snapshot)`); checkpoint format is in memory only (not persisted). Capability gating result: `CapabilityDecision(engine, quality, reason)`.

### 10. Security requirements
Global invariant 3 (never GENUINE without the capability). Bounded memory: checkpoint count capped (default 256) with eviction.

### 11. Performance requirements
Replay throughput ≥ 100k events/s on JVM for footprint plus profile together (benchmark against the existing `fot-p2.3.1/13` method, reported as JVM). Seek to any point ≤ 500 ms on JVM for a 10M-event dataset. Device numbers in Q02.

### 12. Dependencies
H02. A real tick dataset depends on what the owner imports (D13-04 governs network sources only).

### 13. Edge cases
Equal timestamps; out-of-order events in the file (rejected at import by H01, asserted here); gaps; a book sequence reset (`OrderBookSequenceTracker`); a trade with size 0; a dataset with mixed event kinds; seek beyond the end; speed changes during play.

### 14. Failure behaviour
An engine exception stops only that sink, marks its layer UNAVAILABLE with reason, and replay continues for the others. A corrupt event stops replay with a typed error at that position.

### 15. Testing requirements
Batch ↔ replay parity per engine; seek ≡ play test; capability gating table test (every capability combination); throughput benchmark; existing `InstitutionalQuantEnginesTest` green.

### 16. Visual verification requirements
Baselines for the replay of quote-only, trade-without-side and trade-with-side fixtures, showing the three quality states. Compact and Expanded.

### 17. Acceptance criteria
1. Parity tests pass for footprint, big trade, profile and liquidity.
2. The capability gating table test covers all combinations, and no combination without aggressor side yields GENUINE footprint.
3. Seek ≡ play test passes.
4. Throughput and seek benchmarks are reported (JVM) against §11.
5. Existing order-flow tests green; G01 diffs approved.

### 18. Explicit exclusions
No network data. No engine maths changes beyond adding sinks. No unified replay UI (W06). No research protocol (R04).

### 19. Documentation updates
`02 §2`, `03 §2` statuses; `fot-p2.3.1` limitations note updated; delivery record.

### 20. Final evidence report
Per `09 §5`, with the capability gating table and benchmark output.

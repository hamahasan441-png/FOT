# 07 — Historical Intelligence and Adaptive Learning: Target Architecture

This design extends what exists (`02`). It adds four things: a dataset catalog, a statistics suite, a tiered knowledge ledger, and a historical ↔ live interface. It reuses the shared execution kernel, hypothesis engine, experiment store, Run Cards, research memory, promotion gates and strategy version store. No second experiment store, memory store or execution kernel is introduced.

## 1. Component view

```mermaid
flowchart TB
  subgraph Data[Historical data foundation]
    IMP["File import CSV/Parquet<br/>H01"] --> CAT["Historical Dataset Catalog<br/>manifest + fingerprint + licence<br/>H01"]
    CAT --> PIT["Point-in-time dataset access<br/>H02"]
    CAT --> TICK["Tick/trade replay to order-flow engines<br/>H03"]
  end
  subgraph Research[Research protocol R04]
    HYP["HypothesisEngine<br/>existing"] --> PROTO["Research Protocol Orchestrator"]
    PIT --> PROTO
    PROTO --> KERNEL["SharedExecutionEngine / BacktestLab<br/>existing"]
    PROTO --> WFO["WalkForwardOptimizer<br/>canonical after R01"]
    PROTO --> STATS["Validation suite<br/>PBO, DSR, purged CV,<br/>block bootstrap, cost stress<br/>R02"]
    PROTO --> REG["Regime engine<br/>R05"]
    KERNEL --> FAIL["Failure / Success intelligence<br/>existing"]
    PROTO --> DOSSIER["Research Dossier"]
  end
  subgraph Knowledge[Knowledge R03]
    DOSSIER --> EXP["ExperimentStore + Run Cards<br/>existing"]
    EXP --> LEDGER["Knowledge Ledger<br/>7 tiers"]
  end
  subgraph Live[Live intelligence]
    OBS["MarketObserver / MasterTrader /<br/>V4 coordinator - existing"] --> APP["Knowledge Applicability<br/>R06"]
    LEDGER --> APP
    APP --> LIVEOBS["Live observation records"]
    LIVEOBS --> DEG["Degradation monitor<br/>R07"]
  end
  subgraph Evolution[Strategy evolution]
    DEG --> CAND["Draft candidate<br/>V4 Evolution - existing"]
    STATS --> GATES["12 promotion gates<br/>existing + statistical evidence"]
    CAND --> GATES --> HUMAN["Human approval<br/>StrategyVersionStore - existing"]
  end
  RISK["Deterministic Risk Engine<br/>final veto - existing"] -.-> OBS
```

## 2. Historical Dataset Catalog (H01)

### 2.1 Manifest

Every dataset is immutable once registered. Its manifest is the provenance record that every experiment cites.

| Field | Type | Rule |
|---|---|---|
| `datasetId` | string | `ds-<sha256 prefix>`; derived from content fingerprint |
| `fingerprint` | SHA-256 | Over canonical normalized records |
| `source` | string | Vendor or "user-provided file" |
| `licence` | enum + text | **Mandatory.** `USER_ASSERTED_LICENSED`, `PUBLIC_TERMS`, `UNKNOWN`. `UNKNOWN` datasets can be researched but findings can never rise above tier 4 (§3) |
| `instrument`, `assetClass`, `venue` | strings | Venue matters for order-flow semantics |
| `eventKinds` | set of `CanonicalEventKind` | `CANDLE`, `TRADE`, `QUOTE`, `ORDER_BOOK` (existing enum, `MarketDataContracts.kt:35`) |
| `resolution` | timeframe or `TICK` | |
| `timeRangeUtc` | start, end | |
| `timezoneOfSession` | IANA zone | For session-aware analytics and axis labels |
| `volumeSemantics` | enum | Exchange volume, tick volume, synthetic, unknown |
| `capabilities` | flags | `hasAggressorSide`, `hasBookDepth`, `hasTradeIds`, `hasBidAskQuotes` |
| `qualityReport` | existing `DataQualityEngine` output | Gaps, duplicates, clock skew, invalid rows |
| `ingestorVersion`, `importedAtUtc` | strings | |

**Capability honesty:** order-flow engines check capabilities before running. FX quote data (`hasBidAskQuotes`, no `hasAggressorSide`) yields footprint marked APPROXIMATED, never genuine. Trade data without aggressor side yields delta marked INFERRED (tick rule). This extends the existing never-fabricate rule to historical data.

### 2.2 Import

- Formats: CSV (required), Parquet (optional). The existing Python Dukascopy ingestor already writes JSON/CSV/Parquet offline (`fot-p2.3/06`). A user who holds a licence can run it outside the app and import the result. That is the only Dukascopy path until D13-04 is decided.
- Import pipeline: parse → normalize into the `core/p23` canonical contract → quality report → fingerprint → manifest → store under `files/fot/datasets/<datasetId>/` with atomic writes (existing `IntegrityGuardian` pattern).
- Size bound: streamed import, bounded memory; reject over a configurable maximum with a typed error.
- No network fetching in H01.

### 2.3 Point-in-time access (as built, V5 H02)

- **One access path.** `DatasetSource` (`core/autonomous/.../execution/DatasetSource.kt`, serializable) is `Catalog(datasetId, fromMs?, toMs?)` or `Synthetic(seed, label, …)`. `DatasetSourceResolver` turns it into a `ResolvedDataset(series, provenance)` or a typed `Unavailable(code, message)`: `INVALID_DATASET_ID`, `INVALID_SOURCE`, `DATASET_UNAVAILABLE`, `DATASET_QUARANTINED`, `RANGE_OUTSIDE_DATASET`, `CATALOG_NOT_CONFIGURED`. Dataset IDs are validated before any file access. A catalog source never falls back to synthetic data.
- **Catalog bridge.** `CatalogSeriesProvider` (`core/p23/.../catalog/DatasetAdapters.kt`) reads bars with one streaming pass and one in-memory copy (`FileDatasetCatalog.candles`). Event-level datasets are not bar series (tick replay is H03). A ranged source keeps the dataset ID and recomputes the v2 fingerprint over the window.
- **Provenance.** `DatasetProvenance(datasetId, name, fingerprintVersion, fingerprint, licence, isSynthetic, source)` is recorded by `BacktestLabReport` and its `ReproducibilityRecord`, `WalkForwardOptimizationReport`, `ExperimentDatasetRef` (ExperimentStore schema 2), `ResearchRunManifest`, `ResearchDataset` and Run Cards. All new fields are nullable. Records written before H02 keep their hashes (`explicitNulls = false`) and derive provenance from what they stored (`synthetic:<feedId>` / `uncataloged:<feedId>`).
- **Look-ahead guard.** `PointInTimeGuard` re-runs the signal model on prefixes `0..i` at sampled bars and compares each decision with the full-series decision. A mismatch aborts the run with `LOOK_AHEAD_DETECTED`. It runs in `SharedExecutionEngine` (and so Backtest Lab and Replay), up front in walk-forward and the Hypothesis engine (which appends an `ABORTED_LOOK_AHEAD_DETECTED` record), and in Institutional research. `FotApplication` enables it only in debug builds.
- **Legacy path.** Engines still accept a bare `MarketSeries`; they derive provenance from it. Config hashes of runs on the shared chart series are unchanged.
- **UI.** One dataset picker (`feature/autonomous/DatasetPicker.kt`) serves Backtest Lab, walk-forward and dataset replay: a bottom sheet on Compact widths, inline otherwise. Report headers show dataset name, ID, fingerprint prefix, licence and SYNTHETIC badges.

## 3. Knowledge Ledger (R03)

### 3.1 Tiers

| Tier | Name | Entry evidence required | Who can move a claim here |
|---|---|---|---|
| T1 | Historical observation | A dataset-bound measurement (dataset ID, window, method version) | Any engine |
| T2 | Statistical discovery | T1 + a significance test with multiple-testing adjustment recorded in the trial registry | Research orchestrator |
| T3 | Research hypothesis | Pre-registered hypothesis with frozen criteria (existing `HypothesisEngine`) | Orchestrator or user |
| T4 | Backtest result | Completed experiment + Run Card on a catalog dataset | Orchestrator |
| T5 | Out-of-sample validated finding | T4 + walk-forward OOS pass + statistics suite verdict (PBO, DSR thresholds) + licence not `UNKNOWN` | Orchestrator, after gates |
| T6 | Production-approved model | T5 + all 12 promotion gates + **explicit human approval** (existing `promoteApprovedVersion` phrase) | Human only |
| T7 | Live-market observation | Observation recorded by live intelligence against a T5/T6 claim | Live intelligence (dormant while live data is NOT CONFIGURED) |

### 3.2 Transition rules

1. A claim moves **one tier at a time** and each move cites the evidence IDs that justify it.
2. **No automatic path to T6.** The ledger cannot write T6; only `StrategyVersionStore` promotion with human confirmation can, and the ledger mirrors it.
3. **T7 never upgrades anything.** Live observations attach to a claim as supporting or contradicting evidence. Contradiction beyond a threshold flags the claim for re-validation (R07); it never edits it.
4. **Invalidation is append-only.** A claim that fails later validation gets an `INVALIDATED` event with reason; history is kept (same immutability as `ExperimentStore`).
5. **Synthetic datasets cap at T4.** Findings on synthetic data are labelled so and cannot become T5.
6. Existing research-memory categories map in: `UNTESTED_ASSUMPTION` → T3; `INCONCLUSIVE_EXPERIMENT`, `FAILED_EXPERIMENT` → T4 with outcome; `VERIFIED_FINDING`, `REGIME_SPECIFIC_FINDING` → T5 *only if* their Run Card cites a non-synthetic dataset, otherwise T4; `REJECTED_HYPOTHESIS` → T3 with outcome REJECTED; `KNOWN_DATA_LIMITATION` → attached limitation, not a tier; `STRATEGY_VERSION_HISTORY` → a link to the `StrategyVersionStore` record, not a tier (the version store stays the source of truth).

### 3.3 Storage

The ledger is a schema-versioned extension of the existing research memory (`RunCards.kt` memory store), not a new store: add `tier`, `datasetIds`, `transitions[]`, `invalidations[]`. The migration keeps every existing record and logs counts before and after (exit gate: count parity).

### 3.4 As built (V5 R03)

Refinements made while implementing, recorded here so later packages build on them:
- Evidence ID prefixes: a move into T4 cites `experiment:` and `runcard:` IDs; a move into T5 cites `wfo:` and `r02:` IDs (R02 `StatVerdict` references). `IntegrityGuardian.verifyResearchEvidence` checks the T4 link against the Run Card.
- A claim is *invalidated* while its latest event is an invalidation. A later transition with new evidence re-opens it; the invalidation stays in the history.
- Every transition, invalidation and observation is one SHA-256 chained event (`KnowledgeChain`, genesis `GENESIS:<claimId>`). A broken chain puts the ledger on an integrity hold that only a named human reviewer clears; the broken claim itself stays blocked.
- The legacy `ResearchMemoryStore.record()` path assigns a tier from the category but never above T4; only ledger transitions reach T5.
- Storage: payload `ResearchMemoryFile.schemaVersion` 2. The file envelope (`P23JsonStore`) stays at version 1, because an older envelope is treated as corrupt. Before migrating, the v1 file is copied to `<name>.v1-before-ledger`.

## 4. Research Protocol Orchestrator (R04)

One auditable run of the directive's 15 steps. It extends the bounded V4 research loop (`V4ResearchLoop.kt`) instead of creating a parallel loop.

| Step | Action | Component | Output artefact | Stop condition |
|---|---|---|---|---|
| 1 | Hypothesis | `HypothesisEngine` / `V4Hypothesis` | Frozen hypothesis | Criteria not frozen |
| 2 | Dataset selection | Catalog query by instrument, range, capabilities | Dataset IDs + split plan | Capability mismatch |
| 3 | Experiment definition | Orchestrator | Experiment spec (hash) | Spec invalid |
| 4 | Execute | `SharedExecutionEngine` | Trades, equity, metrics | Kernel error |
| 5 | Trade analysis | Failure / Success intelligence | Attribution table | — |
| 6 | Conditions | Regime engine + features at entry | Condition table | — |
| 7 | Regime comparison | `RegimeModel` (`id@version` recorded), regime-conditional metrics and `RegimeTransitions.evaluate` with the `StatPolicy.minTrades` rule (R05, delivered) | Regime table + `RegimeTransitionMatrix` + `TransitionConditionedEvaluation` | Buckets under minimum show "Insufficient sample (n = …, minimum …)", not omitted and never a metric |
| 8 | Overfitting and leakage | Look-ahead guard, purged splits, PBO, DSR, trial count | Validity verdict | Leakage detected → abort |
| 9 | Walk-forward | Canonical `WalkForwardOptimizer` with embargo | Fold results | Too few folds → INCONCLUSIVE |
| 10 | Out-of-sample | Isolated test windows | OOS metrics | — |
| 11 | Monte Carlo and sensitivity | Block bootstrap; parameter-stability surface; cost stress | Robustness verdict | — |
| 12 | Record | `ExperimentStore` + Run Card | IDs + hashes | Persistence failure → abort |
| 13 | Compare | Ledger query for related claims; contradiction check | Comparison table | — |
| 14 | Finding | Ledger transition proposal | Tier change (T4 or T5) | Gates not met → stays lower |
| 15 | Improvement proposal | V4 Evolution draft candidate | Draft candidate (never promoted) | — |

**Research Dossier:** the human-readable and machine-verifiable result. It holds every artefact ID, hash and verdict, the reasons for each stop or downgrade, and a plain-language summary. Rendered in W02/W04, exportable as Markdown (existing export path).

**As built (V5 R04).** `ResearchProtocol.run(spec, budgets, options)` in `core/p23/.../v4/protocol/`:

- **Identity.** `runId = "r04-" + specHash[0..16]`. The spec hash covers the frozen hypothesis, dataset source, strategy, variant grid, split plan, costs, seed, statistical policy, required capabilities, `generatedAtMs` and the signal model. Every artefact uses `generatedAtMs`, so the same spec on the same dataset reproduces every step hash.
- **Step records.** `ProtocolStepRecord(step, name, status DONE|STOPPED|SKIPPED_WITH_REASON|INCONCLUSIVE, artefactIds, hashes, reason, recordHash)`, committed to `ProtocolRunStore` (P23JsonStore, schema 1) before the next step. Deviation from the prompt: a dedicated store, because `ExperimentStore` holds only `ExperimentRecord`s.
- **Resume.** Steps are re-executed (side effects are idempotent: experiment `AlreadyExists`, Run Card dedup by hash, existing claim for the run reused, existing draft version found) and each recomputed record hash must equal the stored one.
- **Budgets.** The runtime cap is checked before each step (INCOMPLETE, resumable). `maxExperiments = 0` stops at step 3.
- **Catalog datasets.** Removed or quarantined after selection → `DATASET_QUARANTINED` stop.
- **Capabilities.** `DatasetCapability` (VOLUME, AGGRESSOR_SIDE, BOOK_DEPTH, TRADE_IDS, BID_ASK_QUOTES) maps from the manifest; a synthetic source has VOLUME only.
- **Leakage.** A look-ahead refusal at step 4 is INCONCLUSIVE there and aborts at step 8. A disabled guard (release builds) is INCONCLUSIVE with a downgrade, never a PASS.
- **Gates for T5.** LOOK_AHEAD, PBO, DEFLATED_SHARPE, PURGE_EMBARGO, WFO_CONSISTENCY, BLOCK_BOOTSTRAP and COST_STRESS must all PASS; the experiment verdict must be ACCEPTED; there must be no contradiction and no cap. T6 is never written by the protocol (source guard in `ResearchProtocolTest`).
- **Not built.** No UI or agent-tool entry point yet: the UI needs screenshot baselines (W02/W04) and a tool changes the registry count. Both are deferred to the workspace packages.

## 5. Statistical validation suite (R02)

| Method | Purpose | Default parameters (policy, V5-DEC-06) | Verdict semantics |
|---|---|---|---|
| Purged k-fold / walk-forward with embargo (López de Prado, *Advances in Financial Machine Learning*, 2018) | Remove training samples whose trade horizons overlap the test window; embargo after test | Embargo = max holding period in bars | Applied to every split; leakage check fails closed |
| CSCV / Probability of Backtest Overfitting (Bailey, Borwein, López de Prado and Zhu, 2017) | Probability that the in-sample best configuration underperforms out of sample | S = 16 partitions; pass if PBO ≤ 0.2 | PASS / FAIL / INCONCLUSIVE (too few configurations) |
| Deflated Sharpe Ratio (Bailey and López de Prado, 2014) | Sharpe adjusted for number of trials, skew, kurtosis and sample length | Pass if DSR ≥ 0.95; trial count from registry | Shown beside raw Sharpe, never replacing it |
| Trial registry | Counts every configuration tried per hypothesis family | Append-only | Feeds DSR and the T2 multiple-testing adjustment |
| Stationary block bootstrap (Politis and Romano, 1994) | Monte Carlo that keeps autocorrelation and regime clustering | Mean block length chosen from data; 2,000 runs max (existing cap) | Replaces IID as the default; IID kept as a labelled comparison |
| Cost and slippage stress | Sensitivity to execution assumptions | Costs × {0.5, 1, 1.5, 2, 3}; slippage + {0, 1, 2, 4} ticks | Break-even cost multiple reported |
| Tail metrics | CVaR 95/99, skew, kurtosis, worst-5 trades, Ulcer index | — | Added to `MetricsSnapshot` |
| Walk-forward consistency | Fraction of positive folds, walk-forward efficiency (OOS ÷ IS return), fold dispersion | — | Added to WFO report |
| Parameter-stability surface | Neighbourhood performance around the selected parameters | ±1, ±2 grid steps | Fragile if the best point is an isolated peak |

All methods are deterministic given a seed, have known-answer tests against published examples or closed-form cases, and report INCONCLUSIVE rather than PASS when sample size is insufficient.

## 6. Historical ↔ live interface: Knowledge Applicability (R06)

Contract sketch (names indicative; final names follow existing conventions):

```kotlin
data class MarketContextFingerprint(
    val instrument: String,
    val timeframe: String,
    val regime: RegimeLabel,            // from the consolidated regime engine (R05)
    val volatilityPercentile: Double?,  // vs the dataset's own history
    val session: String?,
    val dataQuality: DataQualityState,  // existing enum
    val feedMode: DataFeedMode,         // HISTORICAL | STREAMING | SYNTHETIC (existing)
    val asOfMs: Long,
)

data class ApplicableKnowledge(
    val claimId: String,
    val tier: KnowledgeTier,             // T4..T6 only
    val similarity: Double,              // 0..1, documented metric; NOT a probability
    val sampleSizeInSimilarContexts: Int,
    val outOfDistribution: Boolean,      // context outside the claim's evidence range
    val reasons: List<String>,
)

interface KnowledgeApplicabilityService {
    fun applicable(context: MarketContextFingerprint, limit: Int): List<ApplicableKnowledge>
    fun recordObservation(claimId: String, observation: LiveObservation) // T7, append-only
}
```

Rules:

- Read-only toward the ledger except `recordObservation`, which only appends T7 evidence.
- Works today against replayed historical data (`feedMode = HISTORICAL`), so it can be tested without live data, and against a live feed later with no change on the knowledge side.
- Out-of-distribution contexts are shown as such in the UI; the Master Trader may cite applicable knowledge as evidence but the Risk Engine decision is unchanged by it.
- No similarity score is presented as a probability of profit.

**As built (V5 R06).** The names follow the sketch, with these deviations:
- `MarketContextFingerprint` adds `assetClass` and `regimeModel`.
- Claims gain `ClaimEvidenceContext`: instrument, asset class, timeframe, per-regime sample counts, volatility-percentile interval and sessions. R04 writes it.
- `LiveObservation` gains `outcome` (SUPPORTS / CONTRADICTS / NEUTRAL), `context` and `contextHash`. These fields bump research-memory schema 2 → 3; the migration is additive, so entries and hashes are unchanged.
- The service also exposes `reviewFlag(claimId)`.
- The similarity weights are instrument 0.30, timeframe 0.15, regime 0.30, volatility 0.15 and session 0.10 (table in `ContextSimilarity`). Policy `fot-applicability-1` sets the contradiction threshold at 3.

## 7. Adaptive strategy intelligence (R07)

| Capability | Design |
|---|---|
| Degradation monitor | Compare paper-forward trade outcomes with the strategy's OOS baseline distribution. Sequential test (CUSUM on R-multiples, threshold from the OOS distribution). Emits DEGRADATION_SUSPECTED, never auto-disables; recommends review. |
| Regime-shift detection | Transition events from the regime engine; flags when the current regime has fewer than the minimum OOS trades for the strategy. |
| Parameter stability | Stability surface from R02 stored with each version; fragile versions flagged at promotion review. |
| Recommendation pipeline | Degradation or regime flag → draft candidate (existing V4 Evolution) → full research protocol → 12 gates → human approval. Every step recorded in the ledger. |
| Optimizer governance | The parameter allowlist (today only `valueAreaPct`) becomes a versioned policy file; adding a parameter requires owner approval (V5-DEC-07) and records bounds and rationale. |
| Rollback | Existing `rollbackTo` kept; the degradation monitor can *recommend* rollback, a human performs it. |

**No optimisation process silently modifies a production strategy.** This is already enforced (immutable versions, human-approval promotion). R07 adds tests asserting that no R07 code path can call `promoteApprovedVersion` or `rollbackTo` without a human-confirmation argument.

**As built (V5 R07, `delivery/R07_EVIDENCE.md`):**
- Monitor: lower CUSUM, k = 0.5 σ and h = 4.0 σ of the OOS baseline, at least 30 baseline and 5 paper trades (policy `fot-degradation-policy-0.1-PROVISIONAL`). INACTIVE with a reason otherwise. O(1), 7.9 ns per update on JVM. Since step O2 the policy is `fot-degradation-policy-0.2-PROVISIONAL`: k is half of the edge of the baseline (0.05 to 0.5 σ), and h follows from one false alarm in about 338 trades.
- Since step O3 FOT can start missions by itself (`fot-qx/integration/PHASE17_RESEARCHER.md`). Their rules can be confirmed only by prices that did not exist when they were found.
- Flags: DEGRADATION_SUSPECTED, REGIME_UNFAMILIAR (fewer than 10 OOS trades in the current regime), FRAGILE_PARAMETERS. "Start review" creates a DRAFT child version; the steps are recorded in the version history (a KnowledgeLedger entry per step is not written yet).
- `HumanConfirmation`: private constructor, factory behind a `@RequiresOptIn(ERROR)` marker that only the confirmation panel opts into; not serializable; single use; bound to purpose and target. Version store schema 2 records `ConfirmationRecord`s.
- Optimizer policy: `policy/optimizer_allowlist.json`, schema 1, `valueAreaPct` only.

## 8. Invariants carried into every R and H package

- Point-in-time access only; any future data reaching a decision fails the run.
- Deterministic and reproducible: seeds, config hashes, dataset fingerprints, engine versions in every artefact.
- Synthetic, approximated and inferred data are labelled at the claim level and capped by tier.
- Statistics report INCONCLUSIVE instead of PASS when sample size is insufficient.
- The Risk Engine's veto is unaffected by any knowledge, similarity or recommendation.

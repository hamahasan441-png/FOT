# 04 — Data Contracts and Provenance

Source of truth: `core/p23/src/main/kotlin/com/fot/core/p23/v3/IntelligenceContracts.kt`, plus existing P2.3 canonical market-data contracts (`core/p23/.../marketdata`) and P2.3.1 `QuantProvenance`/`QuantDataQuality`.

## 1. Stream states

`StreamState` has exactly the required values: `LIVE`, `HISTORICAL`, `SYNTHETIC`, `DEGRADED`, `STALE`, `UNAVAILABLE`, `NOT_CONFIGURED`, `BLOCKED`.

`StreamStateResolver.fromDataset(CanonicalDataset)` rules:

| Condition | Output |
|---|---|
| quality `NOT_CONFIGURED` | `NOT_CONFIGURED` |
| no candles | `UNAVAILABLE` |
| quality `STALE` or stale report flag | `STALE` |
| `isSynthetic` / quality `SYNTHETIC` / mode `SYNTHETIC` | `SYNTHETIC` |
| invalid values present / quality `INVALID` | `DEGRADED` |
| quality `VALID` + `STREAMING` mode | `LIVE` |
| quality `VALID` + non-streaming mode | `HISTORICAL` |
| other | `DEGRADED` |

`fromProviderHealth(ProviderHealth)` maps `NOT_CONFIGURED`, `BLOCKED`, `UNAVAILABLE` directly; `CONNECTED` becomes `LIVE` only with `liveEvidence`, otherwise `DEGRADED`; disconnected/error → `UNAVAILABLE`; not configured → `NOT_CONFIGURED`; other → `DEGRADED`.

No code path in V3 promotes synthetic, proxy or unconfigured data to `LIVE`. Test: `V3IntelligenceTest.streamStateNeverPromotesSyntheticToLiveAndMapsUnconfiguredProviders`.

## 2. Contract header and confidence semantics

`IntelligenceContractHeader` fields: `contractVersion` (`fot-v3-intelligence-contract/1`), `engineVersion`, `timestampMs`, `market`, `instrument`, `timeframe`, `provenance`, `dataQuality`, `streamState`, `confidenceSemantics`, `errorStates`.

`ConfidenceSemantics(uncalibrated = true, probabilityOfProfit = false)` with note: "Uncalibrated deterministic heuristic/evidence confidence; not a probability of profit." Resolver scores carry `scoreLabel = "Template fit suitability score only; not probability of profit."`; profile metadata uses `CONFIDENCE_SEMANTICS = "Uncalibrated profile stability/data confidence; not probability of profit."`; cross-engine results state "Deterministic evidence aggregation; no probability of profit is produced."

## 3. Engine versions

`EngineVersions` records: market data `FOT-P2.3-canonical-market-data/1`, footprint `FOT-P2.3.1-footprint/1`, big trade `FOT-P2.3.1-big-trade/1`, dual HVN `FOT-P2.3.1-dual-hvn/1`, order flow `FOT-P2.3.1-order-flow/1`, structure `FOT-SMC-detector/1+P2.3.1-adapter/1`, strategy `AdaptiveDualHvnBigTradeStrategy/2.3.1`, risk `fot-risk-engine-2.2.2`, template registry/resolver, research, coordinator. `EngineVersions.all` is attached to cross-engine/trace outputs; `implementedEngines` is checked by the resolver for hard engine-availability checks.

## 4. Crypto vs Forex semantics

- **Crypto**: verified trade-event footprint and Big Trade require genuine venue trades/aggressor flags; in the demo there are none, so footprint uses the explicit labelled OHLCV approximation and Big Trade stays `UNAVAILABLE_MODE` when verified mode has no trades. Resolver adds data limitation text.
- **Forex**: provider/broker tick or bar volume is **not** centralized exchange volume. Big Trade is `FOREX_PROXY_MODE`; no bid/ask aggressor volume or centralized volume is claimed. Resolver adds "Forex tick/bar volume is provider volume, not centralized global Forex volume" for profile/order-flow/big-trade families.
- **DOM / heatmap / Time & Sales**: only observed captured book/trade events; never reconstructed from candles. Cross-engine adds missing evidence when unavailable; resolver flags book-data requirements.
- **OHLCV approximation**: `FootprintResult.approximationUsed` is surfaced in cross-engine evidence; no conversion into genuine trade events.

## 5. Provenance flow

`MarketSeries` (with `isSynthetic`/source) → `LegacyMarketDataBridge.fromMarketSeries` → `CanonicalDataset` (quality report, mode, provenance) → `StreamStateResolver.fromDataset` → `ResolverContext.streamState/dataQuality` and `IntelligenceTrace.streamState/dataQuality`. `ResearchEvolution` reads `dataset.isSynthetic` and existing `InstitutionalBacktester` config/data fingerprints; manifest stores `dataFingerprint`, `configHash`, `reproducibilityHash`, `provenance`, `limitations`.

## 6. Error/failure states covered in tests

| Failure class | Coverage |
|---|---|
| Synthetic never LIVE | `streamStateNeverPromotesSyntheticToLiveAndMapsUnconfiguredProviders` |
| Unconfigured/blocked provider health | same test |
| Incompatible market/timeframe/engine/risk block | `resolverIsExplainableBoundedNeverAutoAppliesAndReturnsUnknownWhenEvidenceInsufficient` |
| Missing/small OOS evidence → UNKNOWN | same test |
| Risk BLOCKED veto / Risk UNKNOWN | `crossEngineOutcomeRiskVetoIsAbsoluteAndCoordinatorCoversAllTwentyLayers` |
| Invalid template/import/parameter bounds | `registryPreserves...`; V3 UI test invalid import |
| Missing data / stale data / duplicate events / out-of-order / book gaps | Existing P2.3/P2.3.1 canonical market-data and footprint/engine tests (`core:p23:test` full 60 tests) plus V3 missing-evidence handling; no new live-provider tests |
| Corrupt persisted record / process restart | Existing P2.2 store tests + V3 registry restart persistence assertion |
| Gateway timeout / missing credentials | Existing `P23ControllerTest.gatewayConfigurationRejectsInsecureRemoteHttp...` and P2.3 gateway tests; V3 does not call gateway |

## 7. Honest gaps

No live provider is configured or connected, so `LIVE` paths are implemented by mapping rules but **not integration-tested against live data**. Forex/crypto live stream verification, order-book sequence-gap recovery on real feeds, and gateway timeout against a real gateway remain NOT TESTED / NOT CONFIGURED.

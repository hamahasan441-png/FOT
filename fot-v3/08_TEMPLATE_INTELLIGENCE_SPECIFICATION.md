# 08 — Template Intelligence Specification

Implemented in `core/p23/src/main/kotlin/com/fot/core/p23/v3/TemplateIntelligenceResolver.kt` (commit `d5ae520`), exposed by `AutonomousController.resolveV3Templates()` (commit `f75e58f`) and the Template Studio resolver panel.

## 1. Inputs (`ResolverContext`)

- `market` (`QuantMarketType` CRYPTO/FOREX), `instrument`, `timeframe`, `session`.
- `volatilityRegime` and `trendRegime`: computed in `AutonomousController.resolveV3Templates()` from active shared chart series (`RegimeClassifier.classifySeries` and average 20-bar high-low range percent: HIGH ≥ 1.0%, LOW ≤ 0.25%, else NORMAL; unknown when no data).
- `streamState` + `dataQuality`: from `LegacyMarketDataBridge.fromMarketSeries(activeSeries)` → `StreamStateResolver.fromDataset`.
- `availableEngines`: `EngineVersions.implementedEngines`.
- `userSelectedProfile`: selected template's `strategyConfiguration["profilePreset"]`.
- `strategyConstraints`: currently empty in controller (no strategy/risk constraints supplied → resolver records a confidence limitation and a 0.7 placeholder risk dimension, explicitly not approval; Risk Engine retains final authority).
- `historicalEvidence`: map from existing `orchestrator.latestTemplateEvaluations` (`templateId`, `walkForwardOosTrades`, `walkForwardVerdict`, coverage 1.0, note citing TemplateEvaluation). Absent entries mean no evidence; never invented.

## 2. Outputs

`TemplateResolutionReport`: `contextSummary`, `recommendedTemplateId` (null unless a compatible template exists), `recommendations` sorted by compatible first then score then ID, `compatibleIds`, `incompatibleIds`, `unknownIds`, `missingDependencies`, `explicitConfirmationRequired = true`, `autoApplied = false`, and note that the resolver never silently applies and scores are not probability of profit.

Each `TemplateRecommendation`: template ID/name/family, `fitStatus` (`COMPATIBLE`, `INCOMPATIBLE`, `UNKNOWN`), nullable `suitabilityScore`, dimension map, reasons, missing dependencies, data limitations, confidence limitations, bounded parameter recommendations, `scoreLabel = "Template fit suitability score only; not probability of profit."`.

## 3. Fit and scoring rules

1. **Hard gaps → `INCOMPATIBLE`**: market not supported, timeframe not compatible, missing engine dependency (checked against available engine tokens), or supplied risk constraints containing BLOCKED/`riskStatus=BLOCKED`. Score remains null unless evidence exists; missing dependency list is reported.
2. **Unusable data → `UNKNOWN`**: stream state `UNAVAILABLE`, `NOT_CONFIGURED` or `BLOCKED`.
3. **No evidence → `UNKNOWN` with null score**: no `HistoricalValidationEvidence` entry for template.
4. **Evidence gate**: sufficient only when `oosTrades >= 10`, `coverage > 0`, and verdict uppercase is `PASS` or `RESEARCH_SUPPORTED_OOS`. Otherwise `UNKNOWN` with null score and explicit confidence limitation (even if evidence exists).
5. **Compatible scoring** (only when evidence is sufficient): weighted sum, bounded 0..1:
   - marketCompatibility 0.10, timeframeCompatibility 0.08, engineAvailability 0.12, riskCompatibility 0.14, dataCompatibility 0.12, regimeCompatibility 0.10, userProfileAlignment 0.06, parameterStability 0.08, historicalCoverage 0.10, outOfSampleEvidence 0.10.
6. **Data limitations**: synthetic stream, stale/unusable stream, footprint/order-flow OHLCV approximation limits, Forex proxy/tick volume caveat, DOM/heatmap requiring book snapshots; no fabricated book/aggressor/trade data.
7. **Parameter recommendations**: bounded proposals only for `valueAreaPct` (±2.0 by volatility/range, clamped), `imbalanceRatio` (crypto ≥3.5, forex ≤3.0, clamped), `largeTradeThresholdPercentile` (−0.5 in high volatility, clamped), and indicator `.period` (×0.8 in high volatility, clamped); each carries min/max and manual-confirmation reason. Nothing is auto-applied.

## 4. Explicit confirmation and UI behavior

- Selecting a row sets `v3SelectedTemplateId` and validation diagnostics only; chart state remains untouched (`builtin.clean_price_action` unchanged in UI test until activation).
- `activateV3SelectedTemplate(confirmed = false)` returns false and preserves state; UI calls with `confirmed = true` from the "Confirm activate on shared chart" button. AI drafts require approval as a new user template first; institutional presets return explanatory message and require Institutional Terminal activation.
- Resolver UI shows recommended template or "UNKNOWN — insufficient evidence", counts, confirmation/autoApplied flags, context summary, top 6 recommendations with reasons, missing dependencies, data/confidence limitations and bounded parameter proposals, and score label "not probability of profit".
- UI test `v3TemplateStudioFiltersPreviewsResolverAndExplicitActivation` with no OOS evidence asserts `recommendedTemplateId == null`, no COMPATIBLE recommendations, UNKNOWN scores null, `autoApplied == false`, and chart template unchanged after resolve.

## 5. Test evidence

- Core: `resolverIsExplainableBoundedNeverAutoAppliesAndReturnsUnknownWhenEvidenceInsufficient` — with supplied PASS evidence recommends forex full template, score in 0..1, label not probability of profit, synthetic/proxy data limitations, bounded parameter recommendations; wrong market crypto template is INCOMPATIBLE; template with no evidence is UNKNOWN/null; insufficient OOS sample is UNKNOWN; missing engine dependency is diagnosed INCOMPATIBLE; risk BLOCKED constraint is incompatible.
- UI: `v3TemplateStudioFiltersPreviewsResolverAndExplicitActivation` covers button wiring, UNKNOWN state, limitations, explicit activation; `v3InstitutionalPreviewNeverChangesChartAndActivationRequiresInstitutionalTerminal` covers read-only institutional preview.

## 6. Limits

- Regime/family compatibility, volatility thresholds and parameter deltas are deterministic heuristics, labelled as such, not calibrated forecasts.
- `historicalEvidence` in controller is populated only when orchestrator template evaluations carry walk-forward OOS trades/verdict; in default fresh runs there is none, so resolver returns UNKNOWN honestly.
- `strategyConstraints` is not yet wired to live risk context, so risk compatibility is a documented 0.7 placeholder until constraints are supplied.
- No probability of profit or strategy profitability claim is made.

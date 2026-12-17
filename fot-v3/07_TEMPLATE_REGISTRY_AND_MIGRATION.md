# 07 — Template Registry and Migration

Implemented in `core/p23/src/main/kotlin/com/fot/core/p23/v3/UnifiedTemplates.kt` (commit `d5ae520`). One canonical adapter registry; no second Template OS.

## 1. Native sources preserved

| Source | File | Native persistence | Preserved identifiers |
|---|---|---|---|
| Legacy ChartTemplate | `core/charts/src/main/kotlin/com/fot/core/charts/template/ChartTemplates.kt` | `ChartTemplateRepository` (`chart_templates.json`) | `builtin.clean_price_action`, `builtin.ict_pro`, `builtin.quant_flow`, `builtin.ai_intelligence`, `builtin.multi_timeframe`; user templates retained |
| Template OS | `core/autonomous/src/main/kotlin/com/fot/core/autonomous/template/TemplateOs.kt` | `TemplateOsService` (`template_os.json`) | AI drafts (`ai.draft.*`), history snapshots, imports/exports |
| Institutional | `core/p23/src/main/kotlin/com/fot/core/p23/quant/InstitutionalTemplates.kt` | In-code catalog | `adaptive-dual-hvn-big-trade-pro-crypto-full`, `...-crypto-conservative`, `...-forex-full`, `...-forex-proxy`, `...-balanced-balanced`, `...-research-research` |

The 5 legacy and 6 institutional IDs are verified unchanged by `V3IntelligenceTest.registryPreservesLegacyAndInstitutionalIdsFamiliesAndUserOps` and `V3IntelligenceUiTest.v3TemplateStudioFiltersPreviewsResolverAndExplicitActivation`.

## 2. Adapters

- `LegacyChartTemplateAdapter`: maps `ChartTemplate` (chart/layout/workspace/layers/indicators) to `UnifiedTemplate`; family by legacy ID (`CHART`, `MARKET_STRUCTURE`, `ORDER_FLOW`, `AI_INTELLIGENCE`, `MULTI_TIMEFRAME`); lifecycle active only if repository default; dependencies include `FotChartCanvas`, `FotChartState`, plus `SmcDetector`, `VolumeProfileEngine`/`OrderFlowAnalytics`/`IndicatorRegistry`, `DeterministicIntelligenceEngine`, `HigherTimeframeSeries` as applicable; parameters from indicator params bounded 1..500.
- `TemplateOsAdapter`: adapts isolated `AiTemplateDraft`s as `TemplateLifecycle.DRAFT`, `TemplateSource.TEMPLATE_OS`, `isAiDraft = true`, `userOwned = true`; exposes base template ID, provenance, rationale; never treats drafts as active templates.
- `InstitutionalTemplateAdapter`: adapts the 6 catalog entries; families `CRYPTO`, `FOREX`, `CROSS_MARKET`, `RESEARCH_BACKTEST`; version `2.3.1`; dependencies `DualHvnEngine`, `FootprintEngine`, `BigTradeEngine`, `OrderFlowAnalytics`, `MarketStructureAdapter`, `SharedExecutionEngine`, `RiskEngine`, `FotChartCanvas (dual-profile overlay)`; parameter schema: `valueAreaPct` 50..90, `bucketTicks` 1..10, `hvnThreshold` 1.1..3.0, `lvnThreshold` 0.1..0.9, `largeTradeThresholdPercentile` 0..100 preserving native catalog values 4.0/4.5 unchanged (explicitly not auto-applied to runtime `BigTradeRequest`).
- `TemplateSource.FUTURE` exists for future adapters; no fake future templates are registered.

## 3. Registry API

`UnifiedTemplateRegistry(repository, templateOs, metadataFile)`:

- Query: `all()`, `find(id)`, `byFamily(family)`, `byMarket(market)`, `search(family, market, includeArchived, query)`.
- Validate: `validate(t)` and `validateId(id)` returning `TemplateValidationResult(valid, errors, warnings)`. Checks required fields, market compatibility, engine dependencies, parameter bounds/defaults, illegal IDs, duplicate IDs.
- Lifecycle: `create(name, description, baseId, nowMs)`, `edit(id, reason, nowMs, transform)` (delegates to native Template OS; built-ins read-only `BUILTIN_READ_ONLY`), `duplicate(id, newName, nowMs)`, `delete(id)`, `importTemplate(json, nowMs)`, `exportTemplate(id)`, `versions(id)`, `compareVersions(id, from, to)`, `rollback(id, versionId, nowMs)`, `undo(id)`.
- AI drafts: `approveAiDraft(templateIdOrDraftId, confirmed, nowMs)` requires `confirmed = true` (`CONFIRMATION_REQUIRED` otherwise), creates a NEW user template via `TemplateOsService.applyAiDraft`, never overwrites existing; `discardAiDraft(idOrDraftId)`.
- V3-only archive metadata: `archive(id)`, `restore(id)`, `isArchived(id)`; stored in the registry's own `metadataFile` (`File(dir, "v3/template_metadata.properties")` when persistence is enabled, i.e. `p2.2/v3/template_metadata.properties` in app data). Load failures set `lastLoadWarning`; no native template format change.

All template persistence, versioning, imports, exports, AI draft isolation and rollback authority stay in `ChartTemplateRepository`/`TemplateOsService`.

## 4. 14 families

`TemplateFamily`: `CHART`, `MARKET_STRUCTURE`, `VOLUME_PROFILE`, `FOOTPRINT`, `BIG_TRADE`, `ORDER_FLOW`, `LIQUIDITY`, `STRATEGY`, `MULTI_TIMEFRAME`, `AI_INTELLIGENCE`, `RESEARCH_BACKTEST`, `CRYPTO`, `FOREX`, `CROSS_MARKET` (14 unique IDs). Families are real configurations of existing engines/templates, not new engine implementations. Some families have no standalone base template but are populated by user/AI templates or future adapters; UI shows honest empty state when filters match none.

## 5. Migration and compatibility

- Native files are read and written by existing repositories; no destructive migration.
- `importTemplate` delegates to native `TemplateOsService.importTemplate` (JSON validation/migration), rejects malformed JSON/missing IDs/duplicates; `exportTemplate` delegates to native export format (existing `ChartTemplate` JSON).
- V3 archive metadata is additive and optional; rollback instruction: remove `fot-v3` commits; any V3 metadata file can be deleted without affecting native templates.
- Test `registryPreservesLegacyAndInstitutionalIdsFamiliesAndUserOps` covers built-in read-only protection, user create/edit/compare/duplicate/export, invalid import rejection, archive/restore, restart persistence of archive metadata + user template, AI draft isolation, unconfirmed approval rejection, confirmed approval creating a new user template.
- UI test `v3AiDraftLifecycleNeedsExplicitApprovalAndNeverOverwritesExistingTemplates` confirms draft isolation, unconfirmed rejection, activation refusal, and preservation of "Personal Guard" user template.

## 6. Limits

- Institutional presets are read-only catalog entries; activation remains explicit in `InstitutionalTerminalController`/Screen, not via shared chart legacy template switch.
- Template Studio V3 currently previews and validates parameter schema; it does not provide a full inline parameter form editor (native Template OS flows remain).
- Future adapter family is a placeholder only; no future template data exists.

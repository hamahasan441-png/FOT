# 09 — Unified Template Studio UX

Implementation: `feature/autonomous/src/main/java/com/fot/feature/autonomous/QuantScreens2.kt` (`V3TemplateRegistrySection` inside existing `TemplateStudioDestination`), `AutonomousController.kt` (commit `f75e58f`), `QuantOsScreen.kt` (passes existing `onOpenInstitutionalTerminal` callback). Visual identity preserved: Obsidian/Graphite dark canvas, restrained FOT gold/emerald accents, chart-first Quant OS shell, existing `FotCard`/`FotButton`/`FotFilterChip`/`FotTag` components. No new chart renderer.

## 1. Template Studio capabilities delivered

| V3 requirement | Delivered UI element (test tag) |
|---|---|
| Template catalog | "V3 Unified Template Registry" summary — total/legacy/institutional/AI draft counts, 14 families, source-of-truth note (`v3_unified_registry`); catalog rows (`v3_tpl_<id>`) |
| Family filters | 14 family chips + All (`v3_family_all`, `v3_family_<id>`) |
| Market filters | All/Crypto/Forex chips (`v3_market_all`, `v3_market_crypto`, `v3_market_forex`) |
| Compatibility status | Per-row markets/timeframes/dependency/parameter counts and lifecycle tag; detail markets/instruments/timeframes |
| Template preview | Selected detail panel (`v3_template_detail`) with name, ID, source, version/schema, lifecycle/ownership, active status, provenance, description |
| Configuration editor | **Partial**: parameter schema/ranges/defaults shown read-only (`v3_parameters`); existing native Template OS editing not replaced by a new editor |
| Engine dependency panel | `v3_dependencies` bullet list of real declared dependencies |
| Parameter controls | Parameter schema display + bounded resolver parameter proposals; no inline form widget |
| Validation diagnostics | `v3_validation_diagnostics` via "Validate selected" (`v3_validate`): PASS or FAIL errors/warnings, no template change |
| Version history | Stored native versions row from `unifiedTemplates.versions(id)`; existing Template Studio version section preserved |
| Compare versions | "Compare versions" (`v3_compare_versions`) displays `v3_compare_output` or honest "no earlier stored version" |
| Import/export | Native ChartTemplate JSON export button (`v3_export` → `v3_export_output`); BasicTextField import (`v3_import_input`) + "Import JSON" (`v3_import`) + clear; invalid JSON fails closed |
| AI draft approval | Isolated draft rows in catalog; selected draft shows "Approve draft as new template (confirm)" (`v3_draft_approve_confirm`) and "Discard AI draft" (`v3_draft_discard`); existing AI draft section preserved |
| Active template status | Row/Detail shows `ACTIVE` / "ACTIVE on shared chart state" or "INACTIVE on shared chart state (preview only; not applied)" |
| Rollback | "Rollback to previous native version" (`v3_rollback_previous`) when ≥2 native versions exist; backed by `TemplateOsService.rollbackToVersion` |
| Archive/restore | "Archive (V3 metadata only)" (`v3_archive`) / "Restore from V3 archive" (`v3_restore`), reversible, native template untouched |

Additional sections: "V3 Import / Export" (`v3_import_export`), "V3 Explainable Resolver" (`v3_resolver_panel` / `v3_resolution`), "V3 Research & Backtest" (`v3_research_report`) after running V3 research, and existing P2.2 Template Studio sections (library, personal templates, isolated AI drafts, persisted stores) remain below.

## 2. Flows

- **Preview** — tap "Select / preview" (`v3_select_<id>`) on a catalog row. This only updates `v3SelectedTemplateId` and validation; shared chart state is unchanged.
- **Resolve** — "Resolve (explainable)" (`v3_resolve`) runs off-main via `runAction`; message reads "V3 resolver: no recommendation (...); nothing was applied" until compatible evidence exists. Resolver panel lists UNKNOWN reasons and limitations.
- **Explicit activation (legacy/user chart template)** — "Confirm activate on shared chart" (`v3_activate_confirm`) invokes `activateV3SelectedTemplate(confirmed = true)` → shared `TerminalController.applyTemplateById(id)`. Existing templates/paper records are preserved; test asserts `paperEngine` snapshot unchanged and template ID updates.
- **Institutional preview** — read-only preset; "Open Institutional Terminal" (`v3_open_institutional`) uses existing callback; inline note states preview never changes chart/execution state; activation from Studio returns false with explanation.
- **AI draft** — must be approved explicitly; approval creates a new user template via `TemplateOsService.applyAiDraft`, never overwrites; unconfirmed approval fails (`CONFIRMATION_REQUIRED`); activation of a draft in place is refused.
- **Research** — "Run V3 research" (`v3_run_research`) off-main builds dataset from active shared chart series and selected template, runs `ResearchEvolution.run`, shows verdict, experiment/template, synthetic/point-in-time/look-ahead flags, data fingerprint, config hash, auto-promotion false, Monte Carlo/sensitivity/segment summary and reasons.

## 3. Screenshot evidence (Robolectric JVM renders — NOT device validation)

Recorded with `./gradlew :app:recordRoborazziDebug --offline --tests 'com.fot.app.V3IntelligenceUiTest.shot_*'` (BUILD SUCCESSFUL):

- Desktop 1280×800: [v3_template_studio_desktop.png](visual/v3_template_studio_desktop.png) — Template Studio V3 registry, filter chips, resolver message, desktop layout.
- Phone 390×844: [v3_template_studio_phone.png](visual/v3_template_studio_phone.png) — phone-width layout, horizontally scrollable destination/filter/action rows, V3 registry and preview.

Screenshots were copied to `fot-v3/visual/` for evidence. They are JVM renders, not emulator/device screenshots.

## 4. UI tests

`app/src/test/java/com/fot/app/V3IntelligenceUiTest.kt` — 7 tests pass (`:app:testDebugUnitTest --offline --tests 'com.fot.app.V3IntelligenceUiTest'`, 7/0 failures/errors/skips):

1. `v3TemplateStudioFiltersPreviewsResolverAndExplicitActivation` — filters, empty state, preview-only selection, dependencies/parameters/diagnostics, resolver UNKNOWN, explicit activation preserving paper session, export and invalid import fail-closed.
2. `v3InstitutionalPreviewNeverChangesChartAndActivationRequiresInstitutionalTerminal`.
3. `v3AiDraftLifecycleNeedsExplicitApprovalAndNeverOverwritesExistingTemplates`.
4. `v3ResearchManifestAndVerdictStayHonestAndNeverAutoPromote`.
5. `v3TemplateStudioRendersOnPhoneWidthWithoutExactLiveLabelOrInlineDrafts` — phone qualifier, existing sections preserved, no exact standalone "LIVE" label.
6. `shot_v3TemplateStudioDesktop`.
7. `shot_v3TemplateStudioPhone`.

Regression: `P22UiTest.templateStudioShowsLibraryAndIsolatedDraftsSection` passes with V3 section present.

## 5. UX limitations and not-verified items

- Touch targets use existing design system (`FotButton` min 48dp, `FotFilterChip` 40dp) but real-device ergonomics, font scaling, TalkBack/accessibility traversal, gesture conflict with chart, and scrolling performance are NOT TESTED (no device/emulator).
- Parameter controls are read-only schema plus bounded resolver proposals; full inline editor/dialog remains a gap.
- Cross-engine outcome and 20-layer trace have no dedicated UI card yet; they remain core APIs/tests.
- Institutional presets activate only in Institutional Terminal, so Studio shows a preview + navigation button instead of a second activation path.

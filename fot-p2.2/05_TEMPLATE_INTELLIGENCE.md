# FOT P2.2 — Template Intelligence

## 1. Preserved template foundation

The existing P2.1 `ChartTemplateRepository` and `ChartTemplates` are preserved: 5 built-in templates (`builtin.clean_price_action`, `builtin.ict_pro`, `builtin.quant_flow`, `builtin.ai_intelligence`, `builtin.multi_timeframe`), user templates, schema versioning/migrations, validation, export/import, create/edit/duplicate/delete, default selection and restore defaults. Existing `ChartTemplatesScreen` remains the template editor (create/edit/duplicate/delete/import/export) and is linked from Template Studio.

## 2. Template OS service

`TemplateOsService` wraps the repository and adds a separate JSON store (`files/fot/p2.2/template_os.json`) for AI drafts and version history.

- **Library**: built-in count, user count, default template id, templates, isolated AI drafts.
- **Create/edit/duplicate/delete**: delegates to the repository; delete requires confirmation; built-ins are read-only for edit/undo; delete keeps history so undo can restore a user template.
- **Export/import/validation**: delegates to the repository; imported user templates get a history snapshot.
- **Restore defaults**: restores built-in factory defaults only; all user templates are preserved.
- **Version history**: user templates get snapshots with version id, template id, version number, template content, timestamp, change note and source (`CREATE`, `EDIT`, `DUPLICATE`, `IMPORT`, `UNDO`, `ROLLBACK`, `AI_DRAFT_APPLY`, `DELETE`, `RESTORE_DEFAULT`, `BASELINE`).
- **Undo / rollback**: undo restores the previous stored snapshot of a user template; rollback restores a specific stored version. Built-ins cannot be undone or rolled back; use restore defaults.
- **AI draft isolation**: AI drafts use `ai.draft.*` ids and live only in the isolated draft list. `storeAiDraft` rejects non-draft ids, built-in flags, invalid templates and conflicting drafts. Drafts never enter the repository automatically.
- **Explicit apply**: `applyAiDraft(draftId, confirmed=true)` requires explicit confirmation and creates a NEW user template from the draft; it never overwrites an existing personal template, active configuration, drawings or settings. Without confirmation it returns `CONFIRMATION_REQUIRED`. Discarding a draft removes only the draft.

## 3. Template intelligence engine

`TemplateIntelligenceEngine` evaluates templates deterministically on the supplied series and strategy:

- **Backtest results**: trade count, net PnL, net return, expectancy R, profit factor, max drawdown, Sharpe, risk-adjusted score.
- **Walk-forward stability**: verdict, test windows, OOS trades, OOS expectancy R, OOS max drawdown, overfit warning.
- **Out-of-sample performance**: included in the walk-forward OOS fields.
- **Market regime compatibility**: per-regime compatibility labels from the series and template configuration.
- **Indicator usefulness**: configured indicators, known/visible status, output series count, coverage percent, warm-up bars, relative cost units, useful flag.
- **Chart readability**: deterministic heuristic score and notes from visible layers/indicators/panes.
- **Resource consumption**: deterministic heuristic resource units and note (not measured FPS, memory or battery).

`compareTemplates` and `recommendTemplates` rank templates with a bounded evidence score and return reasons. `generateDraftTemplates` creates isolated AI draft templates with rationale and evaluation summary. `AdaptiveLayoutEngine.plan` produces a layout plan from template settings and available width/height.

Limitations are explicit: templates configure visuals and workspace layout only; they do not change strategy execution rules. Backtest/WFO metrics describe the supplied strategy on the supplied series, not a causal effect of template visuals. Readability and resource values are heuristic proxies, not device benchmarks.

## 4. UI — Template Studio

Template Studio shows library counts, template list with built-in/user/default/active tags, Apply and History actions, version history with rollback and undo, template evaluations with scores/reasons/limitations, recommendations, and isolated AI drafts with explicit "Apply as new user template" and "Discard" actions. "Template editor" opens the preserved P2.1 template editor.

## 5. Verification

- `TemplateOsTest`: create/edit/duplicate/delete, import/export, schema migration, user template preservation, AI draft isolation, undo/rollback, evaluation/comparison/recommendations.
- `P22ControllerTest.templateIntelligenceKeepsDraftsIsolatedAndPreservesUserTemplates`: personal template is never overwritten; drafts are isolated; applying creates a new user template; undo/rollback and restore defaults preserve user templates.
- `P22UiTest.templateStudioShowsLibraryAndIsolatedDraftsSection`: library and isolated drafts section render.
- Screenshots: `p22_template_studio_phone.png`, `p22_template_studio_tablet.png`.
- Observed: `:core:autonomous:test` 52 tests, 0 failures; full suite 402 tests, 0 failures.

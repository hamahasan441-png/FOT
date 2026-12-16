# Appendix — Screen Specifications (SCR-01 to SCR-25)

## SCR-01 — Main Dashboard

- **Purpose:** Give an at-a-glance, evidence-first view of markets, active signals, virtual exposure, data health, and items needing review.
- **Layout:** Phone: compact header, market-status strip, 'Needs attention' cards, watchlist preview, active signals list, bottom navigation. Tablet: 3-column summary grid with index cards, signal feed, virtual portfolio snapshot, and data-health panel.
- **Primary components:** Global header, Data-health summary, Regime/volatility tiles, Active signals, Virtual exposure summary, Alerts, Quick actions: Open Workspace, Review Signal
- **Navigation:** Bottom nav (Home, Workspace, Signals, Virtual, More); tapping a signal opens Signal Detail; tapping an instrument opens Workspace with that instrument loaded.
- **Empty state:** No watchlists or signals: explain what to add, offer 'Add instrument' and 'Open Market Watch'.
- **Loading state:** Skeleton cards labelled with section names; never show zeroes as real values while loading.
- **Error state:** Section-level error card with Retry and Last successful update time; other sections stay usable.
- **Offline state:** Persistent offline banner; cached values labelled 'Cached as of <time>'; live tiles show UNAVAILABLE, not zero.
- **Warning state:** Risk-limit or stale-feed banner above affected cards; tapping opens the relevant assessment.
- **Accessibility behavior:** Cards are logical reading groups; summaries include text labels beside color; pull-to-refresh has accessible action; charts have 'View as table'.

## SCR-02 — Full Trading Workspace

- **Purpose:** Host the complete chain from market analysis to trade planning, virtual order, position management, and review in one context.
- **Layout:** Tablet: global header (56dp), navigation rail (72dp), Market Watch (240dp), Main Chart (flex), Intelligence/Plan panel (360dp), Bottom Workspace (240dp, collapsible). Phone: two-row global header, 40-44% height chart, tabbed lower panel (Intelligence, Plan, Workspace), Market Watch bottom sheet, sticky context bar.
- **Primary components:** Global Header, Market Watch, Main Chart, Intelligence Panel, Signal & Trade Planning Panel, Bottom Workspace tabs, Human Review button, Feed/freshness chips
- **Navigation:** Instrument from Market Watch or Dashboard; tabs inside lower panel; full-screen expand for chart/panel; back returns to prior instrument state.
- **Empty state:** No instrument selected: show recent instruments and Market Watch CTA; chart area explains data requirements.
- **Loading state:** Panel-level skeletons; chart shows axes and 'Loading <instrument> <timeframe>' with feed name.
- **Error state:** A failed panel shows an inline error and retry; chart errors must not hide the header or plan state.
- **Offline state:** Chart shows stored data with as-of watermark; live-only overlays disabled; plan panel marks 'Network required to publish/order'; queued drafts visible.
- **Warning state:** Banner for STALE/DEGRADED feed, strategy disabled, risk BLOCKED/WARNING/UNKNOWN, or broker read-only; each links to evidence.
- **Accessibility behavior:** Pane titles are headings; keyboard/switch focus order follows header→chart→panel; chart has table alternative; 48dp touch targets; dynamic type wraps panel labels.

## SCR-03 — Institutional Chart

- **Purpose:** Render the primary quantitative view with provenance, overlays, drawings, signals, virtual orders, and replay markers.
- **Layout:** Fullscreen landscape on tablet; full-width card on phone; top toolbar for symbol, timeframe, feed, indicators; left/bottom drawing toolbar; right-side overlay list collapsible.
- **Primary components:** Candles/bars, Crosshair OHLC readout, Session bands, Feed + freshness badge, Indicator pane, Drawing tools, Signal/order overlays, Evidence/invalidation markers, Legend/overlay manager
- **Navigation:** Timeframe and feed selectors; expand/collapse panels; overlay manager; long-press crosshair for data/evidence details.
- **Empty state:** No data for selected instrument/timeframe/feed: show reason and available feeds/timeframes, not a blank grid.
- **Loading state:** Axes and indicator placeholders; spinner with instrument/timeframe/feed; cancel if slow.
- **Error state:** Feed error/parse error banner; preserve loaded bars and clearly label partial view.
- **Offline state:** Stored bars plus 'Offline — data as of <UTC/timezone>'; live-only indicators disabled or marked cached.
- **Warning state:** Overlays for gaps, revisions, stale data, corporate action/roll, and ambiguous intrabar fills; tapping opens detail.
- **Accessibility behavior:** Chart has text summary and data-table alternative; high-contrast palettes; color-blind-safe bullish/bearish patterns; optional reduced-motion for pan/zoom; crosshair readout is accessible via focus.

## SCR-04 — Market Watch

- **Purpose:** Organize, search, filter, and monitor instruments with prices, change, spread, session status, and alerts.
- **Layout:** Phone: full-screen list with search bar and filter chips; swipe actions for alert/remove. Tablet: docked pane inside Workspace and a full-page view with multi-column table.
- **Primary components:** Search, Watchlist tabs, Instrument rows/cards, Price/change, Spread, Market status, Alert toggle, Sort/filter
- **Navigation:** Tap row opens Workspace; long-press opens context actions; search adds instruments; back returns to previous list.
- **Empty state:** No instruments: show search suggestions and explain how to add; no fake rows.
- **Loading state:** Skeleton rows; preserve current watchlist.
- **Error state:** Failed refresh shows inline banner with Retry and last update.
- **Offline state:** Cached quotes marked with as-of time; live price/spread unavailable; alert creation may queue but says so.
- **Warning state:** Delayed/stale/closed-market badges; spread unusually wide flagged; halted/suspended status prominent.
- **Accessibility behavior:** Rows are focusable buttons with full text alternative (instrument, price, change, spread, status); no color-only direction cues; search has clear label.

## SCR-05 — Signal Center

- **Purpose:** List, filter, and triage signals across statuses, strategies, instruments, timeframes, and performance.
- **Layout:** Phone: status tabs/filter chips, signal cards with direction badge, instrument, entry/SL/TP, status, confidence components, and age. Tablet: split list + preview pane.
- **Primary components:** Filter bar, Status tabs, Signal cards/table, Publish time and expiry, Strategy ID/version, Mini evidence summary, Search
- **Navigation:** Tap opens Signal Detail; filters persist; deep link from notifications; back restores scroll/filter.
- **Empty state:** No signals match: explain filters and offer Clear filters; distinguish 'no signals yet' from 'none match'.
- **Loading state:** Skeleton cards with filter bar usable; show count placeholder not 0.
- **Error state:** List error with Retry; filters remain; existing cached list can be shown with 'stale' label.
- **Offline state:** Cached signals available; new signals/AI updates marked unavailable; no action implies a live signal.
- **Warning state:** Expired/invalidated/risk-blocked signals are clearly marked and excluded from 'actionable' counts; amber warning banner for stale feed context.
- **Accessibility behavior:** Status conveyed by text + icon + color; cards ordered by publish time; badges have TalkBack labels; filter chips have selected state.

## SCR-06 — Signal Detail

- **Purpose:** Explain one signal version completely: thesis, evidence, contradictions, strategy, risk, confidence components, costs, invalidation, and linked orders.
- **Layout:** Phone: sticky header (instrument/direction/status), scrollable sections, sticky bottom action 'Review trade plan' when eligible. Tablet: two columns—evidence/timeline left, trade plan/risk/version history right.
- **Primary components:** Signal header, Status timeline, Hypothesis/scenario cards, Evidence & contradictions, Confidence components with definitions, Risk assessment, Trade plan preview, Version history, Decision Replay link
- **Navigation:** From Signal Center/chart/notification; linked instrument opens Workspace; version selector opens prior version read-only; Replay opens timeline at decision time.
- **Empty state:** Draft/preliminary signal shows 'Not published' and missing-requirements checklist.
- **Loading state:** Section skeletons; status header loads first.
- **Error state:** Failed section shows error and retry; original signal metadata remains visible if cached.
- **Offline state:** Cached immutable content visible; live risk/price revalidation unavailable; ordering disabled with reason.
- **Warning state:** Risk WARNING/BLOCKED/UNKNOWN, expiry, invalidation, data-quality flags, and 'simulated only' notice shown above actions.
- **Accessibility behavior:** Headings and sections navigable; confidence values have text labels and ranges; charts/tables have summaries; sticky action is reachable by keyboard/TalkBack.

## SCR-07 — AI Intelligence Center

- **Purpose:** Show structured agent outputs, multi-hypothesis comparison, model routing, provenance, and failures without presenting AI as an oracle.
- **Layout:** Phone: instrument context header, hypothesis cards, agent-run accordion, router status. Tablet: 3-pane layout—hypotheses, evidence graph/table, agent run/provenance inspector.
- **Primary components:** Hypothesis matrix, Support/contradict/missing evidence lists, Critic findings, Agent run list, Model/prompt version, Cost/latency, Manual 'Run analysis' control, Unavailable/degraded states
- **Navigation:** Tabs: Hypotheses, Evidence, Agent Runs; link to Decision Replay; link to Strategy Detail.
- **Empty state:** No analysis yet: explain required data and offer 'Run analysis' when online; do not fabricate a preview.
- **Loading state:** Per-agent progress with status labels (deterministic done, critic waiting, etc.); allow cancel.
- **Error state:** Failed agent card shows error class, retry policy, and fallback status; no blank answer shown as analysis.
- **Offline state:** Deterministic cached analysis can be viewed; cloud AI marked UNAVAILABLE; Run disabled.
- **Warning state:** Uncalibrated probability omitted or marked 'insufficient calibration'; conflicts and failed agents flagged.
- **Accessibility behavior:** Tables scroll and expose row/column headers; agent status text not color-only; truncated outputs expandable.

## SCR-08 — Strategy Intelligence

- **Purpose:** Show which strategies are production/candidate, their regime fit, reliability, conflicts, and current eligibility.
- **Layout:** Phone: segmented list of Production/Candidate/Disabled, filter by family/asset; cards show health and regime fit. Tablet: table + detail side panel.
- **Primary components:** Strategy table/cards, Family filter, Production/candidate badge, Version, Regime fit, Reliability trend, Conflict/disabled reasons, Enable/pause control (user-scoped)
- **Navigation:** Tap opens Strategy Detail; filter persists; admin/approval actions require role-gated flow (if backend roles exist).
- **Empty state:** No strategies registered: explain candidate import/registration path.
- **Loading state:** Skeleton rows; keep global context.
- **Error state:** Error per list/panel with retry; strategy enable/disable actions fail atomically with message.
- **Offline state:** Cached registry view read-only; no promotion/disable without server confirmation.
- **Warning state:** Deteriorating/disabled/conflicted strategies flagged; 'user disabled' vs 'auto disabled' distinguished.
- **Accessibility behavior:** Table has responsive card fallback; trend charts have text values; controls expose current state.

## SCR-09 — Strategy Detail

- **Purpose:** Document a strategy version's rules, parameters, evidence, validation, performance, dependencies, and lifecycle events.
- **Layout:** Phone: header with version dropdown; tabs Overview, Rules, Performance, Experiments, Versions, Audit. Tablet: header + two-column content with sticky version selector.
- **Primary components:** Strategy header, Lifecycle stepper, Rule/parameter viewer, Dataset/feature dependencies, Backtest/walk-forward summary, Regime breakdown, Promotion/rollback timeline, Diff against another version
- **Navigation:** From Strategy Intelligence, Signal Detail, or Backtest; version selector switches read-only snapshot; open Backtest Workspace.
- **Empty state:** Candidate with no validation: show checklist and 'Run validation' CTA.
- **Loading state:** Section skeletons; version selector disabled until loaded.
- **Error state:** Missing validation/experiment data shown as 'Not available', not as zero performance.
- **Offline state:** Cached summary and rules visible; run/promotion actions disabled.
- **Warning state:** Production vs candidate distinction, deteriorating metrics, insufficient sample, overfitting warning.
- **Accessibility behavior:** Stepper has text status; parameter diffs accessible as list; tables have captions.

## SCR-10 — Quant Research

- **Purpose:** Launch, organize, and inspect research projects, datasets, hypotheses, experiments, and notebooks/jobs.
- **Layout:** Phone: project cards, recent experiments, job status; create run sheet. Tablet: project/experiment list, detail workspace, job queue panel.
- **Primary components:** Projects, Datasets with coverage/provenance, Experiments, Job queue/status, Metric summaries, Reproducibility manifest, New experiment flow
- **Navigation:** From More/Research; experiment opens Backtesting Workspace; dataset opens coverage detail.
- **Empty state:** No projects: explain first experiment steps and data requirements.
- **Loading state:** Job list skeleton; queued/running statuses update without blocking UI.
- **Error state:** Failed job shows error, logs link, and retry policy; never silently discard a job.
- **Offline state:** No new remote jobs; cached results and manifests remain viewable; queue disabled with explanation.
- **Warning state:** Dataset licence restrictions, missing coverage, small sample, or pending data-quality gate shown before run.
- **Accessibility behavior:** Status text and icon; metrics table alternatives; job controls labelled; progress not conveyed by animation alone.

## SCR-11 — Backtesting Workspace

- **Purpose:** Configure and inspect historical simulations, walk-forward splits, costs, trades, and out-of-sample results.
- **Layout:** Phone: stepper (Data → Strategy → Costs/Rules → Run → Results), summary tabs. Tablet: left configuration panel, center chart/equity curve, right metrics and trade list, bottom log.
- **Primary components:** Dataset/window selector, Strategy/version and parameter form, Cost/fill model config, Split/walk-forward timeline, Equity/drawdown chart, Metrics panel, Trade list, Run/Cancel, Reproducibility manifest
- **Navigation:** From Quant Research/Strategy Detail; trade click opens chart at bar; back preserves config draft.
- **Empty state:** No run selected: guide to configure or choose saved run.
- **Loading state:** Queued/running state with progress and cancel; partial results not presented as final.
- **Error state:** Validation errors beside fields; run failure shows log, stage, and safe retry.
- **Offline state:** Configuration drafts cached locally; runs require backend; cached completed results viewable.
- **Warning state:** Look-ahead guard failures, data gaps, small sample, high parameter count, or cost assumptions stop/mark the run.
- **Accessibility behavior:** Forms have persistent labels and error text; chart data table available; metrics use table semantics; step state text-based.

## SCR-12 — Virtual Trading

- **Purpose:** Overview of the FOT_VIRTUAL account, pending orders, open positions, recent fills, and venue separation.
- **Layout:** Phone: account header, tabs (Positions, Orders, History), cards; new order CTA disabled unless in review flow. Tablet: account summary + positions table + orders panel + trade history.
- **Primary components:** Account balance/equity/margin, Exposure summary, Positions, Pending orders, Fills, Venue banner 'FOT Virtual — not broker execution', Reset/clone (guarded)
- **Navigation:** From bottom nav Virtual; position opens Management; order opens Order Detail; trade opens Review.
- **Empty state:** No account/positions: explain virtual account creation with proposed defaults (subject to D13-19).
- **Loading state:** Balance and positions skeletons; do not display $0 as real.
- **Error state:** Ledger/valuation error banner; positions may still show with 'valuation unavailable'.
- **Offline state:** Cached positions visible with as-of time; valuations marked stale; new orders disabled or queued with revalidation notice.
- **Warning state:** Loss-limit breach, margin call, stale prices, kill switch active, or broker-demo data present elsewhere flagged.
- **Accessibility behavior:** Money values include currency and sign text; tables have headers; 'not broker execution' notice read on screen entry.

## SCR-13 — Virtual Order Detail

- **Purpose:** Show one order's full state history, fill model, costs, linked signal/risk, and reject/cancel/expire reasons.
- **Layout:** Phone: header, timeline, details accordion, linked trade plan. Tablet: two columns—timeline/details and price/chart context.
- **Primary components:** Order header/status, State timeline, Fill model + price source, Cost breakdown, Idempotency key/venue, Linked signal/decision/risk, Cancel/expire info, Audit events
- **Navigation:** From Virtual Trading, chart overlay, or Signal Detail; linked IDs open their screens.
- **Empty state:** Draft order preview shows missing confirmations and not-yet-validated fields.
- **Loading state:** Timeline skeleton; header loads first.
- **Error state:** Missing states/cost data shown as error with reference ID; no reconstructed guesses.
- **Offline state:** No order submission; cached detail viewable; pending offline queue clearly separated.
- **Warning state:** AMBIGUOUS_INTRABAR, partial-fill model, queued-offline, or rejected state explained.
- **Accessibility behavior:** Timeline is an ordered list with timestamps; status text; cost table accessible.

## SCR-14 — Virtual Position Management

- **Purpose:** Manage an open virtual position: inspect risk, modify protected orders, partial close, break-even, trailing stop, and review events.
- **Layout:** Phone: position header with P&L, risk bar, action sheet, event timeline. Tablet: position chart + ticket + risk panel + event log.
- **Primary components:** Position summary, Current price/valuation source, SL/TP bracket, Modify SL/TP, Partial close, Break-even/trailing controls, Risk/exposure impact preview, Event log
- **Navigation:** From Virtual Trading/Order Detail/chart overlay; back returns to prior view; confirmation sheet before each change.
- **Empty state:** No open position selected: return to Virtual Trading list.
- **Loading state:** Quote/valuation loading state; actions disabled until fresh data arrives.
- **Error state:** Rejected modification shows reason; unchanged position highlighted.
- **Offline state:** View cached position; price unavailable; modifications disabled or queued only if policy allows, with revalidation warning.
- **Warning state:** Stale price, wide spread, risk-limit breach, ambiguous fill, or kill switch blocks changes.
- **Accessibility behavior:** P&L has text sign and change; sliders/fields labelled; confirmation dialogs focus-trapped; chart alternative.

## SCR-15 — Trade History

- **Purpose:** Review closed virtual trades, filters, outcome, costs, linked signals, and decision-quality labels.
- **Layout:** Phone: filter chips, trade cards with result and decision-quality badge. Tablet: sortable table + detail drawer.
- **Primary components:** Filters (instrument, strategy, venue, outcome, date), Trade rows, P&L and costs, R multiple, Decision quality vs outcome, Trade Review link, Export (licensed-safe)
- **Navigation:** From Virtual Trading/History; opens Trade Review; filter state preserved.
- **Empty state:** No closed trades: explain that history appears after positions close; no sample data unless explicitly marked.
- **Loading state:** Skeleton rows; summary metrics marked loading, not zero.
- **Error state:** Partial load errors show banner and retry; already loaded rows remain.
- **Offline state:** Cached history available; new sync pending marker; export limited to local.
- **Warning state:** Venue labels (FOT_VIRTUAL/BROKER_DEMO) and ambiguous-intrabar flags retained.
- **Accessibility behavior:** Table accessible with column headers; outcome not color-only; sorting announced.

## SCR-16 — Performance Analytics

- **Purpose:** Measure simulated performance with distributions, costs, regime/session breakdowns, calibration, and decision quality.
- **Layout:** Phone: metric cards + tabs for Equity, Breakdown, Distribution, Calibration. Tablet: filter bar, KPI row, multi-chart grid, table.
- **Primary components:** Date/account/strategy filters, Equity/drawdown chart, Expectancy/profit factor/hit rate, Win/loss and R distributions, By instrument/session/regime, Signal vs trade performance, Calibration panel (only when valid), Cost attribution
- **Navigation:** From Virtual/More; tapping segment filters Trade History; link to Backtesting for research comparisons.
- **Empty state:** Not enough closed trades: show sample-size requirement and disable misleading ratios.
- **Loading state:** Skeleton charts and KPI placeholders.
- **Error state:** Panel-level errors; never substitute zero values for missing metrics.
- **Offline state:** Cached snapshot with as-of label; recalculation requiring backend disabled.
- **Warning state:** Small sample, uncalibrated probability, unrealized-only equity, or decision-quality caveat shown.
- **Accessibility behavior:** Every chart has data-table alternative; KPI labels include units; color-independent series styling.

## SCR-17 — Risk Dashboard

- **Purpose:** Show risk limits, exposure, correlated clusters, data freshness, warnings/vetoes, kill-switch state, and policy version.
- **Layout:** Phone: risk-score/limits cards, exposure heatmap (accessible table toggle), recent risk events. Tablet: limit panel, heatmap, exposure table, policy/audit timeline.
- **Primary components:** Risk policy/version, Per-trade/daily/drawdown usage, Exposure by instrument/asset/currency, Correlated clusters, Risk heatmap, Veto/warning feed, Kill-switch control (role-gated), Unknown/stale indicators
- **Navigation:** From More/Workspace; heatmap cell opens RiskAssessment detail; signals/orders link to their risk record.
- **Empty state:** No account or risk policy: show setup state; do not imply zero risk.
- **Loading state:** Limit skeletons; kill-switch state loads first.
- **Error state:** Risk-engine unavailable shows global blocking banner on trading surfaces; cached display marked stale.
- **Offline state:** Cached limits/positions with as-of time; risk checks unavailable; order actions blocked.
- **Warning state:** UNKNOWN is shown as UNKNOWN, never green/PASS; kill switch, limit breaches, data gaps prominent.
- **Accessibility behavior:** Heatmap has equivalent table with PASS/WARNING/BLOCKED/UNKNOWN text and icons; risk bars numeric; kill switch has confirmation and state.

## SCR-18 — Broker Connections

- **Purpose:** Explain and manage permitted broker modes (read-only, demo/paper) separately from FOT Virtual, show capability discovery, health, scopes, and data-use limits.
- **Layout:** Phone: mode cards (Local Virtual, Read-only optional, Broker Demo optional), connection cards, capability table. Tablet: three-column mode comparison + connection detail + audit log.
- **Primary components:** Mode comparison, Broker list/connection cards, Auth/consent flow entry, Capability matrix, Health/rate-limit state, Data entitlement notice, Disconnect/revoke, Audit log, Last sync
- **Navigation:** From More; begin consent in Custom Tab/browser; read-only or demo details open capability/audit; never opens live order ticket.
- **Empty state:** No broker connected: explain each mode, what is permitted, and that local virtual trading works without one.
- **Loading state:** Status/skeleton per connection; OAuth callback state visible.
- **Error state:** Auth/connection errors mapped to actionable text (expired, revoked, rate-limited, unsupported capability); no secret values shown.
- **Offline state:** Connections show UNAVAILABLE; cannot link/refresh; cached account data labelled stale.
- **Warning state:** Read-only has no order controls; demo mode persistent warning; data-display rights or missing capability flagged.
- **Accessibility behavior:** Capability matrix accessible; read-only/demo status in text; OAuth external flow has back guidance.

## SCR-19 — AI Provider Management

- **Purpose:** Manage approved AI providers/models, task routing, data policy, budgets, spending, latency, failures, and local model availability.
- **Layout:** Phone: provider cards, task routing list, budget card; Tablet: provider table, route editor, usage/cost charts, failure log.
- **Primary components:** Provider status, Model catalog/capabilities (schema/vision/tools/context), Per-task route/fallback, Data policy (collection denied/ZDR if available), Budget/token/latency usage, Test key (server-side only), Failure/rate-limit log
- **Navigation:** From More; no secret entry on device unless a server-side flow explicitly returns a one-time setup; provider detail read-only.
- **Empty state:** No providers configured: show server-side setup instructions; cloud AI unavailable, deterministic analysis remains.
- **Loading state:** Provider health/usage skeletons.
- **Error state:** Test/route errors show code and provider message (redacted); disable invalid route atomically.
- **Offline state:** Provider controls disabled; cached status marked stale; no calls attempted.
- **Warning state:** Data-training risk, no ZDR, budget nearing cap, fallback unavailable, or capability mismatch flagged.
- **Accessibility behavior:** Capability matrix readable; usage charts have tables; budgets include numbers and currency.

## SCR-20 — Data Provider Management

- **Purpose:** Manage market-data feeds, coverage, licensing notes, entitlements, health, quality metrics, and ingestion status per asset class.
- **Layout:** Phone: feed cards with status/quality, coverage drawer. Tablet: feed table, coverage matrix, quality timeline, ingestion jobs.
- **Primary components:** Provider/feed list, Asset coverage matrix, Entitlement/licence notes, Health/latency/stale indicators, Quality score/gaps/revisions, Ingestion sync controls, Last successful data time
- **Navigation:** From More; feed row opens coverage/details; quality event opens audit/data-quality detail.
- **Empty state:** No feeds: guide to backend configuration (secrets never shown); app works with stored history.
- **Loading state:** Coverage/health skeletons.
- **Error state:** Feed errors show mapped category (auth, rate limit, timeout, schema, parse); other feeds unaffected.
- **Offline state:** All live feeds UNAVAILABLE; stored data status and coverage still visible.
- **Warning state:** Stale, degraded, licence-expiring, missing asset coverage, or non-commercial-use flags prominent.
- **Accessibility behavior:** Coverage matrix has text cells (available/delayed/unavailable); health status text + icon; charts tabular.

## SCR-21 — Learning and Memory Center

- **Purpose:** Inspect episodic, semantic, and strategy memory; learning experiments; calibration; and decision-quality reviews without letting AI rewrite history.
- **Layout:** Phone: tabs Memory / Experiments / Decision Quality; list/cards. Tablet: memory explorer, evidence/provenance panel, experiment list.
- **Primary components:** Memory type tabs, Search/filter, Memory records with provenance/support, Hypothesis vs validated label, Experiment results, Decision quality vs outcome view, Delete/retention controls where allowed
- **Navigation:** From More; record links to source decisions/trades; experiment links to Backtesting.
- **Empty state:** No validated memories: explain how observations become candidates and remain unvalidated.
- **Loading state:** List and provenance skeletons.
- **Error state:** Failed provenance load blocks promotion actions and shows error; no untraceable memory displayed as validated.
- **Offline state:** Cached read-only; new learning jobs disabled.
- **Warning state:** Low support, conflicting evidence, distribution drift, or 'not statistically validated' labels.
- **Accessibility behavior:** Memory labels in text; tables accessible; filter controls labelled.

## SCR-22 — Decision Replay

- **Purpose:** Reconstruct what FOT knew at decision time and show the subsequent outcome separately, with no future-data leakage.
- **Layout:** Phone: decision header, timeline scrubber, panel tabs (Market, Evidence, Strategy, Risk, Signal, Orders, Outcome). Tablet: chart with as-of cutoff, left timeline, right evidence/agent inspector, bottom outcome strip.
- **Primary components:** As-of clock/cutoff, Replay timeline, Market snapshot, Data-quality badge, Hypotheses/agent runs, Strategy/risk/decision, Signal/order events, Separate forward-outcome view, Hash/integrity indicator
- **Navigation:** From Signal Detail, Decision, Trade Review, or Audit; next/previous event; open replay in Workspace; exit returns to live context.
- **Empty state:** No replayable snapshot: explain required recorded artifacts; never reconstruct from current data silently.
- **Loading state:** Replay reconstruction progress with explicit cutoff; no live data shown until ready.
- **Error state:** Hash/manifest mismatch blocks replay with integrity error and incident reference.
- **Offline state:** Cached replay snapshots available only if all required artifacts are local and verified; otherwise unavailable.
- **Warning state:** Preliminary data, revisions, or incomplete tick coverage flagged; outcome section labeled 'not known at decision time'.
- **Accessibility behavior:** Timeline is ordered list; chart has table alternative; playback controls labelled; reduced-motion default.

## SCR-23 — Notifications and Alerts

- **Purpose:** Manage alert rules, channels, quiet hours, delivery history, and signal notification preferences.
- **Layout:** Phone: alerts list, rule editor sheet, channel settings, delivery log. Tablet: two-column rules and history.
- **Primary components:** Alert rules, Price/signal/risk condition builder, Channel toggles (in-app, local, push if approved), Quiet hours, Delivery history/failures, Permission status, Test alert
- **Navigation:** From More and bell icon; rule links to instrument; test creates clearly marked test notification.
- **Empty state:** No alerts: templates 'Signal becomes ACTIVE', 'Risk limit near', 'Data stale'.
- **Loading state:** List skeleton; permission state loads first.
- **Error state:** Delivery failure shown in history with reason; rule remains; no duplicate sends on retry.
- **Offline state:** Local alerts for available cached data can be configured; push/cloud delivery marked unavailable; no false delivery guarantee.
- **Warning state:** Notification permission denied; FCM unavailable/device without Play services; data-sensitive payload notice.
- **Accessibility behavior:** Toggles have state labels; time pickers accessible; test result announced.

## SCR-24 — Settings

- **Purpose:** Configure display, timezone, risk limits (user-scoped), data feeds, storage/retention, accessibility, privacy, and safety controls.
- **Layout:** Phone: grouped list → detail screens; Tablet: left category rail, right pane.
- **Primary components:** Profile/install identity, Appearance & accessibility, Timezone/number format, Default instrument/timeframe, Risk policy preferences (within server policy), Storage/retention, Data providers/feeds, AI preferences, Privacy/export/delete, About/version/build
- **Navigation:** From More; destructive actions require confirmation; secrets never displayed.
- **Empty state:** Not applicable; default values shown with source (policy/default/user).
- **Loading state:** Settings group skeletons; local preferences load immediately.
- **Error state:** Save failure reverts field and explains; invalid risk values inline.
- **Offline state:** Local display settings editable and saved; server-controlled settings read-only with offline notice.
- **Warning state:** Changing risk limits, deleting data, rotating install identity, or disabling notifications requires clear warning.
- **Accessibility behavior:** Full dynamic type; grouped headings; switches labelled; no icon-only settings.

## SCR-25 — Data Backup and Audit Center

- **Purpose:** Create/restore encrypted backups, inspect audit trail, verify data integrity, and manage retention/deletion.
- **Layout:** Phone: backup cards, restore flow, audit list. Tablet: backup/restore panel, integrity summary, filterable audit table.
- **Primary components:** Backup now/export, Last backup + encryption state, Restore wizard, Integrity/chain verification, Audit event filters, Retention/deletion requests, Export licence warnings, System health summary
- **Navigation:** From More; audit event links to decision/signal/order/broker record; restore requires passphrase and confirmation.
- **Empty state:** No backups: explain what is included/excluded (never secrets) and recommended cadence.
- **Loading state:** Backup/verification progress with cancel where safe; do not claim complete before verification.
- **Error state:** Wrong passphrase/corrupt backup shows safe failure with no partial restore; audit chain failure raises critical incident banner.
- **Offline state:** Local export/backup to device storage may work if encryption keys available; cloud backup/restore unavailable.
- **Warning state:** Secrets excluded; provider licence may restrict export; deleting user data does not rewrite audit history where retention applies.
- **Accessibility behavior:** Progress and results text-based; confirmation dialogs labelled; audit table accessible and filterable by keyboard.

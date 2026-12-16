# D07 — UX/UI Design Specification

| Field | Value |
|---|---|
| Deliverable | D07 — UX/UI Design Specification |
| Date | 2026-12-15 |
| Canonical screen register | `registers/screens.csv`, `registers/screens.md` (25 screens) |
| Visual mockup artifact | **FOT — UI System and Workspace Mockups** (design artifact; see §7.7) |
| Status | Design direction for review; device priority and renderer choices remain open |

## 7.1 Visual identity

### 7.1.1 Brand concept: "The Accountable Terminal"

FOT should feel like a professional quantitative desk tool: calm, dense where useful, evidence-forward, and trustworthy. It must not look like a generic chatbot, a neon casino, or a wall of unlabeled indicators.

**Brand attributes:** precise, calm, accountable, observant, technical, restrained.

**Voice:** short, direct, evidence-based. Say "Risk blocked: data is stale (2m 40s old)" not "Something went wrong." Say "Simulated — not broker execution" wherever a virtual/demo result could be mistaken for real.

### 7.1.2 Logo and app icon direction

- **Wordmark:** `FOT` in Space Grotesk SemiBold, wide tracking (+80 to +120 units). A compact symbol may sit to the left or above.
- **Symbol direction:** a "focus aperture" built from three offset horizontal bars that read as an abstract `F` inside a broken square bracket, suggesting a chart window and a frame of accountability. Optional single amber dot marks the "current focus/decision point". Avoid candlestick clichés, bulls/bears, coins, or rockets.
- **App icon:** obsidian rounded-square / adaptive icon background with the mint focus symbol and one small amber focus dot; must remain legible at 48dp and in monochrome themed icons. Provide safe-zone variants; no text inside the icon.
- **Clear space:** at least the height of the symbol's middle bar on all sides.
- **Do not:** use gradient-heavy "AI" sparkles as the main identity, red/green finance clichés as the logo, or the word "quantum" in the product name.

### 7.1.3 Color system (Obsidian Terminal)

These are design tokens, not arbitrary per-screen colors. A high-contrast theme variant uses the same semantic names with stronger borders/text. A light theme is not part of P1 scope.

| Token | Hex | Use |
|---|---|---|
| `bg.canvas` | `#070B12` | App background / deepest layer |
| `bg.surface` | `#0E1622` | Primary panels/cards |
| `bg.raised` | `#152132` | Raised cards, selected rows, chart pane headers |
| `bg.overlay` | `#1B2A3F` | Sheets, dialogs, hover/elevated controls |
| `border.subtle` | `#223247` | Hairlines, panel borders |
| `border.strong` | `#36506F` | Focus rings, selected outlines, table dividers needing emphasis |
| `text.primary` | `#EAF2FB` | Primary text |
| `text.secondary` | `#9FB0C3` | Secondary labels/metadata |
| `text.muted` | `#74879C` | Non-essential hints (minimum size/contrast use only) |
| `primary` | `#52E0C2` | Primary actions, focus, selected state, brand accent |
| `primary.pressed` | `#3BC8AB` | Pressed primary |
| `on.primary` | `#03110D` | Text/icon on primary |
| `info` | `#6FB6FF` | Informational links/neutral highlight |
| `warning` | `#F5B84B` | WARNING risk, degraded data, demo venue |
| `danger` | `#FF6374` | BLOCKED, destructive actions, errors, bearish cues when paired with bear color |
| `unknown` | `#B99CFF` | UNKNOWN/UNVERIFIED states |
| `bull` | `#2BD6A4` | Bullish price/positive direction (always paired with glyph/text) |
| `bear` | `#FF6B7A` | Bearish price/negative direction (always paired with glyph/text) |
| `neutral.data` | `#9FB0C3` | Range/neutral data |
| `chart.grid` | `#172536` | Chart grid lines |
| `chart.crosshair` | `#A9BDD3` | Crosshair/measurement |
| `chart.session.asia` | `#1E3A4A33` | Asia session band (subtle) |
| `chart.session.london` | `#2A4D5C33` | London session band |
| `chart.session.newyork` | `#31425E33` | New York session band |
| `focus.ring` | `#52E0C2` | Keyboard/switch focus outline |

**Contrast rule:** body text and critical labels must meet WCAG AA (4.5:1; large/bold text 3:1). `text.muted` is only for non-critical hints at 14sp+ and must still meet AA against its background; if it fails, use `text.secondary`. Run contrast checks in design tooling and automated UI tests. Color never carries meaning alone: use text label + icon + shape/pattern.

### 7.1.4 Typography and numeric style

| Role | Family | Phone | Tablet | Notes |
|---|---|---|---|---|
| Display | Space Grotesk SemiBold | 32sp / 38 line | 40sp / 46 line | Rare; onboarding/empty hero, earnings-style summary |
| H1 | Space Grotesk SemiBold | 26sp / 32 | 30sp / 36 | Screen title |
| H2 | Space Grotesk Medium | 20sp / 26 | 22sp / 28 | Section title |
| H3 | Inter SemiBold | 16sp / 22 | 18sp / 24 | Card title |
| Body | Inter Regular | 15sp / 22 | 15sp / 22 | Primary reading text |
| Small | Inter Regular/Medium | 13sp / 18 | 13sp / 18 | Metadata, helper text |
| Caption/Label | Inter SemiBold uppercase | 11sp / 14, tracking +40 | 11sp / 14 | Badges, table headers, eyebrow labels |
| Mono/Numeric | JetBrains Mono | 13–16sp / tabular | 13–16sp / tabular | Prices, quantities, timestamps, IDs, P&L |

**Rules**
- Prices and quantities use tabular numerals to prevent alignment jumps.
- Use locale-aware decimal/thousands display, but always show currency/unit and instrument precision.
- Never use font size alone for hierarchy; pair with spacing, weight, and color role.
- Dynamic type: allow scaling to at least 200%; containers wrap and reflow, values do not truncate silently.

### 7.1.5 Spacing, grid, radii, elevation

- **Spacing scale:** 4, 8, 12, 16, 24, 32, 48, 64 (dp). Controls use multiples of 4; large sections use 24–48.
- **Phone grid:** 4 columns, 16dp margins, 16dp gutters; screen horizontal padding 16dp; card padding 16dp; section gap 24dp.
- **Tablet grid:** 12 columns, 24dp margins/gutters; pane padding 12–16dp; pane gap 8dp.
- **Minimum touch target:** 48×48dp, even if the visual icon is 24dp.
- **Radii:** 6dp compact controls/tags, 8dp buttons/inputs, 12dp cards/panels, 20dp top corners for bottom sheets, full pill for status chips/filter chips. Avoid mixing rounded and square styles within one component family.
- **Borders/elevation:** dark surfaces use a 1dp border (`border.subtle`) instead of heavy shadows. Distinct elevation levels come from canvas → surface → raised → overlay. A subtle shadow (0 8dp 24dp, 40% black) is allowed for dialogs/sheets. Never stack heavy border + heavy shadow.
- **Density:** table row compact 36dp, standard 44dp, comfortable 52dp; charts/workspace default standard; users can choose comfortable in Settings if implemented.

### 7.1.6 Iconography

- 24dp line icons, 1.75dp stroke, rounded caps/joins; filled variant for selected navigation.
- Use icons for recognition, always paired with text for critical actions/status. No icon-only destructive or trading actions.
- Custom icons needed: candlestick, regime (trend/range/transition/unknown), structure/BOS/CHoCH, liquidity sweep, FVG/OB, signal, virtual order/fill, replay, risk shield, data quality states, venue chips.
- Icon assets are versioned in the design system; no third-party icon font that cannot be bundled offline.

## 7.2 Design system components

Every component defines anatomy, variants, sizes, states, content rules, and accessibility behavior. State set: `default`, `pressed`, `focused`, `selected`, `disabled`, `loading`, `error` (where relevant). Hover is optional for tablet mouse/stylus.

| Component | Variants / anatomy | Behavior and rules | Accessibility |
|---|---|---|---|
| **Button** | Primary (mint fill/on-primary text), Secondary (surface + strong border), Ghost (text/primary), Destructive (danger outline/fill); sizes sm 36dp, md 48dp, lg 56dp; optional leading icon | One primary button per view/region. Disabled buttons require an inline reason nearby (for example "Requires fresh data"). Loading state preserves width and label, shows spinner + disables double submit; commands use idempotency. | Min 48dp target on phone; accessible label; focus ring 2dp; loading state announced with `aria-live`/TalkBack. |
| **Card** | Default, Interactive, Selected, Warning/Blocked, Metric, Evidence | 12dp radius, 1dp border, padding 16; optional header icon/action. Interactive card has one clear primary action; no nested tap targets that conflict. | Whole-card click has single focus target; internal buttons remain separately focusable; heading semantics. |
| **Table** | Compact/standard/comfortable; sticky header; numeric right-align; row selection; responsive card fallback | Use for signals, orders, trades, providers, risk; sortable headers; empty/loading/error states replace body but keep header. Horizontal scroll with frozen first column where needed. | Proper table semantics/row+column headers; sortable state announced; keyboard navigation; card fallback preserves labels. |
| **Tabs** | Primary section tabs, segmented filters, underline tabs | Keep 3–7 visible; overflow into scrollable tab strip with edge fade; state preserved in navigation; do not use for unrelated content hierarchy. | Selected state announced; tab list/panel roles; keyboard arrows; 48dp targets. |
| **Dialog** | Confirm, Destructive confirm, Review trade plan, Info | Max width 560dp; title + body + actions; focus trapped; Escape/back closes non-destructive; destructive action not default-focused. | Focus returns to trigger; labelled title/description; body scrolls; TalkBack modal behavior. |
| **Bottom sheet** | Standard (drag handle), Full-height, Action sheet | Phone: Market Watch, filters, order review, symbol detail. Not for long irreversible flows unless full-height with explicit close/back. | Handle has accessible label; sheet traps focus; swipe-to-dismiss disabled for confirmation sheets; back closes sheet first. |
| **Chart** | Price chart, indicator pane, equity/drawdown, heatmap, sparkline | Always titled, feed/timeframe/as-of labeled; loading/error/offline overlays; data table toggle; see D06. | Chart has text summary + table alternative; series distinguished by color + dash/marker; keyboard/time-step controls. |
| **Signal badge** | ENTER/WAIT/REJECT/NO_DECISION; status CANDIDATE/ACTIVE/TRIGGERED/EXPIRED/INVALIDATED/CANCELLED/COMPLETED; preliminary chip | Text + icon + color; never color-only. `PRELIMINARY` chip always adjacent to status; `AMENDED vN` chip for version >1. | Full text in accessible name, e.g. "Signal status: ACTIVE, confirmed, version 2". |
| **Risk indicator** | PASS/WARNING/BLOCKED/UNKNOWN chip + optional limit bar | PASS = check; WARNING = triangle; BLOCKED = octagon; UNKNOWN = question mark. Show reason via tap/hover; UNKNOWN never green. | Text + icon; value/limit readout; color-independent. |
| **Status indicator** | Dot + text for system health, feed, job, market session | Dot alone never sufficient; labels like "Open", "Closed", "Halted", "Feed OK". | Text included; pulsing animation disabled under reduced motion. |
| **Data freshness label** | "Fresh · 2s", "Delayed 15m", "Stale · 2m 40s", "Incomplete", "Unavailable", "Unknown" | Computed from server freshness metadata; tooltip/detail shows as-of UTC and display timezone, feed ID. No label if unknown → "Unknown". | Plain text; timestamp accessible; not color-only. |
| **Connection indicator** | Backend, market feed, broker, AI provider; states Connected / Reconnecting / Offline / Error / Read-only / Demo | Shown in header or provider screens; tapping opens details. Broker read-only/demo labels persistent. | Accessible state text; not a control unless explicitly a button. |
| **Order-state indicator** | CREATED, VALIDATING, APPROVED, PENDING, PARTIALLY_FILLED, FILLED, POSITION_OPEN, PARTIALLY_CLOSED, CLOSED, REJECTED, CANCELLED, EXPIRED, FAILED | Compact stepper/timeline; show venue chip and reason for terminal states. | Ordered list semantics; current step announced. |
| **Navigation** | Bottom navigation (phone, 5 items), navigation rail (tablet, 5 primary + overflow), top app bar, breadcrumb/context bar | Bottom: Dashboard, Workspace, Signals, Virtual, More. Rail adds direct Risk and Research when width allows. Selected item = filled icon + text + indicator; deep links preserve hierarchy. | Label + icon always; selected state; 48dp targets; predictive back supported. |
| **Search & filter** | Search field with recent suggestions; filter chips; filter sheet; sort menu; saved filters | Show active filter count; clear all; filters persist per screen; search debounced; no-results state explains active filters. | Labelled field; chips announce selected; clear button accessible; keyboard submit. |

### 7.2.1 Shared state patterns

- **Empty:** icon + plain cause + next best action. Distinguish "nothing exists yet" from "nothing matches filters."
- **Loading:** skeletons match final layout, carry section labels; never show `0`/`$0.00` as real data while loading.
- **Error:** inline card/panel with concise cause, correlation ID for support, Retry; unaffected panels stay usable.
- **Offline:** persistent top banner + section-level as-of labels + disabled cloud/broker/order actions with reason.
- **Warning:** amber inline/banner for stale, degraded, risk warning, strategy probation; actionable link to details. Critical blocks use danger.
- **Stale cache:** every cached value shows "Cached · as of HH:mm:ss TZ" (and date if not today); do not blur the boundary between live and cached.

## 7.3 Information architecture and navigation

### 7.3.1 Product information architecture

```mermaid
flowchart TB
    APP["FOT Android App"]
    APP --> HOME["Dashboard"]
    APP --> WS["Full Trading Workspace"]
    APP --> SIG["Signal Center"]
    APP --> VIRT["Virtual Trading"]
    APP --> MORE["More"]

    HOME --> HOME_S["Summary cards, attention queue, watchlist preview"]
    WS --> WS_HEAD["Global Header"]
    WS --> WS_WATCH["Market Watch"]
    WS --> WS_CHART["Institutional Chart"]
    WS --> WS_INTEL["Intelligence Panel"]
    WS --> WS_PLAN["Signal & Trade Planning"]
    WS --> WS_BOTTOM["Bottom Workspace<br/>signals · orders · positions · history · performance · risk · events · audit"]

    SIG --> SIG_LIST["Signal Center"]
    SIG --> SIG_DETAIL["Signal Detail"]
    SIG_LIST --> SIG_DETAIL
    SIG_DETAIL --> REPLAY["Decision Replay"]
    SIG_DETAIL --> STRAT_DETAIL["Strategy Detail"]
    SIG_DETAIL --> AI_CENTER["AI Intelligence Center"]

    VIRT --> V_LIST["Virtual Trading Overview"]
    VIRT --> V_ORDER["Virtual Order Detail"]
    VIRT --> V_POS["Virtual Position Management"]
    VIRT --> V_HIST["Trade History"]
    V_HIST --> V_REVIEW["Trade Review"]
    VIRT --> V_PERF["Performance Analytics"]

    MORE --> STRAT["Strategy Intelligence"]
    STRAT --> STRAT_DETAIL
    STRAT --> BT["Backtesting Workspace"]
    MORE --> RESEARCH["Quant Research"]
    RESEARCH --> BT
    MORE --> RISK["Risk Dashboard"]
    MORE --> BROKER["Broker Connections"]
    MORE --> AIP["AI Provider Management"]
    MORE --> DATAP["Data Provider Management"]
    MORE --> LEARN["Learning & Memory Center"]
    MORE --> ALERTS["Notifications & Alerts"]
    MORE --> SETTINGS["Settings"]
    MORE --> BACKUP["Data Backup & Audit Center"]
    MORE --> REPLAY
```

### 7.3.2 Navigation map

```mermaid
flowchart LR
    subgraph Phone["Phone — bottom navigation"]
        H["Dashboard"] --- W["Workspace"] --- S["Signals"] --- V["Virtual"] --- M["More"]
    end
    subgraph Tablet["Tablet / foldable — navigation rail"]
        RH["Dashboard"] --- RW["Workspace"] --- RS["Signals"] --- RV["Virtual"] --- RR["Risk"] --- RQ["Research"] --- RM["More"]
    end
    H --> SD["Signal Detail"]
    H --> WD["Workspace (instrument preselected)"]
    W --> WD
    W --> MW["Market Watch (sheet/pane)"]
    S --> SD
    SD --> DR["Decision Replay"]
    SD --> PLAN["Review Trade Plan"]
    PLAN --> VR["Human Review dialog/sheet"]
    VR --> VO["Virtual Order Detail"]
    VO --> VP["Virtual Position Management"]
    VP --> TH["Trade History / Trade Review"]
    V --> VL["Virtual Trading"]
    VL --> VO
    VL --> VP
    VL --> TH
    VL --> PA["Performance Analytics"]
    M --> MR["Research / Backtesting"]
    M --> ST["Strategy Intelligence / Detail"]
    M --> RISK["Risk Dashboard"]
    M --> CONN["Broker Connections"]
    M --> PROV["AI + Data Provider Management"]
    M --> MEM["Learning & Memory"]
    M --> NOTIF["Notifications & Alerts"]
    M --> SET["Settings"]
    M --> AUD["Backup & Audit Center"]
```

### 7.3.3 Navigation rules

1. **Five primary destinations** on phone: Dashboard, Workspace, Signals, Virtual, More. On tablet the rail keeps the same order and adds Risk and Research (or exposes them at the top of More on narrow widths). "More" contains the remaining screens.
2. **Context is never lost:** switching tabs preserves instrument, timeframe, feed, chart viewport, and filters per screen. Deep links open the correct stack with a back path.
3. **Notifications/deep links** go to Signal Detail, Position Management, Risk Dashboard, or Provider screen; the destination handles missing/expired objects gracefully.
4. **No dead ends:** every empty/error/offline state offers a next action (retry, choose instrument, connect provider, go offline library).
5. **No live-trading paths:** no navigation item opens a live order ticket. "Broker Connections" contains only read-only/demo configuration; "Virtual" is clearly FOT Virtual.

## 7.4 Workspace layout: phone vs larger screen

### 7.4.1 Canonical lifetime chain in the workspace

`Market Analysis → AI Intelligence → Strategy Selection → Trade Planning → Risk Validation → Human Review → Virtual Order → Position Management → Trade Review → Learning`

The upper workspace (header + chart + intelligence/plan) supports the first six steps. The bottom workspace and dedicated screens support order/position/review/learning. The user can move between Analysis, Plan, and Workspace tabs without losing the current instrument context.

### 7.4.2 Tablet / expanded layout (reference 1280 × 800 dp, landscape)

| Region | Position and size | Content | Collapse/resize behavior |
|---|---|---|---|
| Navigation rail | Left edge, 72dp wide (88dp with labels at ≥1440dp) | 5 primary icons + Risk/Research if room; "More" at bottom | Fixed; can compact; never hidden without alternative nav |
| Global Header | Top, 56dp tall, full remaining width | Instrument + asset class, timeframe, feed, connection, freshness, workspace controls (layout, replay, settings, overflow) | Sticky; feed/freshness always visible |
| Market Watch | Left pane, 236dp wide, below header to bottom panel | Watchlists, search, price/change/spread, session status, alerts | Collapsible to 48dp icon rail; bottom-sheet equivalent on smaller widths |
| Main Chart | Center, flexible width, minimum 520dp; top area height ~56% | Institutional chart, toolbar, indicators, overlays, drawings, signal/order layers; optional expanded full-screen | Expand/collapse to hide panels; split into 2/4 panes if width ≥1200dp |
| Intelligence / Plan panel | Right pane, 360dp wide | Segmented tabs: **Intelligence**, **Plan**, **Details**. Intelligence = regime, hypotheses, evidence/contradictions, critic, agents. Plan = signal summary, entry/SL/TP, size, risk, costs, status, preview, Review CTA. | Collapsible to 48dp; opens as side sheet at medium widths |
| Bottom Workspace | Bottom of chart+right area, 240dp tall, full width excluding rail/watch? (below chart and right panel) | Tabs: Signals, Orders, Positions, History, Performance, Risk, Events, Audit | Collapsible to 44dp tab strip; drag handle to resize up to 50% height |
| Sticky action | Inside Plan panel footer (not overlay over chart) | `Review trade plan` (primary), disabled with reason; venue label | Always visible when ACTIVE signal + draft plan exists |

**Spacing:** 8dp pane gap; 12dp internal pane padding; 1dp borders. At 1280dp the minimum chart width must remain ≥ 520dp; if space is insufficient, the right panel becomes an overlay sheet before the chart shrinks below minimum.

### 7.4.3 Medium layout (600–1023dp, foldable/tablet portrait)

- Navigation rail 72dp.
- Global header 56dp with instrument/timeframe/feed/freshness.
- Main chart fills remaining width, top ~55% of content.
- A single tabbed panel below the chart (Intelligence / Plan / Workspace) or a 340dp side panel when width ≥ 900dp; Market Watch and layer manager open as side/bottom sheets.
- No 4-pane chart; at most 2 panes when width permits.
- All actions remain reachable by thumb or pointer; no hidden hover-only controls.

### 7.4.4 Phone layout (reference 360–430dp wide, 800–960dp tall)

| Order | Region | Size/behavior |
|---|---|---|
| 1 | Status bar/safe area | System status; edge-to-edge content with scrim |
| 2 | Global Header, row 1 | 48dp: back/More, instrument symbol + asset-class chip, overflow; feed badge visible |
| 3 | Global Header, row 2 | 36dp: timeframe selector, feed/freshness chip, connection status, chart/layout control |
| 4 | Chart | 38–44% of usable height (min 220dp, max 360dp); full-width; pinch/pan; feed/stale watermark; expand button for landscape/full-screen |
| 5 | Context tabs | 44dp: **Intelligence**, **Plan**, **Workspace** (badge on Plan if draft/blocked; no badge for hidden content) |
| 6 | Panel content | Scrollable; each tab has a clear title and top summary; content heights vary |
| 7 | Sticky action bar (conditional) | 64dp above bottom nav: status + primary action (`Review trade plan`, `View position`, `Revalidate`); hidden when no relevant action; disabled action shows reason in panel |
| 8 | Bottom navigation | 64dp + system inset: Dashboard, Workspace, Signals, Virtual, More (5 items, icon + label) |

**Phone specifics**

- **Intelligence tab:** regime summary card → hypothesis switcher (horizontal chips/cards with no-trade always present) → evidence/contradictions → critic → agent runs accordion.
- **Plan tab:** direction/status header → entry/SL/TP rows with R labels → position size/risk card → costs card → data-quality card → `Review trade plan`. Published signal levels are read-only; draft plan edits use bottom-sheet numeric inputs.
- **Workspace tab:** sub-tabs or sections for Signals, Orders, Positions, History, Performance, Risk, Events, Audit; most users land on Signals/Positions; "View all" opens dedicated screens.
- **Market Watch:** full-height bottom sheet (85% height) with drag handle, search, watchlist tabs, instrument rows; selecting an instrument replaces current workspace instrument after optional save-state.
- **Chart tools:** indicator/drawing controls in a bottom sheet or horizontal toolbar; do not cover more than 30% of chart for long.
- **Human review:** full-height bottom sheet/dialog showing signal version, plan hash/version, risk outcome, costs, freshness, venue `FOT_VIRTUAL` (or `BROKER_DEMO` if later approved), and explicit Confirm/Cancel. Confirm requires fresh risk check; if stale, button disabled with reason.
- **Landscape (height < 480dp):** chart-first full-screen with overlay controls; bottom navigation becomes compact rail/overlay; review flows use full-screen dialog. Do not force orientation lock.

### 7.4.5 Region specifications (both layouts)

| Region | Required content | States and rules |
|---|---|---|
| **Global Header** | Instrument, asset class, timeframe, data feed, connection state, data freshness, workspace controls | Always visible in Workspace. If feed is stale/unavailable, chip changes state + text. Controls: switch instrument, layouts, layer manager, replay, settings/overflow. |
| **Market Watch** | Watchlists, search, price, change, spread (if available), market status, alerts | Empty/loading/error/offline states; cached quotes labeled; market status text; no fabricated price. |
| **Main Chart** | Institutional chart, drawings, indicators, signal overlays, virtual orders, historical events | See D06; no silent feed mixing; layer manager; stale watermark; table alternative. |
| **Intelligence Panel** | Regime, AI analysis, strategy selection, bullish/bearish scenarios, supporting/contradictory evidence, invalidation, confidence components | Separates heuristic/calibrated/AI/unavailable; shows agent/model/version and data-quality context; WAIT/NO_DECISION reasoning always visible. |
| **Signal & Trade Planning Panel** | Direction, entry, SL, TP, position sizing, risk, estimated costs, signal status, virtual order preview | Only ACTIVE signal + PASS risk + fresh data enables review/order. BLOCKED/UNKNOWN shows veto card with no bypass. Partial/ambiguous fill assumptions shown. |
| **Bottom Workspace** | Signals, virtual orders, virtual positions, history, performance, risk, events, audit tabs | Each tab has empty/loading/error/offline states; selecting a row opens detail; counts exclude non-actionable signals from "actionable". |
| **Human Review gate** | Exact plan version, signal version, risk outcome/policy version, costs, fill assumptions, venue label, data freshness, confirm/cancel | No auto-submit; double tap protected by idempotency + disabled loading state; after confirmation, show order ID and state. |

### 7.4.6 Signal-to-virtual-trade UX flow (14 steps)

1. **Market Observation:** user opens instrument; header shows feed/timeframe/freshness; chart + Market Watch.
2. **Market Intelligence:** regime, structure, volatility, session, key levels appear with method/version labels.
3. **Setup Discovery:** candidate setups highlighted in chart/Intelligence with rule IDs.
4. **Scenario Analysis:** hypothesis cards compare bull/bear/range/breakout/false-breakout/no-trade; evidence and missing evidence visible.
5. **Strategy Selection:** eligible/rejected strategies with reasons, regime fit, health, conflicts.
6. **Signal Validation:** CANDIDATE → VALIDATING; critic and risk checks shown; no premature notification.
7. **Risk Assessment:** PASS/WARNING/BLOCKED/UNKNOWN card; binding reasons; no bypass.
8. **Signal Publication:** ACTIVE version appears at original chart location and in Signal Center; original version immutable.
9. **Virtual Order Creation:** user opens Plan, edits/confirms levels; taps Review; Human Review sheet; submits idempotent command.
10. **Virtual Execution Simulation:** order timeline shows model, price source, fills/partials/costs; `FOT_VIRTUAL`.
11. **Position Management:** position screen shows risk/exposure, bracket actions, event log; confirms before changes.
12. **Virtual Trade Closure:** SL/TP/manual close; trade record created with costs and linked decision/signal.
13. **Trade Review:** process vs outcome review, ambiguity flags, adherence, lessons.
14. **Learning and Strategy Evaluation:** Learning Center shows candidate memories/drift/calibration; proposals only; production changes need validation/approval.

## 7.5 Screen specifications (25 required screens)

> Full specification for each screen is below. The same register is in `registers/screens.csv` and `registers/screens.md`.

### SCR-01 — Main Dashboard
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

### SCR-02 — Full Trading Workspace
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

### SCR-03 — Institutional Chart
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

### SCR-04 — Market Watch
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

### SCR-05 — Signal Center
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

### SCR-06 — Signal Detail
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

### SCR-07 — AI Intelligence Center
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

### SCR-08 — Strategy Intelligence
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

### SCR-09 — Strategy Detail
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

### SCR-10 — Quant Research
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

### SCR-11 — Backtesting Workspace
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

### SCR-12 — Virtual Trading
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

### SCR-13 — Virtual Order Detail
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

### SCR-14 — Virtual Position Management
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

### SCR-15 — Trade History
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

### SCR-16 — Performance Analytics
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

### SCR-17 — Risk Dashboard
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

### SCR-18 — Broker Connections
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

### SCR-19 — AI Provider Management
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

### SCR-20 — Data Provider Management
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

### SCR-21 — Learning and Memory Center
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

### SCR-22 — Decision Replay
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

### SCR-23 — Notifications and Alerts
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

### SCR-24 — Settings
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

### SCR-25 — Data Backup and Audit Center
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


## 7.6 Component, content, and accessibility rules

### 7.6.1 Content rules

- **No false certainty:** "AI visual note — unverified", "Setup quality (heuristic)", "No calibrated probability estimate is available", "Simulated result — not broker execution", "BROKER DEMO — separate from FOT Virtual", "BROKER READ-ONLY — no order capability".
- **Explain blocks with next steps:** risk block shows which rule failed and what input would change it (for example "Wait for fresh data" or "Reduce size to X"); never suggest disabling risk.
- **Quote significant numbers with units and time:** price precision from instrument; timestamps show timezone; P&L shows currency; R multiple labeled.
- **No dark patterns:** confirmations are clear, not pre-checked; destructive actions require explicit labels; notifications permission is requested in context with explanation.
- **No fake live feel:** any cached/stale data carries as-of text; skeleton placeholders do not display numeric zeroes.

### 7.6.2 Accessibility requirements (WCAG 2.2 AA-aligned, Android)

| Area | Requirement |
|---|---|
| Color/contrast | Text contrast ≥ 4.5:1 (large/bold ≥ 3:1); critical UI boundaries ≥ 3:1; non-color cues for all statuses/directions |
| Touch | ≥ 48×48dp targets; spacing ≥ 8dp between adjacent targets; enlarged hit areas for chart handles |
| Screen reader | TalkBack labels for all controls; headings/sections; live announcements for async states (order filled, risk blocked, sync done); charts have text summary + data table |
| Type | System font scale up to 200%; no clipped essential labels; avoid fixed-height text containers |
| Focus | Visible 2dp focus ring; logical focus order; dialogs trap/restore focus; keyboard/switch navigation for core workflows |
| Motion | Respect reduce-motion; no flashing; replay/animation can be stepped; loading uses text + progress, not spinner alone |
| Forms | Persistent labels, inline error text, unit hints, input masks that don't block paste; numeric steppers have direct input |
| Charts | Table alternative, layer text descriptions, non-color series markers; font scaling independent of chart zoom |
| Haptics/audio | Optional, never sole feedback; do not vibrate for critical errors without visual/text equivalent |

### 7.6.3 Copy deck (core strings)

| Context | Approved copy |
|---|---|
| App boundary | "FOT provides market intelligence and simulated trading. It does not place real-money orders." |
| Virtual venue | "FOT Virtual — simulated orders and fills. Not broker execution." |
| Broker demo | "Broker Demo — orders go to the broker's demo sandbox. Results are not FOT Virtual or live trading." |
| Broker read-only | "Read-only broker view. No order submission is available." |
| Risk blocked | "Blocked by Risk Engine: <rule>. No signal can be published or order created." |
| Risk unknown | "Risk is UNKNOWN because <missing input>. UNKNOWN is not a pass." |
| Stale data | "Data is stale: last update <age> ago (<time> <timezone>). New entries and orders are disabled." |
| Offline | "You are offline. Stored charts and drawings are available. Live data, AI, and broker features are unavailable." |
| AI unavailable | "AI analysis is unavailable right now. No substitute answer was generated. Deterministic analysis is <available/unavailable>." |
| No probability | "No calibrated probability estimate is available for this setup." |
| Ambiguous fill | "Intrabar order is unknown from OHLCV. The conservative rule closed at stop before target. Tick data is required for an exact sequence." |
| Order queued offline | "Order queued offline. It will be revalidated against fresh data and risk before simulation; it may be rejected." |
| Signal expired | "This signal expired at <time>. It cannot be used for a new virtual order." |
| Signal invalidated | "This signal was invalidated at <time> because <condition>. The original version remains available." |
| Replay | "Replay shows what FOT knew at <time>. Later outcomes are shown separately and were not used in the decision." |

## 7.7 Visual mockups and artifacts

### 7.7.1 Delivered design artifact

A design artifact titled **FOT — UI System and Workspace Mockups** accompanies this blueprint (artifact link `/#artifact=01a27c1a-f69e-7401-9e66-d3a5c83b3a44`). At P1 closure it contains **9 editable boards**:

1. **Visual identity — The Accountable Terminal** — brand, logo direction, tokens, typography.
2. **Design system — components & states** — buttons, risk/signal badges, freshness/venue labels, signal card, order timeline, screen states, table pattern.
3. **Phone — SCR-01 Main Dashboard**
4. **Tablet workspace — SCR-02 Full Trading Workspace** — rail, header, Market Watch, chart with signal overlay, Intelligence/Plan panel, bottom workspace.
5. **Phone workspace — SCR-02 Full Trading Workspace (Plan tab)** — phone header, chart, Plan tab, human review gate, sticky action bar, bottom navigation.
6. **Phone — SCR-06 Signal Detail** — evidence, critic, confidence components, invalidation, immutable version history.
7. **Phone — SCR-07 AI Intelligence Center** — agent run, routing/budget, critic, confidence, data gaps.
8. **Tablet — SCR-17 Risk Dashboard** — limits table, vetoes, exposure, correlation watch, risk events.
9. **Tablet — SCR-22 Decision Replay** — step timeline, cutoff chart with as-of barrier, sealed snapshot, hypotheses, separate outcome.

All sample instruments, prices, signals, and performance values are **illustrative sample data**, not live data or FOT results. Mockups are visual design targets, not an implemented app. The remaining 19 screens are specified in §7.5 with layout and state contracts but are **not yet drawn as artboards**; their visual mockups/wireframes are Phase 2 work that must reuse this design system.

### 7.7.2 Fidelity and limits

- Mockups are static design definitions built with the design tool. They do not prove runtime behaviour, performance, accessibility compliance, or device rendering. No board could be rendered to an image during P1 because no artifact-view tab was available; layout was checked through the design tool's structural checks (two tap-target findings on the tablet workspace header were fixed; no further check results were returned).
- The 25 screen specifications in §7.5 and the screen register (`registers/screens.json`) are the implementation contract for IDs, states, and navigation. The 9 boards include 7 screen boards covering 6 unique screens (SCR-02 has phone and tablet boards); they reuse the same tokens and are not a complete set of 25 screen mockups.
- Phone/tablet comparison delivered: Dashboard (phone), Full Trading Workspace (phone vs tablet), Signal Detail (phone), AI Intelligence Center (phone), plus tablet-only Risk Dashboard and Decision Replay. Other screens have specifications only.
- Phase 2 must run the renderer spike, implement tokens/components, produce artboards for the remaining screens (including SCR-03 Institutional Chart, SCR-04 Market Watch, SCR-05 Signal Center, SCR-08/09 Strategy screens, SCR-10/11 Quant/Backtesting, SCR-12–16 Virtual/History/Performance, SCR-18–21 Connections/Providers/Learning, SCR-23–25 Alerts/Settings/Backup), render them on reference phone/tablet devices, and test accessibility and dynamic type. These are not verified by P1 mockups.

### 7.7.3 Diagrams included in this blueprint

| Diagram | File |
|---|---|
| System context | `diagrams/00_system_context.mmd` |
| Product information architecture | `diagrams/01_product_ia.mmd` |
| Navigation map | `diagrams/02_navigation_map.mmd` |
| Main workspace layout (larger screens + phone note) | `diagrams/03_workspace_layout.mmd` |
| Phone and tablet/foldable layout comparison | `diagrams/04_phone_tablet_layouts.mmd` |
| AI agent interaction | `diagrams/05_ai_agent_interaction.mmd` |
| Data flow | `diagrams/06_data_flow.mmd` |
| Signal lifecycle | `diagrams/07_signal_lifecycle.mmd` |
| Virtual order state machine | `diagrams/08_virtual_order_state_machine.mmd` |
| Broker integration architecture | `diagrams/09_broker_architecture.mmd` |
| Risk authorization | `diagrams/10_risk_authorization.mmd` |
| Strategy evolution | `diagrams/11_strategy_evolution.mmd` |
| Historical decision replay | `diagrams/12_decision_replay.mmd` |
| Entity relationship (simplified) | `diagrams/13_erd.mmd` |

Mermaid diagrams are architecture/flow artifacts. They were syntax-reviewed but not rendered with Mermaid CLI in P1. They are not a substitute for UI mockups; both are provided. Screen IDs in diagrams and artboards follow `registers/screens.json`.

## 7.8 P1 acceptance criteria for D07

- Visual identity, tokens, logo/icon direction, typography, spacing/grid, iconography, component states, chart colors, semantic bull/bear language, risk warnings, data-quality indicators, and accessibility are defined.
- All 25 required screens have purpose, layout, components, navigation, empty/loading/error/offline/warning states, and accessibility behavior (appendix + §7.5).
- Six workspace regions are defined with phone and larger-screen layouts.
- IA and navigation diagrams exist; no live-trading path exists.
- Design system components from prompt §9.3 are all specified.
- Actual visual mockups (not only Mermaid) exist as design artboards; limitations are stated.
- All required diagrams are listed/included.
- Screen states and copy reinforce no-live-execution, virtual/demo separation, and honest uncertainty.

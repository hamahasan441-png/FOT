# 08 — Master Roadmap (Dependency-Aware)

This roadmap turns the audit (`01`–`03`) and the target designs (`05`–`07`) into 39 work packages in 8 tracks. Each package has one prompt in `prompts/` written to the standard in `09`. Nothing here is authorized for implementation until the owner approves this roadmap and answers the blocking decisions in `11`.

## 1. Principles

1. **Measure before changing.** Visual-regression and performance baselines (G01, G02) come before any UI refactor, so every later change shows up as a reviewed diff.
2. **Consolidate before extending.** Duplicated engines, tokens and screens are merged (R01, D01, N03) before new capability is built on top.
3. **Backend tracks run in parallel with UI tracks.** Historical data (H) and research validity (R) do not depend on the design system, so they start immediately.
4. **No package deletes a working capability.** Legacy routes become aliases; legacy types become deprecated adapters; retirement happens only after the replacement passes certification.
5. **Every package ends with an evidence report** (`09 §5`) and leaves CI green.

## 2. Tracks and packages

Legend: **Deps** = packages that must be merged first. **Gate** = owner decision required (`11`). **Size**: S ≈ 1–3 days, M ≈ 1–2 weeks, L ≈ 2–4 weeks for one experienced engineer with an AI coding agent. Sizes are planning estimates, not commitments.

### Track G — Governance and QA infrastructure

| ID | Package | Deps | Gate | Size |
|---|---|---|---|---|
| G01 | (**Retired 2026-12-20, V5-DEC-08**: the owner had the screenshot tests and baselines removed.) Visual regression gate: Roborazzi *verify* in CI with committed baselines; device-matrix qualifiers (360, 412, landscape, 673 foldable, 840, 1280, 1920 windows; 1.0/1.3/2.0 font scale) | — | — | M |
| G02 | Performance harness: `:benchmark` Macrobenchmark module, JankStats in debug, baseline-profile generator, chart frame-time and memory probes; emulator results labelled non-acceptance | — | V5-DEC-05 for device runs | M |
| G03 | Static enforcement: lint on all modules; design-token guard (no new literal `.sp`, `Color(0x`, `screenWidthDp` in `feature/*`) with a shrinking allowlist baseline; CI triggers for all branches | D01 | — | S |

### Track D — Design system

| ID | Package | Deps | Gate | Size |
|---|---|---|---|---|
| D01 | Unified token model `FotTokens` (colour roles, type scale, spacing, radii, elevation, motion, breakpoints) behind `CompositionLocal`; both legacy token sets become deprecated aliases with **no visual change** | G01 | — | M |
| D02 | Identity and typography migration: Obsidian/Graphite/Gold palette everywhere, bundled fonts, minimum text sizes; replace literal sizes in `feature/autonomous` and `feature/workspace` | D01, G01 | V5-DEC-01, V5-DEC-04 | L |
| D03 | Component library consolidation: promote Institutional/Quant private components; add data table, metric tile, split pane, dialog/sheet, confirmation dialog, tooltip, toast, skeleton, provenance badge, status bar; state matrix for each | D01 | — | L |
| D04 | Presentation and formatting layer: enum → display label, price by tick size, quantities, percentages, durations, timestamps with exchange/session timezone, provenance phrases, raw-diagnostics disclosure | D01 | — | M |
| D05 | Adaptive layout foundation: window size classes (Compact, Medium, Expanded, Large, Extra-large) from window metrics; canonical pane layouts; app-wide Reduce Motion plumbing | D01 | D13-13 (informs defaults only) | M |

### Track N — Navigation and information architecture

| ID | Package | Deps | Gate | Size |
|---|---|---|---|---|
| N01 | Destination registry: one typed catalog of all 30 target workspaces plus legacy aliases, groups, routes and deep links; route tests | G01 | V5-DEC-02 | M |
| N02 | App shell: global top bar, grouped rail / bottom bar, single provenance-and-risk status system, global status bar, notification entry point | N01, D03, D04, D05 | V5-DEC-02 | L |
| N03 | Unified Terminal: shell B and shell D merged into one chart-first terminal with workspaces; Quant OS chip shell dissolved into shell groups; Market Watch becomes the terminal watchlist | N02, C01 | V5-DEC-03 | L |
| N04 | Command palette, global search and keyboard shortcuts | N01, D03 | — | M |
| N05 | Workspace persistence: saved layouts, last-workspace restoration, per-workspace panel state; one schema-versioned layout store replacing the scattered files | N03 | D13-18 (retention) | M |

### Track C — Chart instrument quality

| ID | Package | Deps | Gate | Size |
|---|---|---|---|---|
| C01 | Renderer correctness and efficiency: real time axis (session/timezone aware), tick-size prices, label collision and priority layout, axis gutters separate from toolbars, cached paints and text layout, `drawWithCache` static layers, one chart palette | D01, D04, G01, G02 | D13-05 (record de facto choice) | L |
| C02 | Order-flow visual semantics: footprint, bid/ask, delta and CVD panes, profile, HVN/LVN, Dual HVN A/B distinction, big trades, liquidity, structure, sessions; legends and data-quality rendering states | C01 | — | L |
| C03 | Research and trading overlays: research annotations linked to Run Cards, strategy entries/exits/stops/targets, risk and position overlays, higher-timeframe overlays, level-of-detail aggregation for multi-year datasets | C01, H02 | — | L |

### Track H — Historical data foundation

| ID | Package | Deps | Gate | Size |
|---|---|---|---|---|
| H01 | Historical Dataset Catalog: manifest model, local import of user-provided files (CSV; Parquet optional) into the canonical `core/p23` contract, quality report, mandatory licence/provenance fields; adapters from `core/marketdata` types | — | D13-04 for any *network* source (file import is not blocked) | L |
| H02 | Point-in-time historical access for every research engine (Backtest Lab, WFO, Institutional research, Replay); dataset fingerprint carried into Run Cards and experiments | H01, R01 | — | M |
| H03 | Tick/trade-level historical replay into footprint, big-trade, profile and liquidity engines, with per-dataset capability flags (aggressor side, book depth, volume semantics) | H02 | D13-04 | L |

### Track R — Research validity and learning engine

| ID | Package | Deps | Gate | Size |
|---|---|---|---|---|
| R01 | Consolidate duplicate research engines: one Monte Carlo, one walk-forward, one hypothesis model, one cost model; legacy `core/strategy` walk-forward and backtest deprecated behind adapters; parity tests | — | — | M |
| R02 | Statistical validation suite: purged and embargoed splits, CSCV/PBO, deflated Sharpe with a trial registry, stationary block bootstrap, cost/slippage stress sweep, tail metrics (CVaR, skew, kurtosis, Ulcer), walk-forward consistency metrics | R01 | V5-DEC-06 (thresholds) | L |
| R03 | Knowledge Ledger: seven-tier claim model, transition rules, evidence requirements, migration of research-memory categories; experiment ↔ Run Card relationship defined | R01 | D13-18 | M |
| R04 | Research Protocol Orchestrator: the 15-step loop as one auditable run over a selected dataset, producing a Research Dossier; extends the V4 research loop rather than adding a new one | R02, R03, H02 | — | L |
| R05 | Regime engine consolidation: one versioned classifier interface, both vocabularies mapped, transition matrix, transition-conditioned evaluation, minimum-sample rules | R01, H02 | — | M |
| R06 | Historical ↔ live Knowledge Applicability interface: context fingerprint, similarity, out-of-distribution flag, live observations recorded without upgrading claims | R03, R05 | — | M |
| R07 | Adaptive strategy intelligence: degradation monitor (paper-forward vs OOS baseline), parameter-stability surface, recommendation → candidate pipeline through all gates, optimizer-allowlist governance | R02, R04, R06 | V5-DEC-07 | L |

### Track W — Workspaces (UI on the new foundations)

| ID | Package | Deps | Gate | Size |
|---|---|---|---|---|
| W01 | Quantitative Research Center hub + Historical Intelligence Center (dataset catalog, knowledge ledger, pattern study browser) | N02, D03, H01, R03 | — | L |
| W02 | Backtesting Laboratory + Walk-Forward Research Workspace + Monte Carlo Analysis (fold charts, equity fan, distribution plots, statistical verdicts) | N02, D03, C01, R02, H02 | — | L |
| W03 | Strategy group: Builder, Optimizer, Comparison, Evolution and Versions, Templates (Template Studio + Chart Templates merged) | N02, D03, R02, R07 | — | L |
| W04 | Research and Experiment History (experiments, Run Cards, memory, learning, lineage) + Performance Analytics on real metrics | N02, D03, R03 | — | M |
| W05 | AI Command Center + Specialist Agent Control Center + Signals: structured decision cards and timelines replacing key–value dumps | N02, D03, D04 | — | L |
| W06 | Decision Replay unified (terminal replay, Institutional replay, V4 trace) | N03, C03 | — | M |
| W07 | Paper Trading Terminal + Portfolio Intelligence + Risk Management Center on the real paper engine and Risk Engine | N02, D03, D04 | D13-19, D13-20 (unchanged defaults) | L |
| W08 | System group: Data Providers, Integrations, System Health and Integrity, Notification and Event Center (with an app event stream), Settings unified | N02, D03 | D13-12 | L |
| W09 | Main Dashboard on real aggregates | W04, W05, W07 | — | M |

### Track Q — Certification

| ID | Package | Deps | Gate | Size |
|---|---|---|---|---|
| Q01 | Accessibility certification: TalkBack walk-through on device, touch targets, contrast, 200% font scale, keyboard navigation | all W | V5-DEC-05 | M |
| Q02 | Device and performance certification on physical reference devices (frame time, memory, CPU, large dataset, low-resource device) | G02, C03, all W | V5-DEC-05 | M |
| Q03 | Release readiness: R8/minify, signing configuration, shipped baseline profile, SBOM/OSV refresh | Q02 | owner signing keys | M |
| Q04 | Screen certification records for all 30 workspaces; legacy fixture screens and aliases retired | Q01, Q02 | V5-DEC-03 | M |

## 3. Dependency graph

```mermaid
flowchart LR
  subgraph G[Governance]
    G01[G01 Visual gate]
    G02[G02 Perf harness]
    G03[G03 Static guards]
  end
  subgraph D[Design system]
    D01[D01 Tokens]
    D02[D02 Identity+type]
    D03[D03 Components]
    D04[D04 Formatting]
    D05[D05 Adaptive layout]
  end
  subgraph N[Navigation]
    N01[N01 Registry]
    N02[N02 App shell]
    N03[N03 Unified terminal]
    N04[N04 Command palette]
    N05[N05 Layout persistence]
  end
  subgraph C[Charts]
    C01[C01 Renderer]
    C02[C02 Order-flow visuals]
    C03[C03 Overlays + LOD]
  end
  subgraph H[Historical data]
    H01[H01 Dataset catalog]
    H02[H02 PIT access]
    H03[H03 Tick replay]
  end
  subgraph R[Research]
    R01[R01 Consolidate]
    R02[R02 Statistics]
    R03[R03 Knowledge ledger]
    R04[R04 Protocol]
    R05[R05 Regimes]
    R06[R06 Applicability]
    R07[R07 Adaptive strategy]
  end
  subgraph W[Workspaces]
    W01[W01 Research + Historical]
    W02[W02 Backtest/WFO/MC]
    W03[W03 Strategy]
    W04[W04 History + Perf]
    W05[W05 AI Command]
    W06[W06 Replay]
    W07[W07 Paper/Portfolio/Risk]
    W08[W08 System]
    W09[W09 Dashboard]
  end
  subgraph Q[Certification]
    Q01[Q01 A11y]
    Q02[Q02 Device perf]
    Q03[Q03 Release]
    Q04[Q04 Screen certs]
  end
  G01 --> D01 --> D02
  G01 --> D02
  D01 --> D03 & D04 & D05 & G03
  G01 --> N01
  N01 --> N02
  D03 & D04 & D05 --> N02
  N02 --> N03
  C01 --> N03
  N03 --> N05
  N01 & D03 --> N04
  D01 & D04 & G01 & G02 --> C01
  C01 --> C02
  C01 & H02 --> C03
  H01 & R01 --> H02 --> H03
  R01 --> R02 & R03 & R05
  H02 --> R04 & R05
  R02 & R03 --> R04
  R03 & R05 --> R06
  R02 & R04 & R06 --> R07
  N02 --> W01 & W02 & W03 & W04 & W05 & W07 & W08
  D03 --> W01 & W02 & W03 & W04 & W05 & W07 & W08
  H01 & R03 --> W01
  C01 & R02 & H02 --> W02
  R07 --> W03
  R03 --> W04
  D04 --> W05 & W07
  N03 & C03 --> W06
  W04 & W05 & W07 --> W09
  W01 & W02 & W03 & W04 & W05 & W06 & W07 & W08 & W09 --> Q01 & Q02
  G02 & C03 --> Q02
  Q02 --> Q03
  Q01 & Q02 --> Q04
```

## 4. Waves and exit gates

Waves group packages that can run concurrently. A wave closes only when its exit gate passes.

| Wave | Packages | Exit gate (all must hold) |
|---|---|---|
| **0 — Baselines** | G01, G02, R01, H01 | Visual baselines committed and CI fails on an intentional 1-px change (proof run recorded). Benchmark module builds and produces a JVM/emulator run labelled non-acceptance. Duplicate MC/WFO/hypothesis/cost types consolidated with parity tests green. A user-provided CSV imports into a catalog entry with a manifest and quality report. All guard scans PASS. |
| **1 — Foundations** | D01, D04, D05, G03, R02, R03, H02 | `FotTokens` in place with zero screenshot diffs. Formatting layer used by at least the chart axis. Window classes drive layout in one shell. Token guard active with an allowlist. PBO, DSR, purged splits, block bootstrap and cost stress available with known-answer tests. Knowledge ledger migrates existing memory without loss (count parity). Every research engine accepts a catalog dataset. |
| **2 — Identity and instrument** | D02, D03, C01, R05, N01 | One palette and one font set across every shell (screenshot diffs reviewed and approved). Shared components replace private helpers. Time axis shows real timestamps; no label overprint in the baseline set. One regime classifier. Destination registry covers all 30 workspaces plus aliases. |
| **3 — Shell and protocol** | N02, N04, C02, H03, R04, R06 | One primary navigation and one provenance status system on every route. Command palette reaches every destination. Research Dossier produced end to end on an imported dataset. Applicability query returns findings with OOD flags. |
| **4 — Workspaces** | N03, N05, W01–W08, C03, R07 | Each workspace passes its `10_QA_FRAMEWORK` matrix on JVM/Robolectric. No primary-nav route shows fixture data except in explicit Demo mode. Layouts restore after process death. |
| **5 — Certification** | W09, Q01–Q04 | Physical-device performance within budgets (`10 §4`). TalkBack walk-through recorded. Release build passes. 30 screen certification records signed off by the owner. |

## 5. Critical path

`G01 → D01 → D03 → N02 → N03 → W06 → Q02 → Q04`, with `C01` (which needs D01, D04, G02) feeding N03. The research critical path runs in parallel: `R01 → R02 → R04 → R07 → W03`, with `H01 → H02` feeding R04. The UI path is longer, so backend work should not wait for it.

## 6. Risks

| Risk | Likelihood | Impact | Mitigation |
|---|---|---|---|
| D13-04 stays undecided, so no real historical data | High | Historical learning stays synthetic | H01 file import is not blocked; it lets the owner bring licensed data they already hold. Every finding stays tier-limited and labelled by dataset provenance. |
| Visual baselines churn during D02 | High | Review fatigue | D01 is a zero-diff refactor; D02 lands per shell with per-shell baseline approval. |
| Merging shells B and D breaks shared `TerminalController` state | Medium | Regressions in chart behaviour | N03 keeps the controller and moves only the shell; existing `TerminalUiTest` / `P231InstitutionalUiTest` must stay green. |
| The 25-screen contract tests and guard scans block consolidation | Certain | CI failures | V5-DEC-03 approves the change; N01 keeps legacy routes as aliases, so the contract becomes "25 legacy IDs still resolve". |
| Statistical thresholds set too strictly or too loosely | Medium | Everything blocked, or overfit strategies pass | Thresholds are policy values (V5-DEC-06), versioned, shown in every verdict. |
| No physical devices for Q01/Q02 | Medium | Certification impossible | V5-DEC-05; until resolved, Q01/Q02 stay NOT VERIFIED and the release gate cannot pass. |
| Scope creep from the directive's breadth | High | Nothing finishes | Waves have exit gates; packages have explicit exclusions; one package per PR. |

## 7. Explicitly out of scope for this roadmap

- Any live brokerage, real-money execution or live order path (prohibited).
- Resolving D13 decisions other than recording the owner's answers when given.
- A separate desktop application. "Large desktop displays" means Android large-screen and desktop windowing (ChromeOS, Android desktop mode), pending V5-DEC-02 / D13-13.
- External AI provider activation (stays NOT CONFIGURED unless the owner configures the gateway).
- Probability-of-profit displays (require a calibration pipeline, not in scope).

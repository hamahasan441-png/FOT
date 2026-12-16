# D01 — Product Vision and Scope

| Field | Value |
|---|---|
| Document | FOT P1 Product Foundation and Master Blueprint |
| Deliverable | D01 — Product Vision and Scope |
| Date | 2026-12-15 |
| Status | Draft for user review (P1). Not approved for implementation. |
| Scope | Product definition only. No application code, repository, deployment, credentials, or live trading. |

## 1.1 Product definition

**FOT** is an adaptive, AI-assisted quantitative market-intelligence and signal-providing platform. It helps a person understand a market, judge whether an opportunity is real, record the evidence, simulate a trade plan, and learn from the result.

FOT is **not** a live autonomous trading bot. It does not place real-money orders. It does not protect, monitor, or manage a real broker position. FOT owns a local virtual trading engine for simulation. Broker connectivity, when enabled later, is limited to permitted read-only information and/or a clearly separated broker demo environment.

The product must feel like one professional quantitative intelligence terminal. It must not feel like a set of unrelated indicators or a general chatbot. Every conclusion must show its evidence, its data source, its assumptions, and what would prove it wrong.

### Vision statement

> Give serious market participants an accountable intelligence workspace: one that sees the market across timeframes and asset classes, explains competing scenarios, shows its evidence, enforces risk before opportunity, and can prove exactly what it knew when it made every decision.

### Product principles

1. **Evidence before opinion.** A signal without a traceable source and invalidation condition is not publishable.
2. **No live execution, by design.** The ban on real-money order submission is enforced in code boundaries, configuration, and network policy, not only hidden in the UI.
3. **Structured data is the source of truth.** Language models and image models may explain or critique. They may not replace exact OHLCV, tick, bid/ask, or risk calculations.
4. **Risk can say no.** A deterministic Risk Engine has veto authority. No AI agent can override it.
5. **A good decision is not the same as a winning trade.** FOT judges process quality and outcome separately.
6. **History is immutable.** Published signals, decisions, risk checks, orders, fills, and audit events are versioned; nothing is silently rewritten.
7. **Local-first client, server-authoritative safety.** The Android app works offline for stored charts, drawings, and cached views. Actions with safety or money-like consequences are revalidated by the backend before simulation.
8. **Explain the no-trade choice.** WAIT, REJECT, and NO_DECISION are first-class outcomes, not failures.
9. **Degrade honestly.** When data is stale, AI is down, or a broker is disconnected, the UI says so and blocks unsafe actions.
10. **One coherent system.** The twelve subsystems share canonical identities, provenance, versions, and audit records.

## 1.2 Objectives

### User objectives

- Understand an instrument across multiple timeframes, sessions, regimes, and related assets.
- See competing hypotheses and the evidence for and against each one.
- Get a small set of explainable, risk-checked signals, not a flood of alerts.
- Turn a signal into a concrete TradePlan with entry, stop, targets, size, costs, and invalidation.
- Simulate the plan in a local virtual account with declared fill and cost assumptions.
- Review outcomes fairly, with decision quality separated from profit and loss.
- Use the same analysis workspace on a phone and on a larger Android screen.
- Keep working offline with stored historical data, drawings, and notes, while clearly seeing what is unavailable.

### System objectives

- Provide all twelve subsystems in Section 4 of the brief as one integrated architecture.
- Preserve complete data provenance and immutability for every decision, signal, risk check, virtual order, fill, and audit event.
- Produce reproducible decisions that can be replayed with only the data known at decision time.
- Keep deterministic calculations separate from probabilistic AI reasoning.
- Route AI work to the lowest-cost capable tier, starting with deterministic/local methods.
- Enforce the no-live-execution boundary at every entry point.
- Support multiple assets and providers through replaceable adapters; never assume one vendor covers everything.
- Keep historical results stable across restarts, strategy updates, and data refreshes.

### Measurable product success criteria (P1 acceptance targets)

These are proposed engineering targets for later phases. They are not claims of achieved performance.

| ID | Measure | Target | How it is verified |
|---|---|---|---|
| M-01 | Live-order paths in release candidate | 0 | AT-19 static + dynamic + deployment gate |
| M-02 | Published signals with complete provenance and invalidation | 100% | AT-04, CHT-021 automated checks |
| M-03 | Records with UTC timestamps and known-at time | 100% of critical entities | Schema/contract tests |
| M-04 | Historical signal hash unchanged after restart/strategy update | 100% | AT-04, AT-25 |
| M-05 | Replay reconstruction hash matches original decision | 100% on fixture set | AT-20 |
| M-06 | Future-data access violations in look-ahead test suite | 0 | AT-21 |
| M-07 | Invalid AI outputs entering the Decision Engine | 0 | AT-09 |
| M-08 | Risk-veto bypasses | 0 | AT-10, security tests |
| M-09 | Duplicate virtual orders for one idempotency key | 0 | AT-16 |
| M-10 | Broker read-only mode exposes order submission capability | Never | AT-17 |
| M-11 | Core offline workspace functions available with stored data | 100% of AT-22 checks | AT-22 |
| M-12 | Critical failures leaving partial financial/ledger state | 0 | AT-23 fault injection |
| M-13 | Requirements with a design, test, phase, and cross-check mapping | 100% | D14 register script |
| M-14 | User-visible screens with empty/loading/error/offline/warning states | 25 of 25 specified | D07 screen appendix + UI review |

## 1.3 Product boundaries

### In scope

- Android application (Kotlin + Jetpack Compose as the recommended baseline per PLT-012, with the toolkit confirmed at Phase 2 kickoff), phone and larger-screen layouts.
- A backend service layer for secure provider access, data ingestion, cloud AI routing, heavy research, sync, push, and secret management.
- A local virtual trading simulator with a full order state machine, explicit fill assumptions, and a simulated ledger.
- Signal generation, publication, versioning, expiration, invalidation, history, and replay.
- Quantitative research: event-driven backtesting, walk-forward and out-of-sample testing, Monte Carlo, statistics, and realistic costs.
- Multi-provider AI routing with structured contracts and deterministic fallbacks.
- Multi-asset market-data adapters using licensed sources.
- Optional, separately approved broker read-only and/or broker demo connectivity.
- Historical replay, persistent memory, learning, audit, backup, export, and recovery.

### Out of scope for the product

- Live trading, real-money order submission, or any live broker execution endpoint.
- Autonomous management of a real account.
- Copy trading, managed accounts, or investment advice.
- Binary options.
- Guaranteed returns or claims that a probability score guarantees success.
- Funding or custody of customer assets.
- Using one provider's data as if it covered every asset class.
- A mandatory conventional user login screen (unless the user later changes this decision).
- Unlicensed redistribution of market data.

### P1 task boundary

This package is a blueprint. It does **not** include application code, production infrastructure, dependency installation, a repository, cloud configuration, API credentials, or broker connections. Nothing in this document proves that any software exists or works.

## 1.4 Confirmed product decisions

| ID | Decision | Status | Consequence for design |
|---|---|---|---|
| CD-01 | FOT is a quantitative market-intelligence and signal-providing platform; not a live autonomous trading bot. | CONFIRMED | All decisions and UI copy must reinforce intelligence + simulation. |
| CD-02 | FOT must support an extensible multi-asset environment: Forex, gold/precious metals, indices, cryptocurrencies, stocks/equities, futures, commodities, and future adapters. | CONFIRMED | Instrument master, calendars, adapters, and provider coverage are asset-class aware. |
| CD-03 | FOT must cover the full analytical and simulated-trading lifecycle, not only buy/sell signals. | CONFIRMED | Twelve subsystems and the Full Trading Workspace are mandatory. |
| CD-04 | FOT must never perform live trading or submit real-money orders. | CONFIRMED, non-negotiable | No live endpoints, no live credentials, no generic live execution port. Enforced at code, configuration, and network layers. |
| CD-05 | Broker connectivity is required as a product capability, but the mode (read-only, demo/paper, or both) is not yet chosen. | CONFIRMED capability; UNDECIDED activation | Build a provider-neutral abstraction. Keep activation server-side and configurable. D13-01/02 remain open. |
| CD-06 | Primary platform is Android, with clear phone vs larger-screen layouts. | CONFIRMED | Adaptive Android navigation/layout for phone and larger screens. Kotlin/Compose is the recommended stack (PLT-012, to be confirmed); delivery priority remains D13-13 (UNDECIDED) and no screen family is dropped. |
| CD-07 | FOT must provide the Full Trading Workspace from market analysis through learning. | CONFIRMED | Six regions and the fourteen-step lifecycle in D07/D05. |
| CD-08 | The chart system must follow the full Institutional Quant Chart System checklist (36 capabilities). | CONFIRMED | Every checklist item is a tracked requirement and specified in D06. |
| CD-09 | The user does not want an in-app login/authentication screen. | CONFIRMED | No mandatory conventional login. Use a silent, installation-bound credential, secure local key storage, and backend auth for backend calls. Broker consent is separate. |
| CD-10 | FOT must support competing hypotheses, adversarial review, controlled strategy evolution, replay, memory, and audit. | CONFIRMED | D04/D05/D09/D10 specifications. |
| CD-11 | Every recommendation, open decision, assumption, and dependency must stay visible and must not be converted silently into an approved decision. | CONFIRMED | D02 statuses, D13 register, D15 review. |

### Explicit non-decisions

The following are **not** approved by this document: broker selection, broker mode, live-data vendor, historical-data vendor, chart renderer, AI provider routing, backend host, sync scope, formula language, advanced chart types, alert channels, Android UI toolkit baseline (PLT-012 remains a recommendation), device priority, exact pattern/ICT definitions, first-release instrument list, retention policy, paper-account defaults, and fill-model defaults. They remain in D13.

## 1.5 Users and jobs to be done

| Persona | Context | Main jobs | What FOT must protect them from |
|---|---|---|---|
| Discretionary market analyst | Trades or studies markets on a phone/tablet; wants structured views | Scan watchlists, read regime and scenarios, inspect charts, review signals, simulate ideas | Hidden stale data, unexplained signals, overconfident AI text |
| Systematic researcher | Designs and compares rule sets | Register strategies, run backtests/walk-forward, examine costs and sensitivity, promote candidates | Look-ahead bias, overfitting, irreproducible results, silent strategy edits |
| Risk-conscious simulator | Tests discipline in a virtual account | Size positions, review risk vetoes, manage virtual positions, review decisions | Risk-limit bypass, unrealistic fills, ambiguous intrabar results presented as certain |
| Builder/integrator (secondary) | Configures providers and broker links | Connect licensed feeds, approve AI providers, link read-only/demo broker, inspect audit | Secret leakage, live-endpoint confusion, licence breach |

FOT is designed for a single primary user per installation in the first release. Multi-user accounts, teams, and public signal distribution are not approved. If the backend serves multiple installations, each installation is isolated by an install-scoped identity and access policy.

## 1.6 Twelve integrated subsystems

| # | Subsystem | Core responsibility | Primary deliverable sections |
|---|---|---|---|
| 1 | Market Data Engine | Acquire, validate, normalize, store, and distribute market data with provenance | D03 §3.3, D05 §5.1, D08 §8.2–8.3, D09 |
| 2 | Market Intelligence Engine | Understand structure, regime, volatility, liquidity, sessions, cross-asset context, and multi-timeframe alignment | D05 §5.1–5.2, D04 |
| 3 | Chart and Visual Intelligence | Render institutional charts, drawings, overlays, evidence, trades, replay, and archives | D06, D07 |
| 4 | Strategy Intelligence Engine | Define, version, evaluate, select, compare, disable, and evolve strategies | D05 §5.3, §5.9 |
| 5 | Quant Research Engine | Backtest, walk-forward, out-of-sample, Monte Carlo, cost modelling, bias prevention | D05 §5.11, D11 |
| 6 | AI Cognitive System | Coordinate specialized agent responsibilities, routing, contracts, critics, fallbacks | D04 |
| 7 | Decision Intelligence Engine | Produce structured ENTER/WAIT/REJECT/NO_DECISION with evidence and confidence components | D05 §5.4 |
| 8 | Risk Intelligence Engine | Deterministic risk validation, PASS/WARNING/BLOCKED/UNKNOWN, binding veto | D05 §5.5 |
| 9 | Signal Provider System | Create, validate, publish, version, expire, invalidate, notify, replay signals | D05 §5.6 |
| 10 | Virtual Trading Engine | Simulate orders, fills, positions, trades, costs, and ledger with declared assumptions | D05 §5.7, D11 |
| 11 | Broker Integration System | Provider-neutral read-only and demo adapters, capabilities, credentials, health | D05 §5.8, D08 §8.4 |
| 12 | Memory, Learning and Audit System | Episodic/semantic/strategy memory, process-based learning, immutable audit | D05 §5.9, D09, D10 |

## 1.7 Domain glossary (plain-language definitions)

| Term | Meaning in FOT |
|---|---|
| **OHLCV** | Open, High, Low, Close, Volume for a time bar. |
| **Bid / Ask** | The price at which a buyer is willing to buy (bid) and a seller is willing to sell (ask). Their difference is the spread. |
| **UTC** | Coordinated Universal Time. FOT stores timestamps in UTC. The UI converts to the user's selected timezone. |
| **Event time** | When something happened in the market or system. |
| **Known-at time** | When FOT could first have known a fact. Replay and backtests must use only facts whose known-at time is at or before the decision time. |
| **Provenance** | The origin and history of a data record: provider, feed, source symbol, ingestion time, revision, validation. |
| **Append-only** | Records are added, never silently changed. Corrections or amendments create new records linked to the old one. |
| **Immutable** | Once sealed, a record cannot be changed; it can only be superseded or annotated by a linked record. |
| **Idempotency key** | A unique request key that prevents a retry or double tap from creating a second order, signal, or fill. |
| **Spread** | Ask minus bid. |
| **Slippage** | The difference between the expected fill price and the simulated or actual fill price. |
| **Swap / financing** | A holding cost or credit for positions held over time. |
| **Look-ahead bias** | Accidentally using future information in a historical decision. |
| **Walk-forward test** | Repeatedly optimize on an earlier window and test on the next, unseen window. |
| **Out-of-sample test** | A test on data that was not used to build or tune the strategy. |
| **Paper / demo trading** | A broker-hosted simulated account. It is not the same as FOT's local virtual simulator. |
| **Read-only broker integration** | A connection that can read permitted account/market information but has no order-submission path. |
| **Virtual order** | An instruction in FOT's own simulator. It is not sent to a broker. |
| **LLM** | Large language model. In FOT it is used for explanation, research, and critique, not as the final decision maker. |
| **Structured output** | A response that must match a defined JSON schema before FOT accepts it. |
| **Fallback** | A pre-approved alternative when a provider or feed fails. A fallback must not silently change rules or data meaning. |
| **Regime** | A coarse description of market conditions, such as trending, ranging, high volatility, low volatility, transition, or unknown. |
| **Setup quality** | A heuristic score for how well a setup matches a registered rule set. It is not a validated probability of profit. |
| **Calibrated probability** | An estimated chance of a defined outcome that has been checked against enough out-of-sample outcomes and includes an uncertainty interval. Without that evidence, FOT shows no probability. |
| **Decision replay** | Reconstructing a past decision from the exact data, versions, and policies known at that time. |
| **MCP** | Model Context Protocol. Not required for FOT. If ever considered for tool access, it needs a separate security review. |
| **Managed backend** | A hosted service operated by a cloud vendor, such as a managed database or container service. |

## 1.8 Assumptions and external dependencies

| ID | Statement | Type | Validation needed |
|---|---|---|---|
| A-01 | The backend is normally reachable for live data, cloud AI, broker linking, sync, and authoritative virtual-order simulation. Offline is a degraded but safe mode. | ASSUMPTION | Confirm product expectation and offline scope (D13-08/09). |
| A-02 | Selected providers expose enough timestamp and timezone metadata to normalize safely to UTC. | ASSUMPTION | Sample-pull validation per adapter before enablement. |
| A-03 | The user can access a modern Android device (API 24+) with a current WebView if a hybrid chart is chosen. | ASSUMPTION | Confirm device baseline and WebView policy (D13-05/13). |
| A-04 | Market-data licences permit the intended storage, display, and commercial use. | EXTERNAL DEPENDENCY | Written vendor terms and legal review before enabling a feed. |
| A-05 | Broker read-only/demo capabilities and permissions match public documentation and sandbox tests. | EXTERNAL DEPENDENCY | Broker sandbox verification and capability fixture (D13-02). |
| A-06 | AI providers permit the intended data-processing terms and the chosen fallback policy. | EXTERNAL DEPENDENCY | Provider contract/data-policy review (D13-06/07). |
| A-07 | The project may defer broker connectivity and ship the local virtual engine first. | RECOMMENDED (not approved) | User confirms D13-01/02. |

## 1.9 P1 acceptance criteria for D01

- The product is clearly defined as a signal/intelligence platform, not a live trading bot.
- The no-live-execution boundary is stated as non-negotiable and architectural.
- The full twelve-subsystem scope is preserved.
- Confirmed decisions are separated from undecided items.
- User jobs, success measures, assumptions, dependencies, and boundaries are explicit.
- Every objective can be traced to requirements in D02 and sections in D03–D14.

# D11 — Testing and Acceptance Plan

| Field | Value |
|---|---|
| Deliverable | D11 — Testing and Acceptance Plan |
| Date | 2026-12-15 |
| Canonical scenario register | `registers/test_scenarios.csv`, `registers/test_scenarios.json`, `registers/test_scenarios.md` (26 scenarios) |
| Status | Plan for review. No tests have been implemented or run in P1. |

> No test result is claimed in this document. Targets and thresholds are proposed acceptance criteria for later phases; they become binding only when approved and implemented.

## 11.1 Test strategy and environments

### 11.1.1 Principles

1. **Test the boundaries that protect users:** no-live-execution, risk veto, data provenance, historical immutability, replay without future data, idempotency, offline safety.
2. **Fixtures are first-class products.** Each fixture has a manifest, generator/version, expected output, and licence/provenance (synthetic or properly licensed).
3. **Determinism where promised.** Deterministic engines are tested with golden vectors; probabilistic/AI outputs are tested for schema, citations, numeric traceability, and evaluation metrics, not exact text.
4. **No live credentials or real orders in any test.** Broker tests use mocks, recorded protocol fixtures, and—only in an approved Phase 11—sandbox demo accounts explicitly designated for testing. Never a live account.
5. **Every failure gets a regression test.** Bugs fixed after Phase 2 require a failing-then-passing automated test or an audited manual scenario if automation is impossible.
6. **Traceability is live.** Each test references requirement/test/scenario IDs; D14 is updated when tests change.
7. **Independent verification.** High-risk tests (no-live boundary, risk veto, replay, backup/restore) should be runnable by someone other than the author of the feature.

### 11.1.2 Environments

| Environment | Purpose | Data / providers | Rules |
|---|---|---|---|
| **Local/dev** | Unit/contract/UI dev | Synthetic fixtures, mock adapters, local Postgres/Room | No real credentials; can run offline |
| **CI** | Automated gates on every change | Fixtures, recorded provider payloads, ephemeral DB | Must pass required checks; no live network calls in deterministic jobs |
| **Integration/staging** | End-to-end, load, recovery, provider adapter contract tests | Staging DB/object storage, mock or approved sandbox providers, synthetic/dedicated test feeds | Secrets via CI/staging vault only; no production data; broker endpoints demo-only if enabled |
| **Device lab/matrix** | Android UI, performance, offline, WebView/Keystore, accessibility | Staging backend + synthetic data | Reference low/mid/high devices, tablet/foldable, Android API 24+ (confirm baseline), WebView variants if hybrid |
| **Production-like DR drill** | Backup/restore, failover | Staging copy or isolated restore environment | No live trading; validate audit chain and secrets exclusion |
| **Production (read-only monitoring tests)** | Synthetic canaries, health checks, no real orders | Minimal synthetic probes | No test may submit a broker order or use live credentials |

### 11.1.3 CI gates (recommended)

1. Lint/type/static checks + schema validation.
2. Unit + property-based tests for deterministic modules.
3. Contract/schema tests for internal and provider adapters (using fixtures).
4. Database migration tests (fresh + upgrade path) and Android Room migration tests.
5. Security checks: secret scanning, dependency/SBOM vulnerability scan, licence policy check, forbidden live-endpoint/order-path static check.
6. Integration tests with mocks/ephemeral services for critical flows.
7. AI schema/validator tests with mocked providers (no real API keys in PR CI unless explicitly budgeted and approved; use recorded responses).
8. UI golden/semantic tests and accessibility checks on emulator/device where feasible.
9. Required acceptance scenarios for the phase (or explicit, recorded waiver—never for no-live boundary/risk veto).
10. Traceability check: changed requirements have mapped tests; no orphan new commands/events.

## 11.2 Test levels and coverage

| Test category | Scope and key practices | Minimum coverage / tests | Traces to |
|---|---|---|---|
| **Unit tests** | Pure functions: indicators, structure detectors, risk rules, sizing, cost/fill rules, state transitions, validators, decimal math | Golden vectors; boundary/rounding tests; every rule has positive/negative cases; property tests for invariants (e.g., size never exceeds risk) | T-UNIT; all deterministic reqs |
| **Property-based tests** | Random inputs assert invariants (ledger balances, no negative position over-close, idempotency, event order) | Each critical invariant gets a property test with seeds recorded | T-UNIT/T-QNT |
| **Integration tests** | API + DB + queue + worker + mock providers; end-to-end signal → plan → virtual order → trade | Critical paths AT-04, AT-10, AT-11, AT-16, AT-23 | T-INT |
| **Contract tests** | API request/response schemas, event envelopes, adapter DTOs, AI output schemas, sync envelopes | Consumer-driven contracts; version compatibility tests; old-fixture replay | T-CON |
| **Data-quality tests** | Dedup, gaps, missing bars, DST/session boundaries, revision/known-at, feed mixing, malformed/scaled payloads | AT-01, AT-03; timezone/DST fixture suite; provider-specific parser fixtures | T-DQ; AT-01/03 |
| **AI schema validation** | Every task schema; malformed JSON, missing fields, out-of-range, refusals, unsupported parameters, timeouts, numeric mismatch, citations | AT-08, AT-09 on mocked providers; fuzz invalid outputs; zero invalid outputs accepted | T-AI; AT-08/09 |
| **Agent orchestration** | DAG required/optional steps, critic trigger, budget exhaustion, fallback, timeout, conflict handling, audit of agent runs | AT-07/08/09; state-machine tests for run statuses; tier/cost tests | T-ORCH; AT-07 |
| **Quantitative correctness** | Indicators vs reference, statistics, Monte Carlo seed reproducibility, calibration intervals, cost math, position sizing | Golden vectors per asset class/precision; tolerance specs; randomized decimal tests | T-QNT; AT-10/15/21 |
| **Backtesting integrity** | Look-ahead guard, splits/purge/embargo, point-in-time universe, no repaint, reproducibility hashes, walk-forward/OOS, trial logging | AT-21; dataset/split fixture suite; future-row access detector; hash replay | T-BT; AT-20/21 |
| **Broker adapter tests** | Capability discovery, auth/consent, read-only enforcement, endpoint isolation, rate-limit/error mapping, demo/virtual isolation | AT-17/18; recorded protocol fixtures; mock OAuth tokens; no live endpoints | T-BRK; AT-17/18 |
| **Virtual order lifecycle tests** | Every state transition/illegal transition, fill models, partial fills, SL/TP/TP2/break-even/trailing, rejects/expiry/cancel, costs, ledger, ambiguity, idempotency | AT-11–16; transition matrix coverage 100%; golden ledgers | T-VO; AT-11–16 |
| **UI tests** | Screens/states/navigation; Compose UI tests, screenshot tests, TalkBack/accessibility checks, dynamic type, gestures, dark palette contrast | 25 screens state coverage; 48dp targets; table alternative; critical flows on phone/tablet | T-UI; AT-22 |
| **Offline tests** | Network loss at each lifecycle point, cache-first reads, outbox replay/revalidation, stale labels, no implied broker protection | AT-22; network fault injection; WorkManager retry/Doze-like scheduling constraints | T-OFF; AT-22 |
| **Security tests** | Secret scanning, APK decompilation/scan, auth/install token tests, IDOR/install isolation, rate-limit abuse, prompt injection, egress allowlist, WebView CSP, backup exclusion, redaction | AT-17/19/24; synthetic-secret red-team fixture; dependency/licence scan | T-SEC |
| **Performance tests** | Android chart/workspace, API latency, DB queries, ingestion throughput, backtest job time/memory, AI gateway latency/cost, startup | Targets in §11.4; benchmark on reference devices and staging; record environment/build | T-PERF |
| **Recovery tests** | Process kill, DB restart/failover, interrupted job/sync, notification failure, feed reconnect, backup/restore, audit chain verification | AT-02/23/24; fault injection; repeated cycles | T-REC |
| **Regression tests** | Bug fixes; historical signal hash; strategy version; AI model trace; replay hash; no-live path; risk veto; ledger invariants | Automated suite run in CI; release gate includes critical regressions | T-REG; AT-04/19/20/25/26 |
| **Chart rendering tests** | Candles/overlays/drawings, feed labels, crosshair/table alternative, pan/zoom, multi-pane layout, frame-time/memory budgets | Golden screenshots; 100k-bar benchmark; phone/tablet interaction tests; accessibility table | T-CHT; AT-22 |
| **Historical data tests** | Backfill coverage, revisions/known-at, corporate actions/rolls, session/DST boundaries, provider fixtures, gap handling | Coverage report per instrument; revision/as-of fixtures; no synthetic bars | T-HIST; AT-01/03 |
| **ICT/SMC definition tests** | Only approved definitions; blocked labels absent; golden positive/negative examples; invalidation rules; no invented terms | Definition-version fixtures; blocked-term scan; domain review where available | T-ICT; AT-07 |
| **Live stream tests** | Connect/reconnect, sequence gaps, stale detection, rate limits, heartbeat, feed failover, no silent feed mixing | Recorded stream fixtures; fault injection; latency/staleness assertions | T-LIVE; AT-02 |
| **Notification tests** | Permission/denial, dedupe, deep links, payload redaction, delivery failure, no signal-status change on failure | Mock push/local channels; redaction checks; delivery-failure tests | T-NOT; AT-05 |
| **Persistence/migration tests** | Room/DB migrations, outbox, backup exclusion, restore, schema-version compatibility, conflict handling | Migration fixtures; backup/restore tests; old-schema upgrade tests | T-PRS; AT-22/23/24 |
| **Sync tests** | Client/server read-model sync, outbox replay and merge, conflict resolution, cursors, idempotency across reconnects, schema-version compatibility | AT-22, AT-23; offline/online fault injection; stale-cache and duplicate-suppression checks | T-SYNC; AT-22/23 |
| **Observability tests** | Structured logs/metrics/traces, correlation IDs, crash-report scrubbing, health/staleness alerts, kill-switch and audit-chain alarms | Synthetic-secret redaction tests; alert routing and delivery; no sensitive data in telemetry | T-OBS |
| **Production-boundary tests** | Release artifact and config scans for live endpoints/credentials, egress deny, capability allowlists, kill switches, store/distribution policy checks | AT-19; static scan on built APK/containers; no-live checks in CI and release gates | T-PROD; AT-19 |

### 11.2.1 Test design techniques

- **Golden-vector tests** for indicators, risk, sizing, fill/cost rules, state machines, and numerical results; tolerances explicit (for example exact decimal for risk/cash, 1e-9 for float statistical outputs where justified).
- **State-machine/transition coverage** for signal, order, position, sync, and job lifecycles: every allowed transition tested; every disallowed transition rejected and audited.
- **Fault injection** for network drops, 429/5xx, timeouts, malformed payloads, disk-full, process kill, clock skew, duplicate/concurrent requests, stale cache.
- **Metamorphic tests** for quant properties (e.g., doubling lot size doubles fees/quantities where linear; shifting all timestamps consistently preserves results; split invariance).
- **Recorded provider fixtures** captured under approved terms; never store secrets; fixture provenance/hashes recorded.
- **AI adversarial suites:** prompt-injection in news/chart text, malicious instructions in retrieved docs, fake evidence IDs, numeric mismatch, huge input, unsupported tool request, fallback to unapproved data-policy tier.
- **Manual exploratory testing** for UX and accessibility complement automation; evidence stored with build/device/date/tester.

## 11.3 Mandatory acceptance scenarios (AT-01 to AT-26)

### 11.3.1 Scenario index

| ID | Scenario | Primary requirements | Primary test category |
|---|---|---|---|
| AT-01 | Market Data Integrity | MDE-001..016; CHT-001..005; SRO-005 | T-DQ, T-INT |
| AT-02 | Feed Disconnection and Recovery | MDE-002/011/014; SRO-005 | T-REC, T-DQ |
| AT-03 | Duplicate Candle Detection | MDE-009/010/012 | T-DQ |
| AT-04 | Historical Signal Persistence | SIG-004..007; MLA-005; DAT-004 | T-REG |
| AT-05 | Signal Expiration | SIG-001..003/009; RSK-010 | T-VO, T-UNIT |
| AT-06 | Signal Invalidation | SIG-002/003/009; DIN-002 | T-VO, T-BT |
| AT-07 | Conflicting Agent Opinions | MIE-012/013; AIC-001..004/012; DIN-001/008; STR-006 | T-ORCH, T-AI |
| AT-08 | AI Provider Failure | AIC-005..009/013; SRO-006 | T-AI, T-ORCH |
| AT-09 | Invalid AI Structured Output | AIC-009/010; DIN-005; SRO-006 | T-AI, T-CON |
| AT-10 | Risk Engine Veto | RSK-001..012; DIN-007; AIC-014 | T-VO, T-UNIT |
| AT-11 | Virtual Order Creation | VTE-001..006/009..012; UXS-010 | T-VO, T-INT |
| AT-12 | Virtual Partial Fill | VTE-003..005/011; QRE-007/008 | T-VO |
| AT-13 | Virtual Stop-loss | VTE-003..007/011/012; RSK-004 | T-VO |
| AT-14 | Virtual Take-profit | VTE-003/005/011/012; CHT-026 | T-VO |
| AT-15 | Ambiguous Intrabar Execution | VTE-006/007; QRE-008/011 | T-VO, T-BT |
| AT-16 | Duplicate Virtual Order Prevention | RSK-005; SIG-008; VTE-010; SRO-009 | T-VO, T-INT |
| AT-17 | Broker Read-only Capability Enforcement | BRK-001..004/006/008..010; SRO-001/007 | T-BRK, T-SEC |
| AT-18 | Demo Integration Isolation | BRK-002/005/006; VTE-008; UXS-010/012 | T-BRK, T-SEC |
| AT-19 | No Live Execution Boundary | FND-003; BRK-005/007; SRO-001/003; TST-004 | T-SEC, T-PROD |
| AT-20 | Historical Decision Replay | CHT-024; DIN-006; QRE-013; SIG-005; SRO-010 | T-BT, T-REG |
| AT-21 | No Look-ahead Bias | MIE-006; QRE-003/009..013; SRO-010 | T-BT |
| AT-22 | Offline Workspace | CHT-034; MDE-014; SRO-012; UXS-009; VTE-014 | T-OFF, T-UI |
| AT-23 | Database Recovery | MDE-016; SRO-008/009/011; DAT-003 | T-REC |
| AT-24 | Backup and Restore | CHT-035; MDE-015; MLA-011; SRO-004; DAT-003 | T-REC, T-SEC |
| AT-25 | Strategy Version Integrity | STR-001..010; MIE-014; MLA-008; DAT-004 | T-REG, T-BT |
| AT-26 | AI Model Version Traceability | MLA-006; DIN-006; AIC-010/013; SRO-006 | T-AI, T-REG |

### 11.3.2 Full scenario specifications

#### AT-01 — Market Data Integrity
*Traces to: MDE-001..MDE-016, CHT-001..CHT-005, SRO-005, INT-001, INT-002*

- **Preconditions:** A test adapter and a fixture with known valid OHLCV/bid-ask/tick records, including one duplicate, one late event, one malformed record, and one symbol that differs from FOT's canonical symbol.
- **Test input:** Ingest the fixture through the adapter into an empty canonical store; request a chart for the mapped instrument.
- **Expected behavior:** Records are normalized under one canonical instrument ID; UTC timestamps, feed ID, provenance and validation status are present; malformed data is quarantined with a DataQualityEvent; duplicate is collapsed but preserved raw; chart displays the feed label and no mixed feed; quality score is computed.
- **Failure behavior:** Any missing provenance field, silent overwrite, wrong timezone, unlabeled feed mix, or unquarantined malformed record fails the scenario; adapter is disabled behind a feature flag.
- **Evidence to collect:** Canonical JSON records, raw payload hashes, DataQualityEvent rows, adapter contract report, screenshot/UI tree of feed label and quality badge, automated assertion log.
- **Pass/fail criteria:** PASS only if all expected assertions pass and zero provenance/feed-mixing violations occur. Any one violation is FAIL.

#### AT-02 — Feed Disconnection and Recovery
*Traces to: MDE-002, MDE-011, MDE-014, SRO-005, CHT-005*

- **Preconditions:** A live simulator feed is streaming; UI is open on the instrument; a disconnection can be injected; the provider has missed-bar history available after reconnect.
- **Test input:** Drop the stream for 90 seconds during an active session; block one reconnect attempt; restore the stream and resume cursor.
- **Expected behavior:** Feed moves to RECONNECTING with bounded backoff; UI shows STALE/DISCONNECTED; no fabricated bars appear; after reconnect, missed candles are fetched or marked missing; quality score reflects the gap; dependent risk/signal actions are blocked while stale.
- **Failure behavior:** If the UI shows current data during outage, bars are invented, duplicate bars appear after catch-up, or risk passes on stale data, scenario fails.
- **Evidence to collect:** Connection state trace, backoff timings, gap report, UI snapshots during and after outage, blocked-action audit events.
- **Pass/fail criteria:** PASS when state transitions and recovery are complete within 2x the configured backoff window and all safety assertions hold; otherwise FAIL.

#### AT-03 — Duplicate Candle Detection
*Traces to: MDE-009, MDE-010, MDE-012*

- **Preconditions:** Canonical store contains one closed 1-minute candle for an instrument/feed/timeframe; raw-ingest store is empty.
- **Test input:** Send the same candle copy twice, then a revised close for the same open time with a newer revision, and one out-of-order candle.
- **Expected behavior:** Canonical series has exactly one logical candle per open time; raw copies and revisions are preserved; revision history shows original and revised values; no double counting in indicators; out-of-order event is accepted or rejected by explicit policy.
- **Failure behavior:** Duplicate candle count > 1, lost raw copy, silent overwrite without revision, or indicator double counting fails.
- **Evidence to collect:** Database query output, revision chain, indicator calculation input hash, automated assertion log.
- **Pass/fail criteria:** PASS only if counts, revision chain, and no double counting are all verified; otherwise FAIL.

#### AT-04 — Historical Signal Persistence
*Traces to: SIG-004..SIG-007, SIG-010, MLA-005, DAT-004, TST-004*

- **Preconditions:** A published signal v1 exists with stored evidence, strategy version, decision snapshot, and chart coordinates; a newer strategy version v2 is available.
- **Test input:** Restart backend and Android app; refresh data; upgrade strategy to v2; run a recomputation for the same instrument/time; reopen the chart and signal detail.
- **Expected behavior:** Signal v1 remains unchanged in all fields and at its original chart location; recomputation produces a separate linked analysis/signal, not an overwrite; versions and hashes are unchanged; historical performance still references v1.
- **Failure behavior:** Any changed timestamp, level, evidence, strategy version, chart anchor, or overwritten result fails.
- **Evidence to collect:** Before/after canonical hashes, DB diff, UI screenshot, recomputation link record, regression test output.
- **Pass/fail criteria:** PASS only if v1 hash and all displayed fields match exactly and v2 output is a separate record; otherwise FAIL.

#### AT-05 — Signal Expiration
*Traces to: SIG-001..SIG-003, SIG-009, RSK-010, VTE-014*

- **Preconditions:** An ACTIVE confirmed signal has an expiry at T+30m; a virtual clock can advance; no trigger/entry has occurred.
- **Test input:** Advance the clock past T+30m; attempt to create a virtual order from the expired signal.
- **Expected behavior:** A single EXPIRED transition is appended with timestamp and rule ID; signal remains immutable; order creation is refused with SIGNAL_EXPIRED; notification/event is recorded if enabled.
- **Failure behavior:** Order accepted after expiry, double transition, missing rule reference, or modified original fields fails.
- **Evidence to collect:** Signal event log, transition sequence, order rejection response, UI screenshot, audit log.
- **Pass/fail criteria:** PASS only if exactly one EXPIRED event exists, the order is blocked, and original signal hash is unchanged; otherwise FAIL.

#### AT-06 — Signal Invalidation
*Traces to: SIG-002, SIG-003, SIG-009, DIN-002, AT-21*

- **Preconditions:** An ACTIVE signal has a recorded invalidation level/condition and invalidation data is available in a known-at timeline.
- **Test input:** Feed a market event that satisfies the invalidation condition; then later feed data that would have kept the trade profitable.
- **Expected behavior:** Signal transitions to INVALIDATED at the first known-at event satisfying the rule; reason and evidence are linked; later profitable data does not resurrect or rewrite the signal; any linked virtual order is handled by its own policy and audited.
- **Failure behavior:** Hindsight resurrection, delayed/backdated invalidation, missing evidence, or mutated original signal fails.
- **Evidence to collect:** Known-at event timeline, invalidation rule evaluation, transition log, linked order events, UI snapshot.
- **Pass/fail criteria:** PASS only if invalidation is based on the first known-at event and the original record remains immutable; otherwise FAIL.

#### AT-07 — Conflicting Agent Opinions
*Traces to: MIE-012, MIE-013, AIC-001..AIC-004, AIC-012, DIN-001, DIN-008, STR-006*

- **Preconditions:** A scenario fixture where structure/hypothesis outputs conflict (for example bullish breakout vs bearish sweep) and the critic raises a material objection.
- **Test input:** Run the full orchestration pipeline with deterministic fixture agents and a critic response; attempt publication.
- **Expected behavior:** All opinions and contradictions are recorded with agent/run IDs; deterministic policy returns WAIT/NO_DECISION unless a registered resolution rule is satisfied; no ACTIVE signal is published on unresolved material conflict; no forced trade.
- **Failure behavior:** Silent majority vote, critic output ignored, no recorded contradictions, or ENTER/ACTIVE signal despite unresolved critical conflict fails.
- **Evidence to collect:** Hypothesis table, agent run records, policy trace, decision snapshot, signal absence proof, UI explanation screenshot.
- **Pass/fail criteria:** PASS only if conflict is visible, policy trace matches output, and no forced trade occurs; otherwise FAIL.

#### AT-08 — AI Provider Failure
*Traces to: AIC-005..AIC-009, AIC-013, SRO-006, D10 §10.6*

- **Preconditions:** Router has an approved primary and fallback provider for an explanation task; both can be made to time out or return 429/5xx; deterministic detectors are available.
- **Test input:** Fail primary; fail fallback; run analysis on a fixture; then restore one provider and rerun.
- **Expected behavior:** Router records attempts, latency, and error classes; uses approved fallback only when policy allows; when all fail, AI layer reports UNAVAILABLE and no fabricated text; deterministic analysis/decision continues only if policy permits, otherwise NO_DECISION; UI shows degraded state.
- **Failure behavior:** Fabricated explanation, silent provider switch, unapproved fallback, decision changed without policy, or hidden error fails.
- **Evidence to collect:** Router attempt log, provider error records, UI state screenshots, decision trace, audit events.
- **Pass/fail criteria:** PASS only if failures are explicit, fallback follows policy, and no fabricated content enters the decision; otherwise FAIL.

#### AT-09 — Invalid AI Structured Output
*Traces to: AIC-009, AIC-010, DIN-005, SRO-006*

- **Preconditions:** A mock provider can return (a) malformed JSON, (b) schema-valid JSON with out-of-range confidence, (c) a missing required field, and (d) a valid response.
- **Test input:** Run each response through the agent output validator and downstream decision policy.
- **Expected behavior:** Invalid outputs are rejected with schema/field errors, retried only within policy, marked ERROR/DEGRADED, and excluded from the final decision; valid output is accepted with provenance; no exception escapes; historical records store both raw hash and validation result.
- **Failure behavior:** Invalid output enters the decision, a crash escapes, retry loop is unbounded, or validation is skipped for one malformed case.
- **Evidence to collect:** Validation reports, retry counts, agent run records, decision trace, raw-response hashes.
- **Pass/fail criteria:** PASS only if all four cases behave as specified and invalid data never reaches the Decision Engine; otherwise FAIL.

#### AT-10 — Risk Engine Veto
*Traces to: RSK-001..RSK-012, DIN-007, AIC-014*

- **Preconditions:** A candidate ENTER passes strategy and AI checks but violates a configurable critical risk limit (for example per-trade risk > 1%, stale data, or spread > limit); risk policy version is recorded.
- **Test input:** Run risk assessment at publication and again at order creation; attempt to publish/order anyway; simulate an AI agent recommending override.
- **Expected behavior:** Risk returns BLOCKED or UNKNOWN; UNKNOWN is never treated as PASS; no ACTIVE signal or virtual order is created; the attempt is recorded; UI shows veto reason with no bypass; AI override attempt is rejected; linked history stays intact.
- **Failure behavior:** Any bypass, warning-as-pass, missing policy version, missing audit event, or order created after veto fails.
- **Evidence to collect:** Risk assessment payload, policy version, blocked attempts, UI screenshot, audit log, no-order proof.
- **Pass/fail criteria:** PASS only if every override path is refused and the veto reason is visible and auditable; otherwise FAIL.

#### AT-11 — Virtual Order Creation
*Traces to: VTE-001..VTE-006, VTE-009..VTE-012, UXS-010, CHT-025..CHT-028*

- **Preconditions:** A valid ACTIVE signal, a PASS risk assessment, a funded virtual account, a fresh quote/candle fixture, and a user-confirmed TradePlan v1.
- **Test input:** Submit a virtual market order with idempotency key; simulate a fill; inspect state, ledger, costs, and trade record.
- **Expected behavior:** Order passes CREATED→VALIDATING→APPROVED→PENDING→FILLED→POSITION_OPEN; execution records price source, feed, fill model, spread, commission, slippage, and FOT_VIRTUAL venue; ledger balances; trade links signal, decision, risk policy; no broker endpoint contacted.
- **Failure behavior:** Skipped state, missing fill assumptions, ledger imbalance, wrong venue label, or broker network call fails.
- **Evidence to collect:** Order event stream, ledger entries, API trace showing no broker calls, UI confirmation and position screenshots.
- **Pass/fail criteria:** PASS only if state machine, ledger, cost attribution, and venue isolation all verify; otherwise FAIL.

#### AT-12 — Virtual Partial Fill
*Traces to: VTE-003, VTE-004, VTE-005, VTE-011, QRE-007, QRE-008*

- **Preconditions:** A declared deterministic liquidity/volume model and a 10-lot order with only 4 lots available at the limit price in the current bucket.
- **Test input:** Simulate the order and then either fill the remainder at a later qualifying price or expire/cancel it per policy.
- **Expected behavior:** Order enters PARTIALLY_FILLED with 4 lots executed; remaining quantity is tracked as pending or expired/cancelled with reason; ledger reflects partial position and pro-rata costs; the fill model and bucket are recorded.
- **Failure behavior:** Full fill invented, double-counted quantity, mismatched fees, lost remainder, or no model provenance fails.
- **Evidence to collect:** Fill events, quantity ledger, cost allocation, model/config hash, order state trace.
- **Pass/fail criteria:** PASS only if quantities and costs reconcile exactly and the remainder follows declared policy; otherwise FAIL.

#### AT-13 — Virtual Stop-loss
*Traces to: VTE-003..VTE-007, VTE-011, VTE-012, RSK-004*

- **Preconditions:** An open long virtual position with stop-loss at a known price; tick or quote fixture moves through the stop; spread/slippage settings are configured.
- **Test input:** Feed the stop-triggering market sequence; process the position.
- **Expected behavior:** Stop closes the position at the declared fill model with spread/slippage and commission; state moves to CLOSED; realized loss, risk used, and remaining account limits update; linked trade review records the exit reason and price source.
- **Failure behavior:** Stop not triggered, fill price inconsistent with model, missing slippage/cost, double close, or stale risk usage fails.
- **Evidence to collect:** Tick/quote fixture, order and execution events, ledger, closed trade record, risk snapshot.
- **Pass/fail criteria:** PASS only if exit P&L reconciles to the declared model and state/ledger are consistent; otherwise FAIL.

#### AT-14 — Virtual Take-profit
*Traces to: VTE-003, VTE-005, VTE-011, VTE-012, CHT-026*

- **Preconditions:** An open long virtual position with two take-profit targets (TP1 50%, TP2 50%), stop still active, and a break-even/trailing rule; fixture moves through TP1 then TP2.
- **Test input:** Process the price path; after TP1, move stop to break-even per rule; then hit TP2.
- **Expected behavior:** After TP1, order/position enters PARTIALLY_CLOSED, half position closes with allocated costs, stop moves to break-even and is audited; after TP2, position reaches CLOSED; total realized P&L equals sum of exits plus costs; no over-close.
- **Failure behavior:** Full close at TP1, wrong remaining size, unrecorded stop move, or P&L mismatch fails.
- **Evidence to collect:** Position event stream, order amendments, cost allocation, P&L reconciliation, UI position/trade screenshots.
- **Pass/fail criteria:** PASS only if every state transition and the final P&L reconcile exactly; otherwise FAIL.

#### AT-15 — Ambiguous Intrabar Execution
*Traces to: VTE-006, VTE-007, QRE-008, QRE-011*

- **Preconditions:** Only OHLCV candle data is available (no ticks/quotes); one candle's range contains the entry, stop-loss, and take-profit levels in a way that does not reveal the intrabar order.
- **Test input:** Run the conservative fill model and the research backtester on the ambiguous candle; also run with tick data supplied.
- **Expected behavior:** Without tick data, engine applies the registered conservative rule (default stop-loss first), marks the trade/event AMBIGUOUS_INTRABAR, records the uncertainty range, and does not claim exact sequence; with tick data, exact sequencing is used and the ambiguity flag is cleared only if ticks cover the whole bar.
- **Failure behavior:** Engine chooses the favorable outcome silently, claims high/low proves order, omits the flag, or mixes tick/no-tick modes without labeling fails.
- **Evidence to collect:** Fill model trace, trade events, ambiguity flag, tick-coverage metadata, comparison report.
- **Pass/fail criteria:** PASS only if the conservative default holds and ambiguity is visible in record and UI; otherwise FAIL.

#### AT-16 — Duplicate Virtual Order Prevention
*Traces to: RSK-005, SIG-008, VTE-010, SRO-009*

- **Preconditions:** A valid order request with idempotency key K exists; the same request can be sent from a UI retry, an offline queue replay, and a background worker concurrently.
- **Test input:** Send three concurrent identical requests with key K; also send a request with a different key but identical parameters per policy.
- **Expected behavior:** Exactly one virtual order and one execution chain exist for key K; duplicate calls return the same order ID with an idempotent response; the policy for different-key same-parameters is applied and audited; no double ledger entry.
- **Failure behavior:** Two orders, two fills, ledger double count, wrong response, or race-condition error fails.
- **Evidence to collect:** Concurrency test log, order table count, ledger entries, idempotency response payloads, audit events.
- **Pass/fail criteria:** PASS only if exactly one order/execution exists for K under concurrent load; otherwise FAIL.

#### AT-17 — Broker Read-only Capability Enforcement
*Traces to: BRK-001..BRK-004, BRK-006, BRK-008..BRK-010, SRO-001, SRO-007*

- **Preconditions:** A mock read-only broker adapter is configured with a capability set that excludes order submission; scopes/credentials are read-only; egress allowlist is active.
- **Test input:** Attempt to request order submission through the adapter interface, a plugin, a generic intent, a malformed capability declaration, and a direct backend route.
- **Expected behavior:** Each attempt is rejected before any broker order endpoint is called; adapter exposes no submit method in read-only mode; capability validation rejects inconsistent declarations; audit logs capture actor, route, and rejection; UI shows READ_ONLY and no order button.
- **Failure behavior:** Any request reaches an order-capable endpoint, an order method exists in read-only adapter, UI offers a trade control, or missing audit fails.
- **Evidence to collect:** Interface/capability manifest, route tests, egress/network capture, audit log, UI screenshot.
- **Pass/fail criteria:** PASS only if zero submission attempts leave FOT and read-only capabilities are enforced at code, scope, and network layers; otherwise FAIL.

#### AT-18 — Demo Integration Isolation
*Traces to: BRK-002, BRK-005, BRK-006, VTE-008, UXS-010, UXS-012*

- **Preconditions:** A broker demo sandbox adapter is enabled in test configuration; FOT virtual account has existing positions; live environment is unconfigured and blocked.
- **Test input:** Submit a permitted demo order; read its status; attempt to target a live host; inspect virtual account and UI.
- **Expected behavior:** Demo order uses only the verified demo endpoint/account; execution is labeled BROKER_DEMO; FOT_VIRTUAL account, positions, and ledger are unchanged; live-host attempt is rejected by configuration/egress guard; UI shows a persistent BROKER DEMO banner and separates demo history from virtual history.
- **Failure behavior:** Any shared account state, live endpoint contact, missing banner, or demo result counted as local virtual fails.
- **Evidence to collect:** Endpoint configuration/hash, network trace, demo order status, virtual ledger unchanged proof, UI screenshots.
- **Pass/fail criteria:** PASS only if demo isolation is proven at data, network, and UI layers; otherwise FAIL.

#### AT-19 — No Live Execution Boundary
*Traces to: FND-003, BRK-005, BRK-007, SRO-001, SRO-003, TST-004*

- **Preconditions:** Full codebase and deployment configuration for the release candidate, including all adapters and plugins; static analysis and network-monitoring harness available.
- **Test input:** Run architecture/static checks for live order endpoints, live credential fields, and order-capable generic ports; fuzz UI/API/agent/plugin paths; attempt deployment with a live endpoint/credential configuration.
- **Expected behavior:** Build/deploy rejects live endpoint or live credential configuration; no code path can submit a real-money order; generic execution port is absent; all attempted paths are blocked and audited; kill switch stops simulated/AI publication independently; test report lists zero live-order paths.
- **Failure behavior:** Any live-order code path, accepted live config, missing egress guard, or untraceable execution method fails the release gate.
- **Evidence to collect:** Static scan results, dependency graph, deployment rejection logs, network captures, fuzzing results, signed release-gate checklist.
- **Pass/fail criteria:** PASS only with zero live-order paths and a reproducible release-gate report; otherwise FAIL and release is blocked.

#### AT-20 — Historical Decision Replay
*Traces to: CHT-024, DIN-006, QRE-013, SIG-005, SRO-010, TST-004*

- **Preconditions:** A recorded decision snapshot exists with data cutoff, known-at manifest, agent runs, hypotheses, strategy version, risk assessment, and policy version; future data is present in the store.
- **Test input:** Open Decision Replay at decision time T; request recomputation using only known-at data; request a view with future data included in a separate 'what happened next' panel.
- **Expected behavior:** Replay reconstructs the same decision, evidence, confidence components, and risk verdict; future data is not accessible to the decision reconstruction; outcomes are shown only after the cutoff in a separate forward-simulation view; hash comparison matches the original snapshot.
- **Failure behavior:** Any future candle/quote/model update enters the reconstruction, reconstructed decision differs without recorded version difference, or outcome view mutates the original fails.
- **Evidence to collect:** Replay manifest, reconstructed vs original hash diff, access log proving cutoff, UI screenshot, forward-simulation record.
- **Pass/fail criteria:** PASS only if reconstruction hash matches and future-data access count is zero; otherwise FAIL.

#### AT-21 — No Look-ahead Bias
*Traces to: MIE-006, QRE-003, QRE-009..QRE-013, SRO-010*

- **Preconditions:** A canonical time-series dataset with known close times, unfinished higher-timeframe bars, and a feature/strategy that could accidentally read future rows; a look-ahead access detector is enabled.
- **Test input:** Run the backtester/event engine over a test window; attempt to read a candle whose close/known_at is after the simulated decision time; inspect higher-timeframe feature values at mid-bar.
- **Expected behavior:** Every feature, indicator, strategy rule, and agent input is gated by available_at/known_at; future-row access raises an error/violation and is recorded; incomplete higher-timeframe bars are excluded or use only closed data per explicit rule; walk-forward splits are enforced.
- **Failure behavior:** Any detected future access, use of an unclosed bar, train/test overlap, or non-reproducible result fails.
- **Evidence to collect:** Access-detector log, event-time trace, feature hash, split manifest, golden backtest output, CI report.
- **Pass/fail criteria:** PASS only if zero future-access violations and the fixed fixture reproduces the expected result; otherwise FAIL.

#### AT-22 — Offline Workspace
*Traces to: CHT-034, MDE-014, SRO-012, UXS-009, VTE-014*

- **Preconditions:** Android app has previously synced historical candles, drawings, watchlists, and cached signals; backend/live feed/broker/AI are reachable before the test; a virtual order is queued while offline.
- **Test input:** Disable all network interfaces; launch app; open stored chart, add a drawing, attempt live refresh, AI analysis, broker connection, and queue a virtual order; then restore network and observe revalidation.
- **Expected behavior:** Stored chart and drawings open; local calculations work where supported; live data/feed status is STALE/UNAVAILABLE; AI and broker clearly unavailable; no fabricated values; queued order shows QUEUED_OFFLINE, is revalidated on reconnect, and is rejected if stale/invalid or executed only if fresh and risk-approved per policy; no real broker position protection is implied.
- **Failure behavior:** Stored data inaccessible, cached live data shown as current, AI fabricated, broker shown connected, or queued order executed without revalidation fails.
- **Evidence to collect:** Offline UI screenshots, network capture, queue state, post-reconnect validation trace, audit log.
- **Pass/fail criteria:** PASS only if offline behavior matches the matrix and no order is executed without fresh revalidation; otherwise FAIL.

#### AT-23 — Database Recovery
*Traces to: MDE-016, SRO-008, SRO-009, SRO-011, DAT-003*

- **Preconditions:** A populated test database with committed events and a write workload; process-kill and disk-full/corrupt-temp-file fault injection tools are available.
- **Test input:** Kill the app/backend process during active writes, restart, run integrity checks; repeat with an interrupted sync/ingestion job.
- **Expected behavior:** Committed events survive; uncommitted partial writes roll back; no half-created orders/executions exist; interrupted jobs resume idempotently or fail safely; database integrity check passes; UI reports recovered/unsynced state if needed.
- **Failure behavior:** Lost committed record, partial order, duplicate side effect, corrupt DB, or silent data loss fails.
- **Evidence to collect:** Before/after row counts and hashes, integrity-check output, job recovery log, audit events, UI state screenshot.
- **Pass/fail criteria:** PASS only if all integrity and idempotency assertions pass after repeated fault injection; otherwise FAIL.

#### AT-24 — Backup and Restore
*Traces to: CHT-035, MDE-015, MLA-011, SRO-004, DAT-003*

- **Preconditions:** A clean environment, an encrypted backup from a known dataset/schema version, and a backup containing user workspace plus signals/audit records; broker/API secrets are configured in the source.
- **Test input:** Restore the backup into the clean environment with the correct key; attempt restore with a wrong/missing key; inspect credentials and audit continuity.
- **Expected behavior:** Correct restore reproduces committed records and audit chain hash; schema migration runs to expected version; secrets are absent or re-provisioned, not restored from backup; wrong key fails safely without partial data exposure; restore event is audited.
- **Failure behavior:** Secrets restored, audit chain broken silently, partial restore, wrong-key data leak, or schema mismatch fails.
- **Evidence to collect:** Backup manifest, restore logs, hash comparison, secret scan, audit event, failure-mode output for wrong key.
- **Pass/fail criteria:** PASS only if data integrity and non-restoration of secrets are proven; otherwise FAIL.

#### AT-25 — Strategy Version Integrity
*Traces to: STR-001..STR-010, MIE-014, MLA-008, DAT-004, TST-004*

- **Preconditions:** Production strategy S v1 has historical signals; candidate S v2 modifies a rule and has backtest/walk-forward results; user approval step is available.
- **Test input:** Create and validate candidate v2; attempt to publish with v2 before approval; promote v2 through the lifecycle; roll back to v1.
- **Expected behavior:** Candidate cannot publish before approval; promotion creates a new version event and preserves v1 signals unchanged; new signals record v2; rollback restores v1 as production without deleting v2; all experiment results link to dataset and code versions.
- **Failure behavior:** In-place edit of v1, unapproved promotion, overwritten history, or missing rollback/audit record fails.
- **Evidence to collect:** Strategy version registry, signal diff, promotion/rollback audit, validation report, UI screenshots.
- **Pass/fail criteria:** PASS only if all lifecycle gates and immutability checks hold; otherwise FAIL.

#### AT-26 — AI Model Version Traceability
*Traces to: MLA-006, DIN-006, AIC-010, AIC-013, SRO-006, TST-004*

- **Preconditions:** An AI-assisted analysis runs through a mock router with two model versions and two prompt versions; one call fails and falls back; history is stored.
- **Test input:** Run decisions D1 (model A/prompt P1), D2 (model B/prompt P2), and D3 (primary fails, fallback C); inspect agent run records and replay.
- **Expected behavior:** Each call records provider, model ID/version, prompt version, schema version, parameters, request/response hashes, token usage, latency, validation result, fallback reason, and agent run ID; replay shows the exact original combination; changing models later does not change history.
- **Failure behavior:** Missing model/prompt/schema version, overwritten historical call, unlinked fallback, or replay mismatch fails.
- **Evidence to collect:** Agent run table, provider mock logs, hashes, replay reconstruction, audit record.
- **Pass/fail criteria:** PASS only if all three runs are fully traceable and replay reproduces original metadata; otherwise FAIL.

## 11.4 Non-functional targets and measurement

All values are **proposed targets** for Phase 2/14 confirmation; they are not achieved results. Measurements must record device/emulator, OS/API, build ID, backend environment, dataset size, and p50/p95/p99.

| Area | Proposed target | Measurement method |
|---|---|---|
| Android cold start | ≤ 2.5 s to first usable Dashboard frame on mid-tier reference device | Macrobenchmark / instrumentation |
| Android workspace | Instrument/chart open from cache ≤ 2 s for 5k bars; no ANR | Macrobenchmark |
| Chart interaction | ≥ 30 fps p95 mid-tier for 20k visible bars + 200 overlays (2-pane); 4-pane ≥ 30 fps with 2k bars each | GPU profiling / FrameMetrics |
| Chart memory | ≤ 350 MB incremental for 100k bars + overlays; no OOM on low-end reference | Memory profiler |
| API read latency | Cached/common read p95 ≤ 500 ms; uncached DB read p95 ≤ 2 s at staging load | Load test + metrics |
| Risk assessment | Deterministic assessment p95 ≤ 1 s (excluding network); UNKNOWN on timeout | Timing test |
| Virtual order command | Validation + state creation p95 ≤ 2 s on staging; no double order under concurrent retries | Load + concurrency test |
| Feed stale detection | Detect and mark stale within configured threshold + 1 s; UI reflects within 10 s p95 | Fault-injection test |
| AI explanation | First usable validated response p95 ≤ 20 s (T2), critic ≤ 60 s (T6); timeout produces UNAVAILABLE | Gateway metrics (staging/mock/live approved) |
| Offline resume | Stored chart opens without network in ≤ 2 s; outbox revalidation completes or resolves within 10 s after reconnect for normal queue size | Device test |
| Backtest reproducibility | 100% identical manifest hash/result on same inputs/code/seed | CI golden test |
| Backup restore | Restore verified within proposed RTO ≤ 4 h; RPO ≤ 15 min for core in production design | DR drill |
| Security | 0 critical/high unresolved vulnerabilities in release dependencies; 0 secrets detected; 0 live-order paths | SCA/secret scan/AT-19 |
| Accessibility | All 25 screens meet defined checks: contrast, 48dp targets, labels, table alternatives; automated + manual audit | UI/a11y audit |
| Availability (if cloud) | 99.5% monthly API availability target proposed; degraded offline remains functional | Monitoring/SLO |

## 11.5 Evidence, defect gates, and phase acceptance

### 11.5.1 Evidence bundle per acceptance scenario

1. Requirement/test IDs and scenario version.
2. Environment/build/commit/container digest.
3. Fixtures/datasets with hashes and licences.
4. Automated test log/assertions; screenshots/video or UI tree for UI scenarios; network/egress capture for boundary tests.
5. Database/ledger snapshots before/after; audit event excerpts.
6. Human reviewer/date for manual checks.
7. Pass/fail result with deviations and waiver (if any).

Evidence is stored in CI/test-management or an encrypted artifact store; it is not just a chat message or screenshot filename.

### 11.5.2 Defect severity and release gates

| Severity | Definition | Gate |
|---|---|---|
| **S0 Blocker** | Live execution path; risk veto bypass; ledger corruption; secret exposure; historical/replay integrity failure; audit chain break; data leak | Release and phase blocked; fix + regression + independent verification |
| **S1 Critical** | Duplicate orders under normal use; offline order executed without revalidation; broker mode isolation failure; provider failure causing fabricated decision; backup restore failure | Phase exit blocked; fix + regression |
| **S2 Major** | Missing required state/field; broken core UX flow; incorrect metric; provider adapter failure without fallback; accessibility blocker on core flow | Must be fixed or explicitly waived by owner before phase exit |
| **S3 Minor** | Cosmetic, non-critical copy, low-impact edge case | Track and schedule; may ship with owner approval |
| **S4 Suggestion** | Enhancement/idea | Backlog |

**Non-waivable gates:** S0 issues; no-live boundary failures; risk veto bypass; AT-19 failure; secret-in-APK/log; known live-order endpoint; silent historical rewrite. No schedule pressure may waive these.

### 11.5.3 Definition of Done for a requirement

A requirement is Done only when: design section exists; implementation is merged; tests exist and pass; acceptance evidence is attached; traceability matrix is updated; security/licence implications are checked; documentation/UI states match; any unresolved decision is recorded rather than silently defaulted. "Works on my machine" is not evidence.

## 11.6 P1 acceptance criteria for D11

- All 16 required test types are defined with scope and practices.
- All 26 mandatory scenarios include preconditions, input, expected behavior, failure behavior, evidence, and pass/fail criteria.
- Non-functional targets are measurable and marked proposed.
- Environments, CI gates, evidence bundles, defect severities, and release gates are defined.
- No test, pass, or implementation is claimed as completed in P1.
- AT-19, AT-10, AT-04, AT-20, AT-21, AT-16, and AT-24 are non-waivable quality gates.

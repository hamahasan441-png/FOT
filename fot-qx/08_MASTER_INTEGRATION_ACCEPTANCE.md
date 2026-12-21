# FOT QX — Consolidated master integration and acceptance gates

Status: PARTIAL IMPLEMENTATION, fresh integrated CI required. This is the single review branch for previously separate PR #28, #30 and #31 plus additional hardening. It is not a finished master plan or a signed APK. Source main: 8cf68eb27cc32343976dceb94a9548f65a7641d6. No main modifications or automatic merge.

## Engineering accountability

The owner requires these 20 engineering perspectives for every change. They are review responsibilities, not claims of 20 independent humans or agents.

| Responsibility | Required evidence before acceptance |
|---|---|
| 01 Chief Technology Officer | coherent product scope, dependencies and owner decisions |
| 02 Principal Software Architect | shared engines, API compatibility, preservation and migrations |
| 03 Principal AI Architect | 67 logical roles, typed contracts, actual orchestration and evidence |
| 04 Multi-Agent Systems Engineer | dependency DAG, scoped invocation, conflict/abstention, no duplicate votes |
| 05 Senior Android Engineer | Android standalone, lifecycle, persistence, Kotlin/Compose tests |
| 06 Quantitative Research Scientist | preregistered hypotheses, independent baseline, falsification |
| 07 Quantitative Developer | canonical deterministic execution and numerical parity |
| 08 Market Microstructure Scientist | source-specific trade/quote/book capability, no invented flow |
| 09 Algorithmic Strategy Engineer | immutable bounded DSL and valid rules, no automatic promotion |
| 10 Machine Learning Scientist | OOS baselines, calibration and degradation checks |
| 11 Causal Inference Scientist | assumptions, confounders, negative controls and no correlation-as-causation |
| 12 Financial Statistician | purging, embargo, all trials, PBO/DSR, sample-aware inference |
| 13 Data Engineering Architect | licensed data, integrity, as-of semantics, imports and coverage |
| 14 Knowledge Systems Architect | versioned evidence, negative knowledge, recoverable journal |
| 15 Risk & Execution Engineer | deterministic veto, fees/spread/slippage, simulated-only |
| 16 Principal UI/UX Designer | one chart, premium coherent V5 workspace, accessible semantics |
| 17 Performance Engineer | measured frame times, memory, battery and thermal budgets |
| 18 Security Architect | credential protection, network trust, strict data handling |
| 19 QA & Research Auditor | negative tests and independent review, no fake certification |
| 20 DevOps & Release Engineer | repeatable build, all CI, physical device, owner-controlled signing |

## Consolidated scope

- Reconciled historical market evidence, AI recipe discovery and persistent bounded discovery loop from PRs #28/#30/#31. Their original branches and reviews remain intact. Main controller's intervening PR #25 changes retained with an exact-context insertion.
- Cross-batch memory reuses persisted batch journals for same research scope (dataset fingerprint, selected range, costs, seed, research settings). Model/question/freeze time alone do not create novel evidence. Duplicate points to prior batch/attempt; no duplicate backtest. Changed premise is not blocked. Invalid/corrupt journal stops before external requests. Explicit mobile limit: 256 journals; do not silently omit older history.
- Only bounded recipe parameters and allowlisted development verdicts are feedback; no raw candles. Existing model selection, budget, gateway privacy and simulated-only policy preserved. Cross-batch dedup is exact, not semantic; journal is not a replacement for canonical scientific stores or an all-trials statistical correction.
- Scientific attribution review: mixed-variant walk-forward evaluates a selection procedure, not a fixed candidate against its baseline. For AI recipe specs only, the protocol now records an INCONCLUSIVE candidate-baseline comparison and withholds ACCEPTED attribution until matched candidate-specific evidence exists. Spec hash includes the new gate version only for AI recipes; legacy non-AI specs retain their original hash. Prior unmerged AI draft plans must be re-frozen under the new version rather than silently reuse results. This is an intentionally conservative interim gate, not a matched comparison implementation.
- Three added tests in this integration (two cross-batch and one attribution), in addition to prior branch tests. Authored, not certified until the integrated CI runs.

## Master plan status (not a completion percentage)

| Package | Source status | Required remaining acceptance |
|---|---|---|
| QX-00 | preliminary inventory and integration | full 67-role source/test/UI audit, independent review |
| QX-01 | 67 registry IDs, 9 market/decision core adapters on this branch | other roles, actual end-to-end routing, regression/device checks |
| QX-02 | exact model selection via existing gateway and read-only public model catalog | direct authenticated Android inference, owner-approved credential architecture, endpoint privacy and budget checks |
| QX-03 | selected historical catalog and integrity checks | calendar-aware gaps, full-year processing, provider rights, verified live |
| QX-04 | deterministic master evidence consistency boundary, preview and research controllers | full Master chat, multi-source evidence arbitration, task DAG |
| QX-05 | closed-bar market evidence, SNR, sweep, regime, fixed UTC session | remaining market/flow adapters, real trades and book feeds |
| QX-06 | existing V5 chart/overlays preserved | QX unified chart evidence commands and device UX |
| QX-07 | bounded 3-family AI recipes, sequential 1–3 attempts | wider validated grammar, indicator/formula/template generation, evolution |
| QX-08 | shared protocol, frozen range, scientific gate | candidate-specific matched OOS, protected final holdout, all-trial correction |
| QX-09 | local frozen plans, batch journal and scoped cross-batch dedup | true exact-step resume, durable scheduler, semantic knowledge |
| QX-10 | existing quant foundations reused | advanced causal, predictive, counterfactual and calibration validation |
| QX-11 | existing CI retained | fresh integrated CI, actual provider/data/physical-device testing and signed release |

Never label the entire plan complete, live data verified, or a strategy profitable based on source presence or CI alone. Existing V5 decisions remain authoritative; preserve no-real-order policy and no screenshot tests. Only the owner approves promotion/release. 

## QX-04/05 follow-up — master evidence boundary

- Added `QxMasterCoordinator`, which invokes the existing canonical analysis engine and checks report identity, role scope against the registry dependency closure, duplicate/missing roles, method/schema, common evidence time/fingerprint, required data availability and deterministic risk/directional agreement. Rejected consistency checks give WAIT; blocked data remains NO_DATA. This is a local consistency check, not independent source authentication, calibrated forecast, or full task DAG.
- Existing analysis panel displays the reviewed verdict, audit state, requested available roles, unwired roles and directional evidence group count. All directional observations from the same closed OHLC window count as at most one group, not independent votes. Rejected role content is not displayed as accepted evidence.
- B09 Temporal & Session is connected to the existing MarketObserver fixed UTC session observation. This is a descriptive heuristic, not a DST-aware exchange calendar or seasonal prediction. Nine source-wired adapters, 58 not yet wired to this registry. No other brain is marked complete.
- Four new master audit tests authored and existing role-count tests adjusted. CI/device results for this revision pending. No new external provider calls, order authorization, route replacement or automatic promotion. Full Master conversation and cross-source orchestration remain pending.

## QX-02 follow-up — direct public model catalog

- Added bounded HTTPS-only public OpenRouter model metadata fetch at the fixed /api/v1/models endpoint (documented public catalog). No credential, market data, prompt or completion is sent. No redirects, retries, arbitrary URL or automatic routing. Explicit user refresh and exact model selection in the existing Research panel. Displays source-listed context, per-token price and structured-output metadata. Duplicate and ambiguous model IDs and dynamic OpenRouter router aliases excluded. Missing prices remain unknown, not zero.
- Public metadata does not verify authenticated access, account balance, actual endpoint privacy, final price or successful inference. It is not injected into the existing gateway capability registry; does not bypass gateway model/risk/privacy/budget gates. Existing gateway and all legacy behavior retained. Four parser/contract tests authored; no real provider inference or Android device verification.
- Existing D13-06/07/08 register and earlier security specifications prohibit provider credentials in the APK and require owner decisions. The user's standalone target implies eventual user-entered BYO credentials, not shipped secrets. The direct credential and inference path still needs an explicit reconciled policy decision, Keystore storage and no-backup handling, exact provider selection, real endpoint privacy verification and bounded budget before activation. No weakening of existing controls in this revision.
- Official API reference: https://openrouter.ai/docs/quickstart ; https://openrouter.ai/collections ; https://openrouter.ai/blog/insights/zero-data-retention/ .

## PR #32/#33 reconciliation

Latest main: 5da4732ed4caf3ca4c32b26ae95a73f98a198c4c. Both earlier branch histories retained as merge parents. Preserved PR #32 engineering charter, recovery visibility, valid-recipe eligibility and both unique regression cases. Added a narrow Phase 2 URL guard exception for the single fixed credential-free public model catalog endpoint in its one source file only; no host-wide exemption or cleartext allowance. Previous PR #33 failure was the endpoint guard; PR #32 packaging failure root cause remains undetermined, stacktrace and resource diagnostics retained. New integrated CI required; no main merge or release claim.

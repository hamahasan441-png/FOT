# 05 — Memory V2, Tools V2 and External AI Boundary (W9, W4, W10)

## 1. Research Memory V2 (W9)

Existing `ResearchMemoryStore` in `core/p23/.../agent/RunCards.kt` was extended; no second memory database was created.

- **Categories (8)**: `VERIFIED_FINDING`, `REJECTED_HYPOTHESIS`, `INCONCLUSIVE_EXPERIMENT`, `FAILED_EXPERIMENT`, `UNTESTED_ASSUMPTION`, `KNOWN_DATA_LIMITATION`, `REGIME_SPECIFIC_FINDING`, `STRATEGY_VERSION_HISTORY`. Existing categories and serialized names are preserved; four new enum values were added and legacy branching in `MasterTrader.kt` handles them without changing legacy behavior.
- **Record contract**: existing fields (`id`, `runId`, `category`, `statement`, `evidenceRefs`, `limitations`, `uncertaintyNote`, `recordedAtMs`, `runCardReferences`, `datasetFingerprint`, `strategyVersion`, `regime`, `symbol`, `timeframe`, `confidenceSemantics`, `qualityState`, `verificationState`, `invalidationConditions`) plus aliases `memoryId`, `summary`, `evidenceReferences`, `createdAtMs` for the V4 contract. Defaulted V4 fields preserve schema v1 compatibility.
- **Retrieval**: bounded `query(MemoryQuery)` filters by text (case-insensitive terms across statement/evidence/limitations/invalidation), category, symbol, timeframe, regime, strategy version, verification state, date range and limit (clamped 1..100). UI Memory Explorer has category, strategy, symbol, timeframe, regime, validation-state rows and a text box, all backed by this query over persisted records; clear-filters resets all dimensions.
- **Integrity**: `verifyIntegrity()` checks Run Card hash/storage validity, that every referenced Run Card exists and is valid, and that verified findings reference a COMPLETED verified card. `record()` rejects:
  - `VERIFIED_FINDING` without a valid stored COMPLETED Run Card (`VERIFIED_WITHOUT_RUN_CARD`);
  - any non-VERIFIED category claiming `VERIFIED_BY_RUN_CARD` or verification states incompatible with category (`VERIFICATION_STATE_CONFLICT`).
  Run Card references on other categories are resolved and flagged by `verifyIntegrity` if tampered.
- **Coordinator behavior**: records KNOWN_DATA_LIMITATION on synthetic cycles/data-quality abstain, REJECTED_HYPOTHESIS on accepted rejection paths, INCONCLUSIVE_EXPERIMENT when accepted/non-verified, FAILED_EXPERIMENT when no card/experiment failed, VERIFIED_FINDING only when non-synthetic, COMPLETED card stored, experiment accepted, critic accepted for further testing, and spec valid (still research-only, never production approval). Verification states mapped explicitly (`VERIFIED_BY_RUN_CARD`, `INCONCLUSIVE`, `REJECTED`, `OBSERVED_FAILURE`, `KNOWN_LIMITATION`, `REGIME_SCOPED`, `UNTESTED`, `HISTORY_REFERENCE`).
- **Tests**: `memory_v2_categories_filter_integrity_persistence_and_verified_guard` (categories, filters, limits, integrity, persistence reload, legacy schema defaults, verified guards, tampered reference detection); controller test filters by all five dimensions and text; UI test renders entries and filter rows. Legacy `AgentToolRegistryTest` memory tests pass unchanged.

## 2. Tool Registry V2 and specialist contracts (W4/W13)

- Existing 24 typed tools (`AgentToolCatalog.all`) and 9 specialists (`AgentSkills.all`) unchanged in count and identity; tests assert 24 tools, 9 specialists, no unrestricted shell/SQL/arbitrary tool names, paper request only allowed to `paper_trading_operator`.
- Every skill now exposes defaulted `inputContract`, `outputContract`, `timeoutMs`, `resourceLimits`, `failureBehavior`, `auditRequirements` in addition to mission, tool names, permissions and required evidence. All existing skill call sites compile unchanged.
- `AgentToolRegistry.invoke` with `ToolExecutionContext.enforceAgentAllowlist = true` (used by V4 coordinator specialist tool calls) enforces:
  - unknown agent → `UNKNOWN_SPECIALIST`;
  - tool not in that specialist's allowlist → `TOOL_NOT_ALLOWED_FOR_SPECIALIST` (category `AUTHORIZATION`);
  - permission denial, input validation, unknown tool, input-size limits, bar/record limits, timeout, cooperative cancellation and audit remain enforced by the existing registry.
  - Default `enforceAgentAllowlist = false` preserves all existing callers; a test verifies legacy behavior.
- `capabilityReport(...)` exposes all seven required states: `AVAILABLE`, `CONFIGURED`, `NOT_CONFIGURED`, `UNSUPPORTED`, `DISABLED`, `DEGRADED`, `FAILED`, plus registered, executorConnected, detail, requiredPermission, side effect, idempotency, timeout, audit requirement, supported sources, input field count, simulation-only and failure behavior.
- P23Facade reports real runtime capability states: `GetMarketSnapshot`, `InspectRiskPolicy`, etc. available through connected local executors; `InspectSpread`, `GetOrderBook`, `RunBacktest`, `RunVectorBTResearch` etc. NOT_CONFIGURED when their executor/source is not connected. Registration is never equated with availability. V4 cycle invokes spread/order book only when truthful outcomes can be returned (`NOT_CONFIGURED` recorded as a tool outcome, not fabricated data).
- Tests: `tool_allowlist_enforcement_and_capability_states_are_truthful`; cycle test asserts tool invocations include GetMarketSnapshot OK and InspectSpread NOT_CONFIGURED; capabilities count 24 with expected states; existing `AgentToolRegistryTest` regression passes.

## 3. External AI boundary (W10)

- Existing `P23Facade` gateway configure/health/models/execute, `ModelRouter`, budget/audit and privacy layer are reused. No new provider abstraction was added.
- `V4AiAssistService` exposes:
  - task kinds limited to assist roles (research question generation, hypothesis drafting, alternative explanations, critic suggestions, summaries, documentation, NL explanations); `MAIN_REASONING` is explicitly not configured for external AI and warns that deterministic engines are authoritative;
  - `boundary(taskKind, untrustedText)` returning `toolCallsAllowed=false`, `authoritativeForDecision=false`, truncation flag and prompt-injection marker list;
  - `optionalAssist(...)`: validates structured fields first (`VALIDATION_FAILED` if empty), then uses existing gateway only if configured; with no configured gateway returns `NOT_CONFIGURED`, `usedExternalModel=false`, `modelId=null`, `contentJson=null`, warning that deterministic FOT engines remain authoritative; never invents model output/confidence; provider failures return explicit failure status.
- V4 cycle does not depend on external AI; critic and reasoning are deterministic (`independentDeterministic=true`, `usedExternalModel=false`, `modelConfidence=null`, `productionApprovalGranted=false`). No external AI output can approve risk, size, execute or override a decision.
- Security: untrusted text is truncated/marked; no tool calling API is provided to the assist service; model identity is only returned when an actual configured gateway response provides it; guard script verifies no CONNECTED/VERIFIED claims in V4 sources.
- Tests: offline NOT_CONFIGURED outcome, boundary flags/injection/truncation, structured validation failure, MAIN_REASONING warning, cycle critic determinism and null model confidence.
- Remaining limitation: configured live provider path is NOT TESTED because OpenRouter/gateway are NOT CONFIGURED in this environment; prompt-injection tests use deterministic local strings.

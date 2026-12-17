# 13 — AI and Gateway Audit

V3 adds no external AI call and no fake AI output. Existing deterministic/AI boundaries and gateway code were preserved.

## 1. AI cognitive layer and drafts

- Existing deterministic AI roles (`core/autonomous/ai`, `core/p23/ai`, `core/p23/agent`) remain labelled deterministic; external provider (OpenRouter) is **NOT CONFIGURED** in this environment. `QuantOsScreen` honesty strip states "External AI: NOT CONFIGURED · Live data: NOT CONFIGURED"; `P23ControllerTest` asserts gateway/OpenRouter status is `NOT_CONFIGURED` and no external component is `CONNECTED`/`VERIFIED`.
- Template AI drafts (`AiTemplateDraft` via `TemplateOsService.storeAiDraft`) remain isolated; `UnifiedTemplateRegistry` `TemplateOsAdapter` exposes them as `lifecycle = DRAFT`, `isAiDraft = true`; activation is refused until approved. `approveV3Draft(id, confirmed)` requires explicit confirmation (`CONFIRMATION_REQUIRED` otherwise), calls existing `TemplateOsService.applyAiDraft` to create a NEW user template, and never overwrites existing templates. `discardV3Draft` removes the draft.
- V3 resolver never uses an LLM; it is deterministic rule/evidence scoring. Its output says score is not probability of profit and `UNKNOWN` when evidence is insufficient.
- Deterministic fallback is not presented as external model output; provider status is separate (`statusLabel`, `IntegrationStatus`).

## 2. Gateway boundary (P2.3.1, unchanged by V3)

Existing `services/gateway` controls verified by prior P2.3.1 tests and guards (re-run guard scripts pass; full gateway test suite NOT re-run in V3 session):

- Fail-closed startup (`GatewayStartupGuard`): remote bind requires auth token; loopback without token requires explicit opt-in.
- Constant-time token comparison, request size limits, timeouts, bounded executor/queue, per-client token-bucket rate limit with bounded map, hashed client keys, structured logs.
- SSRF guard: HTTPS only (plain loopback HTTP only in explicit test mode), rejects URL credentials, blocks metadata/loopback/private/link-local/CGNAT/reserved for literal and DNS-resolved addresses, optional host allow-list.
- `SecretRedactor` removes explicit secrets, Bearer tokens, `sk-` keys and `api_key/token/secret/password=` patterns; no OpenRouter key is present in Android app/feature/core P2.3 sources (phase23 `no-openrouter-key-in-app` and `status-and-secret-boundary` guards PASS).
- Android `P23Facade` gateway configuration rejects insecure remote HTTP; optional gateway token is held in memory only and never persisted. `P23ControllerTest.gatewayConfigurationRejectsInsecureRemoteHttpPersistsUrlOnlyAndHoldsTokenInMemory` (re-run in V3 session) scans the app files directory and confirms no token leak; unreachable loopback health produces honest failure and `UNAVAILABLE` status.

## 3. V3 security interactions with AI/templates

- Malformed import JSON fails closed; IDs/duplicate checks prevent overwriting; built-ins are read-only through registry (`BUILTIN_READ_ONLY`); AI drafts are isolated from native `ChartTemplateRepository` and active chart state.
- Registry writes only its own metadata file `p2.2/v3/template_metadata.properties`; Template OS and ChartTemplate files remain owned by native services.
- No network calls exist in V3 core or controller additions; no credentials/endpoints added.
- V3 UI messages say "never silently applies", "existing templates and paper records were preserved", and do not display an exact standalone "LIVE" label (UI test asserts `onAllNodesWithText("LIVE", substring = false)` is empty on phone layout).

## 4. Provider status (actual, not claimed live)

| Component | Status | Evidence |
|---|---|---|
| OpenRouter | NOT CONFIGURED | `P23ControllerTest.tenDestinationsIncludeResearchDataAndStatusesAreHonest`; no key in environment/source |
| AI gateway service | NOT CONFIGURED / local only | `index` gateway config test; connectivity not tested |
| External model result | None | Deterministic AI draft generation only; no network |
| Dukascopy | BLOCKED | license gate in phase23 guard/service tests |
| JForex live | BLOCKED | env-gated read-only adapter, no SDK jar/credentials |
| Bitfinex live | NOT CONFIGURED | public-only adapter; no live account/keys |
| VectorBT real parity | INCONCLUSIVE / NOT TESTED | worker unit tests baseline only |

## 5. Tests and guards

- `python3 tools/phase2/scan_phase2.py` (6/6), `phase21` (8/8), `phase22` (7/7), `phase23` (9/9) → PASS; includes secret-scan, no-openrouter-key-in-app, status-and-secret-boundary, ui-honesty.
- `V3IntelligenceTest` registry AI-draft approval tests and `V3IntelligenceUiTest.v3AiDraftLifecycleNeedsExplicitApprovalAndNeverOverwritesExistingTemplates` → PASS.
- `P23ControllerTest` → PASS in V3 session (see 15).
- Not tested in V3: live gateway deployment, real OpenRouter request, penetration/dynamic audit, Android instrumentation. No external AI connectivity is claimed.

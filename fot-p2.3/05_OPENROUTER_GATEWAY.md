# FOT P2.3 — OpenRouter AI Gateway

Reference: `https://openrouter.ai/developers` and OpenRouter API docs (`/api/v1/models`, `/api/v1/models/:author/:slug/endpoints`, `/api/v1/chat/completions`). Model IDs are never hardcoded.

## 1. Components

- Server-side service `:services:gateway` (`services/gateway/src/main/kotlin/com/fot/services/gateway`):
  - `OpenRouterClient.kt` — OkHttp client for dynamic model discovery, endpoint privacy enrichment, `/endpoints/zdr` checks, structured-output chat completion and `/key`-style usage where supported. No hardcoded model IDs.
  - `GatewayService.kt` — orchestrates discovery cache, capability registry, routing, budget checks, bounded retries, provider fallback, structured output validation, cost recording and audit.
  - `GatewayHttpServer.kt` — JDK `HttpServer` endpoints: `GET /health`, `GET /v1/models`, `POST /v1/execute`. Optional bearer token (`FOT_GATEWAY_TOKEN`) protects requests; request body size is bounded; unknown paths return 404 JSON errors.
  - `Main.kt` — reads configuration from environment only; starts with no external network call and logs no secrets.
- Core contracts `:core:p23/ai`:
  - `AiExecutionRequest`/`AiExecutionResult`, `AiTaskKind` (MAIN_REASONING, INDEPENDENT_CRITICISM, CHART_INTERPRETATION, QUANT_RESEARCH_SUPPORT, SECONDARY_VERIFICATION), `ModelCapability`, `ModelCapabilityRegistry`, `ModelRouter`, `ModelExecutionPolicy`, `ProviderHealthMonitor`, `RequestBudget`/`BudgetPolicy`, `TokenCostMonitor`, `StructuredOutputValidator`, `AiAuditSink`/`InMemoryAiAuditSink`, `PrivacyApplied`, `RemoteCallResult`.
  - `GatewayTransport.kt`: `AiGatewayClient`, `NotConfiguredGatewayClient`, `P23GatewayHttpClient` (Android-compatible HTTP client contract). The app never holds an OpenRouter key.
- Android facade: `P23Facade.configureGateway(baseUrl, token?)` persists only the gateway URL in `p23_config.json`; the optional gateway token is held in memory and cleared on restart or clear. `refreshGatewayHealth()`, `refreshModels()`, `executeGateway()` map HTTP outcomes to honest statuses.

## 2. Configuration and secrets boundary

Gateway environment variables (server-side):
- `OPENROUTER_API_KEY` — secret; absent means all calls return NOT_CONFIGURED. Never embedded in APKs, config files, docs, logs or Git.
- `FOT_GATEWAY_TOKEN` — optional client bearer token. Although the gateway itself needs environment configuration, the Android app stores only the URL; a token typed in the app stays in memory only.
- `FOT_GATEWAY_HOST` (default `127.0.0.1`), `FOT_GATEWAY_PORT` (default `8787`).
- `FOT_OPENROUTER_BASE_URL` (default `https://openrouter.ai/api/v1`; only `https://` accepted by `Main.kt`).
- `FOT_GATEWAY_MAX_REQUESTS` (default 60), `FOT_GATEWAY_MAX_COST_USD` (default 1.0) bound the budget window.

Android gateway URLs: `P23GatewayHttpClient.validateBaseUrl` requires HTTPS for remote hosts and accepts HTTP only for loopback (`127.0.0.1`, `localhost`, `::1`) for local testing. The UI labels fields to prevent pasting an OpenRouter key into the app.

## 3. Routing and failure behavior

- Model routing selects a model per task kind by capability, budget, latency and availability. Not every model is called for every task.
- Dynamic discovery builds the capability registry from `/models`; endpoint metadata enriches privacy support and pricing. Missing/unknown capability metadata does not default to allowed.
- Fallback uses the OpenRouter `models` array only when policy allows it; a fallback result is explicitly labeled `FALLBACK_USED`.
- Bounded retries apply to transient failures (HTTP 408, 429, 5xx and transient timeouts) up to `maxRetries`, honoring bounded `Retry-After`. Authentication, credit and malformed-request errors are not retried.
- Timeouts map to `TIMEOUT`; rate limiting maps to `RATE_LIMITED`; auth maps to `AUTH_FAILED`; missing key maps to `NOT_CONFIGURED`; malformed structured output maps to `VALIDATION_FAILED`; exhausted request/cost budget maps to `BUDGET_EXCEEDED`.
- A model outage never crashes the chart or disables the deterministic Risk Engine. AI output is validated and cannot execute orders or change risk policy.

## 4. Privacy controls (fail-closed)

- `PrivacyPolicy` can request `data_collection="deny"` and `zdr=true`.
- The gateway sends those fields only after verifying endpoint support from explicit endpoint metadata markers (for example `data_collection: "deny"`, `zero_data_retention: true` / `zdr: true`) or `/endpoints/zdr` evidence. Otherwise support remains null (`endpointSupportsDataCollectionDeny != true` or `endpointSupportsZdr != true`) and the endpoint is excluded for protected tasks.
- `PrivacyApplied` records requested vs applied flags and verified endpoint support. No EU data residency claim is made because no contractual and technical residency evidence exists.
- Data minimization: only task messages and bounded context are sent; user secrets and unnecessary personal information are excluded.

## 5. Status semantics and verification

- Gateway HTTP health success marks `ai.gateway` CONNECTED with live evidence and evidence ref. OpenRouter stays `CONFIGURED` / `NOT_TESTED` until an actual model execution succeeds over HTTPS. Loopback tests never mark OpenRouter connected.
- Implementation-time tests: `:services:gateway:test` — 10 tests pass using OkHttp MockWebServer/local HTTP mocks (dynamic discovery, endpoint privacy enrichment, structured schema, fallback labeling, bounded retries, non-retry auth/credit, timeout mapping, budget exhaustion, malformed output, HTTP auth/body limits, core gateway HTTP client contract). `:core:p23:test` includes AI core tests (privacy, routing, budget, cost, validation, audit, status downgrade).
- Live status: OpenRouter and gateway are NOT CONFIGURED in this delivery. No live OpenRouter call is claimed. Deployment of the gateway, secret injection and an authorized live integration test remain operator steps after owner approval.

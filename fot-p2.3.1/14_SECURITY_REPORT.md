# Security Report (P2.3.1)

## Secret handling and configuration

- No API keys, tokens, passwords, account IDs, license keys or PINs are committed. Gateway/OAuth model credentials live only in gateway deployment env; Android holds no OpenRouter key (optional gateway configured from UI with token kept out of persistence; existing tests verify token is not persisted).
- JForex credentials are read only from environment variables (`FOT_JFOREX_ACCOUNT_ID`, `FOT_JFOREX_PASSWORD`, `FOT_JFOREX_PIN`); summaries/reasons never include values (test verifies redaction).
- Gateway `SecretRedactor` removes explicit secrets, Bearer tokens, `sk-` keys and `api_key/token/secret/password=` patterns from logs/errors.
- No live brokerage SDK/dependency; no order/withdrawal/private-key capability anywhere in the new code. Paper tickets are local simulated intent records marked “NO BROKER ORDER”.

## Gateway controls (services/gateway)

- Remote bind requires authentication token; loopback without token requires explicit opt-in; fail-closed startup validation (`GatewayStartupGuard`).
- Constant-time token comparison, request body-size limits, request timeouts, bounded executor/queue, per-client token-bucket rate limiter with bounded bucket map, opaque client key hashing, structured access logs.
- SSRF guard: HTTPS only (plain loopback HTTP only in explicit test mode), URL credentials rejected, metadata/loopback/private/link-local/CGNAT/reserved blocked for literal and DNS-resolved addresses, optional host allow-list. New tests cover these cases.
- OpenRouter secrets never logged; upstream privacy flags checked before calls.

## ToolRegistry safeguards

- Permission-checked typed registry; unknown tools rejected; input schema validation; input/bar/output bounds; real timeout; cooperative cancellation; bounded pool; saturation explicit; late results discarded; late mutations blocked after timeout/cancellation; audit entries and redacted failure messages.
- `ToolRegistryHardeningTest` verifies timeout token cancellation + late mutation block, caller cancellation, saturation/recovery and pre-cancelled non-execution.

## Risk engine final authority

- `RiskContextEvaluator` fail-closed: missing/stale/unknown info never PASS; non-simulation context/account BLOCKED; UNKNOWN/WARNING/BLOCKED never approve paper entries; deterministic `RiskEngine` is authoritative.
- Strategy and Master Trader require `ENTER_PAPER` + Risk PASS; Master Trader additionally fails closed if the institutional decision is absent or not `ENTER_PAPER`. AI cannot bypass these gates; external AI is optional and NOT CONFIGURED.
- Tests: `RiskContextHardeningTest`, `MasterTraderTest`, `InstitutionalStrategyResearchTest` (risk veto scenarios), paper ticket fail-closed controller test.

## Data integrity and false-claim prevention

- Provenance preserved on all events/snapshots; synthetic data labelled SYNTHETIC/DEGRADED; OHLCV footprint labelled approximation; Forex proxy mode labelled; missing DOM/heatmap/T&S never fabricated; phase guards confirm synthetic feed honesty and no unsupported live labels (no exact standalone LIVE label in new UI; source scan passes).
- Dukascopy network access hard-gated by license confirmation; JForex adapter read-only, feature-flagged, no SDK jar, no bypass.
- Bitfinex adapter public-only surface enforced by Go test.

## Verification commands run

- `python3 tools/phase2/scan_phase2.py`, `phase21`, `phase22`, `phase23` → all PASS (exit 0).
- `GatewaySecurityHardeningTest` + existing `GatewayServiceTest` → 14 tests pass.
- `ToolRegistryHardeningTest` (4), `RiskContextHardeningTest` (2), `JForexAdapterTest` (4) → pass.
- No dynamic security audit/penetration test, no Android instrumentation/security test and no live endpoint security assessment were performed (NOT TESTED).

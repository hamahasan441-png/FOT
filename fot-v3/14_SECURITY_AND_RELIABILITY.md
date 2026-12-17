# 14 — Security and Reliability

Scope: V3 additions plus preservation of existing P2.3/P2.3.1 security boundaries. No credentials, endpoints, broker SDKs or live execution paths were added.

## 1. V3 threat model and controls

| Threat | Control in V3 code | Verification |
|---|---|---|
| Malicious/invalid template import | `UnifiedTemplateRegistry.importTemplate` delegates JSON parse/validation/migration to existing `TemplateOsService.importTemplate`; malformed JSON returns `TemplateOutcome.Error`; duplicate IDs rejected; duplicates use unique user IDs; existing templates never overwritten | `V3IntelligenceTest.registryPreserves...` invalid import error; `V3IntelligenceUiTest` invalid import leaves catalog size unchanged and message starts `Import failed:` |
| Overwriting built-ins or user templates | Built-in edit rejected `BUILTIN_READ_ONLY`; create/duplicate/apply AI draft always produce new user template | Registry test, `v3AiDraftLifecycleNeedsExplicitApprovalAndNeverOverwritesExistingTemplates` ("Personal Guard" description unchanged) |
| Silent activation / AI injection | Resolver `autoApplied = false`, `explicitConfirmationRequired = true`; activation requires `confirmed = true`; AI draft activation refused until explicit approval; institutional preset activation returns explanation, no chart change | `resolverIsExplainable...`, UI resolver/activation/institutional/draft tests |
| Fabricated market/evidence claims | `StreamState` never promotes synthetic to LIVE; cross-engine marks OHLCV approximation/missing DOM/missing trade events; footprint/proxy modes labelled; confidence semantics "not probability of profit"; no exact standalone `LIVE` label in new Studio | `streamStateNeverPromotes...`, `crossEngine...`, `profileAB...`, phone UI test no exact LIVE, guard phase23 `ui-honesty` |
| Secret leakage | V3 adds no secrets/keys/tokens/network calls; V3 metadata file stores only archived IDs/version; existing gateway token remains memory-only; scan guards scan production sources/resources/workflows | `scan_phase2.py` secret-scan PASS; phase23 `secret-scan`, `no-openrouter-key-in-app`, `status-and-secret-boundary` PASS; `P23ControllerTest` token scan |
| Uncontrolled file path/storage | V3 registry metadata uses fixed own path `v3/template_metadata.properties` under app `p2.2` dir; native stores own their files; load failure records `lastLoadWarning` and continues with empty archive metadata | `registryPreserves...` restart persistence; existing P2.2 store tests |
| Risk/AI bypass | Risk BLOCKED forced to BLOCKED outcome; AI drafts isolated; Master Trader/Risk unchanged; research never promotes | `crossEngine...`, `v3ResearchManifest...`, `P23ControllerTest`, P2.3.1 `RiskContextHardeningTest`/`MasterTraderTest` baseline |
| Concurrent/overlapping UI actions | `QuantOsScreen.runAction` uses `AtomicBoolean actionInFlight`, off-main `Dispatchers.Default`, busy state; overlapping actions rejected; errors reported via `reportActionError` | UI/controller tests; code inspection. Blocking core loops are not cooperatively cancellable (documented limitation). |

## 2. Existing gateway/security controls preserved (P2.3.1 baseline)

- `services/gateway`: fail-closed startup (`GatewayStartupGuard`), remote bind requires auth token, loopback without token explicit opt-in, constant-time token compare, body size limit, timeouts, bounded executor/queue, per-client token-bucket rate limit with bounded map, hashed client keys, SSRF guard (HTTPS only; rejects credentials; blocks metadata/loopback/private/link-local/CGNAT/reserved literal and DNS-resolved; optional host allowlist), `SecretRedactor` for logs/errors.
- Android gateway config: insecure remote HTTP rejected; optional gateway token held in memory only, not persisted; unreachable health returns honest failure/`UNAVAILABLE` (`P23ControllerTest`, re-run 5/5 pass).
- JForex credentials only from env variables, redacted; no SDK jar; read-only; no order API. Dukascopy license gate; Bitfinex public-only adapter. Guards confirm no broker/live SDK coordinates or order-execution entry points.

## 3. Reliability behavior

- **Persistence**: native template/user/version/draft/paper/research stores untouched; V3 archive metadata is additive and optional; registry restart test verifies persisted archive flag and native user template survive reconstruction.
- **Error handling**: template operations return `TemplateOutcome.Error` with codes; invalid imports fail closed; resolver degrades to `UNKNOWN`; research returns `INCONCLUSIVE`/`INSUFFICIENT_DATA`/`BLOCKED` instead of throwing; controller research wraps `runCatching` and publishes failure message; profile missing inputs yield `UNKNOWN`/warnings; structure events carry explicit confirmation/invalidation.
- **Process restart**: covered for V3 registry; existing P2.2/P2.3.1 stores have restart/load tests baseline.
- **Cancellation**: existing ToolRegistry timeout/cancellation baseline; V3 research runs off main thread but its blocking core loop cannot be cancelled mid-run (documented). UI action guard resets in `finally`.
- **Offline**: all V3 features work offline with local data/files; build/test run with Gradle `--offline`; no network required.

## 4. Verification commands and results

- `python3 tools/phase2/scan_phase2.py` → PASS 6/0 (secret-scan, tls/endpoints, no-live-broker-dependencies, d13 decisions, manifest backup/network, spike offline).
- `python3 tools/phase21/scan_phase21.py` → PASS 8/0 (no-live-trading, live-label gating, etc.).
- `python3 tools/phase22/scan_phase22.py` → PASS 7/0 (honesty/safety, no placeholders).
- `python3 tools/phase23/scan_phase23.py` → PASS 9/0 (secret-scan, no-live-execution, status/secret boundary, no OpenRouter key in app, UI honesty, service guards, required files).
- Artifact verifiers phase2/21/22/23 → PASS.
- `P23ControllerTest` 5/5 PASS; V3 tests include token/import/confirmation/no-leak assertions; `:app:assembleDebug --offline` success.

## 5. Security limitations (not tested / not configured)

- No dynamic penetration test, live gateway deployment assessment, Android instrumentation/security test, or rate-limit/SSRF test against a deployed endpoint in V3. Existing gateway tests from P2.3.1 were not re-run in V3 session.
- No physical-device secure-storage/biometric/screenshot verification; **NOT TESTED**.
- R8/minify **NOT CONFIGURED**; release unsigned; no release security build in V3.
- Real external provider credentials are not configured; no live data security assessment.

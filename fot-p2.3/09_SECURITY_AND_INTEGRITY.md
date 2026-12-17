# FOT P2.3 — Security and Integrity

## 1. Security boundary and threat model

Protected assets: OpenRouter API key, optional gateway token, user chart/template/learning/paper data, strategy and Run Card integrity, and the no-real-money boundary.

Threats considered:
- Secret leakage through APK resources, Git history, logs, docs, error messages or crash output.
- Unauthorized gateway use from a device or network client.
- Malicious or malformed LLM output attempting to trigger actions, inject tools or change risk policy.
- Prompt/context data over-sharing to external models or endpoints without verified privacy support.
- Untrusted provider payloads (corrupt BI5, malformed Bitfinex REST/WS frames, partial/crossed books, duplicate/out-of-order data).
- Unbounded requests, retries, downloads, channel subscriptions, agent loops or research concurrency.
- Corrupt or tampered local files (Run Cards, research memory, P2.3 config).
- Attempt to add a broker/live order path silently.
- False confidence or fabricated connection states in UI/status registries.

## 2. Enforced controls

Secrets:
- OpenRouter API key is read only by `:services:gateway` `Main.kt` from server environment (`System.getenv("OPENROUTER_API_KEY")`). It never appears in Android, core or feature sources. `P23Screens.kt` explicitly tells users never to paste an OpenRouter key into the app.
- Android app persists only the gateway URL. The optional gateway bearer token is held in memory (`P23Facade.gatewayTokenHeldInMemory`) and is cleared on restart or when the gateway is cleared. Tests verify the token string is not present under the persisted P2.3 directory.
- Remote gateway URLs must be HTTPS; plain HTTP is accepted only for loopback test hosts (`127.0.0.1`, `localhost`, `::1`).
- Gateway supports an optional client bearer token (`FOT_GATEWAY_TOKEN`), bounded request body size, 404 for unknown paths and no secret logging.

LLM and tool safety:
- Tools are fixed, typed and permission-checked with input validation, timeouts, resource limits and audit. No shell, SQL, arbitrary code or unrestricted file tool exists.
- LLM output is structured-validated before use; models cannot execute actions or bypass the Risk Engine. Tool requests for paper entries still pass the deterministic Risk Engine and user paper enablement.
- Privacy flags `data_collection=deny` and `zdr=true` are sent only when verified endpoint support exists; otherwise the endpoint is excluded fail-closed. No EU residency claim is made.

Network and parser bounds:
- Gateway retries are bounded; auth/credit errors are non-retryable; request and cost budgets are finite; timeouts map to typed failures.
- Dukascopy chunk size, chunk count and attempts are bounded; network access is license-gated; S3/Parquet optional dependencies fail explicitly when absent.
- Bitfinex public adapter limits channels to 25, allows only public channels, rejects partial/crossed books and resets depth on reconnect. No API key or private endpoint exists.
- VectorBT worker runs in an isolated Python process with JSON stdin/stdout, mock determinism and explicit UNSUPPORTED/INCONCLUSIVE labels; it is not embedded in Android.

## 3. Integrity Guardian (embedded, no separate service)

The P2.2.2.1 Integrity Guardian doctrine is applied as mandatory design. Assessment (`IntegrityGuardian.assessSeparateGuardian()`): a separate Guardian microservice is **not justified** for this architecture; controls live close to persistence and evidence. Controls implemented:
- Atomic file writes (temporary file + fsync + replace) via `P23JsonStore` and ingestor JSON/CSV writes.
- Recovery backups before overwrite, schema/version validation, corrupt-file quarantine, timestamped corrupt copies preserved.
- Safe rollback to a verified backup requires explicit human authorization phrase `RESTORE VERIFIED BACKUP`; rollback records evidence and preserves previous state for inspection.
- Run Card SHA-256 hash verification detects tampering. Research Memory rejects verified findings without a valid stored completed Run Card and evidence. VectorBT dataset fingerprints bind results to data/configuration.
- `IntegrityGuardian` emits audit entries. A hash match proves byte identity only, never business-logic correctness; docs and UI do not overclaim it.
- Uncertain/corrupt user data is never automatically deleted. A failed persistence never shows a success state (configure/save/toggle methods surface failures and warnings).

## 4. Status honesty and guard scans

- `StatusRegistry` requires `liveEvidence == true` and a non-blank `evidenceRef` for CONNECTED and VERIFIED; otherwise it records/downgrades to a non-connected state.
- `P23Facade.seedStatuses()` seeds none as CONNECTED or VERIFIED. Gateway HTTP health can mark `ai.gateway` CONNECTED with live evidence, while `ai.openrouter` stays non-connected until a real model call succeeds.
- Android UI (`P23Screens.kt`) contains no exact standalone "LIVE" label and shows NOT CONFIGURED / BLOCKED / IMPLEMENTED / memory-only / simulated-only wording. It never displays a fabricated connection state.
- Guards: `tools/phase22/scan_phase22.py` (P2.2 invariants) and `tools/phase23/scan_phase23.py` (secrets, forbidden order/private endpoints, status evidence, key boundary, UI honesty, service guards, docs/workflow, no placeholders). Both pass at implementation time.

## 5. Security findings and residual risks

- No secret, key, token or private-key material was found in P2.3 production sources, services, Gradle files or workflows by guard scans (no live key was ever supplied).
- 20 D13 decisions remain UNDECIDED; no live broker/live execution path exists.
- Residual risks / limitations: gateway token is memory-only (no encrypted at-rest store); no live gateway deployment, TLS termination or secret-manager integration is verified in this phase; no independent third-party penetration test or formal cryptographic review was done; host security for the gateway/worker processes is an operator responsibility; Python optional dependencies (`pyarrow`, `boto3`, `vectorbt`) are not installed in CI.
- ACCEPTED LIMITATION: Bitfinex public P0–P3 book has no monotonic sequence field; adapter does not fabricate one. VectorBT real-mode parity remains INCONCLUSIVE. Dukascopy network/JForex access remains BLOCKED until licensing and credentials are confirmed.

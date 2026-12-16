# D10 — Security and Reliability Specification

| Field | Value |
|---|---|
| Deliverable | D10 — Security and Reliability Specification |
| Date | 2026-12-15 |
| Status | Design for review; hosting/provider choices remain in D13 |
| Related tests | AT-02, AT-10, AT-16..19, AT-22..24, AT-26; security/recovery test categories in D11 |

## 10.1 Threat model, assets, and trust boundaries

### 10.1.1 Assets to protect

| Asset | Why it matters | Highest-impact threat |
|---|---|---|
| Provider API keys, broker tokens/client secrets, signing/backup keys | Direct financial/data loss, account abuse, licence breach | Extraction from APK, logs, DB, or repo |
| User install credential / token | Access to user's workspace and actions | Token theft/replay, weak device binding |
| Signals, decisions, risk records, order/trade history | Integrity of product and user trust | Silent modification, backdating, deletion |
| Canonical market data and provenance | Correct analysis and replay | Feed poisoning, silent mixing, parsing corruption |
| Virtual ledger/account balances | Accurate simulated performance | Double order/fill, ledger tampering, race conditions |
| AI provider budget/data | Cost and privacy | Prompt injection, key leakage, data sent to unapproved model, runaway spend |
| Broker connection/session | Account privacy and no-live boundary | Scope escalation, demo/live misconfiguration, credential replay |
| Audit log | Accountability and incident response | Tampering, gaps, retention mismatch |
| Backups/exports | Recovery and privacy | Secret inclusion, unencrypted copies, wrong-key restore |
| User privacy data | Legal/trust | Unnecessary collection, telemetry leakage, excessive retention |

### 10.1.2 Actors and trust boundaries

- **User/device:** trusted to operate the app but not to bypass policy. Device may be lost, rooted, or compromised.
- **Android app process:** untrusted for authority; can be modified/reverse-engineered. Holds no provider/broker admin secrets.
- **FOT backend:** trusted policy boundary. Must validate every input, scope every query by install, enforce no-live and risk rules, and guard egress.
- **External providers (market data, AI, broker, push):** external and untrusted for data integrity; payloads validated; terms enforced.
- **Administrative/ops operator:** privileged but role-gated, least-privilege, audited; cannot silently alter history.
- **AI agents/models:** untrusted reasoning contributors. Outputs schema-validated; no direct write to history, production strategies, risk outcomes, credentials, or egress.

### 10.1.3 Key threats and controls

| Threat | Example | Primary controls | Verification |
|---|---|---|---|
| Secret extraction | Decompiling APK / reading logs | No secrets in APK; backend vault; redaction; secret scanning | AT-17/19; static/dynamic scans; synthetic-secret test |
| Live-order path | Generic broker port, demo config pointing at live host | Port separation, config allowlist, credential absence, egress deny, CI gate | AT-19, AT-17, AT-18 |
| Scope escalation | Broker OAuth requests `trading` or live env | Explicit minimal scopes per mode; server-side token verification; capability manifest | AT-17; OAuth integration tests |
| Token theft/replay | Stolen install token used elsewhere | Short-lived tokens, refresh rotation, device binding/attestation signal, revocation, anomaly limits | Security tests; revocation drill |
| Prompt injection | News page tells model to ignore policy or call a tool | Treat external content as data; read-only allowlisted tools; no side-effect tools; schema validation; critic independence | AI security test suite |
| Data tampering | Direct DB edit changes signal/order/trade | Append-only roles, hash chain, audit, DB access control, integrity checks | AT-04, AT-20, AT-23 |
| Replay leakage | Future candle enters historical decision | As-of/known-at gates, data layer access guard, manifest hash, separate outcome path | AT-20, AT-21 |
| Duplicate orders | Double tap/retry/offline queue | Idempotency keys, unique constraints, transaction, tests | AT-16 |
| Market-data poisoning | Bad scaling/timestamp/price | Adapter validation, outlier checks, quarantine, provenance, no silent overwrite | AT-01, AT-03 |
| Supply-chain compromise | Malicious dependency/model | Pinned deps, SBOM, scanning, signed releases, model hash verification | CI gate; dependency review |
| DoS/cost abuse | Flood API/AI requests | Auth, rate limits, quotas, budget caps, concurrency limits, circuit breakers | Load/abuse tests |
| Backup leak | Backup includes secrets or unencrypted data | Secret exclusion, encryption, key separation, access control, restore tests | AT-24 |
| WebView attack (if hybrid) | XSS/JS bridge/remote script | No remote scripts, CSP, asset loader, origin allowlist, no secret in JS, schema-validated bridge | WebView security tests |
| Telemetry leak | Crash breadcrumb contains token/account | Redaction before send, synthetic-secret test, disable sensitive logging | Red-team test |

## 10.2 Credential and secret architecture

### 10.2.1 Where secrets live

| Secret | Location | Never in |
|---|---|---|
| Market-data provider API keys | Backend secret manager/KMS | APK, source, logs, database rows, client config, URLs with query strings visible in logs |
| AI provider API keys | Backend secret manager/KMS | APK, prompt payloads, browser/WebView, client storage |
| Broker OAuth client secret / access+refresh tokens | Backend secret manager/KMS; token refresh server-side | APK, DB plaintext, WorkManager data, logs, WebView |
| Webhook/signing/FCM service-account keys | Backend secret manager/KMS | APK, source, logs |
| Backup encryption keys | Secret manager/KMS with restricted backup role | Same backup as ciphertext; app user backup |
| Android per-install private key | Android Keystore (non-exportable; hardware-backed when available) | Files, backups, logs, server |
| Install refresh token | Keystore-wrapped encrypted local storage (Keystore key + approved encryption/Tink) or platform credential store | Plain DataStore/SharedPreferences, logs, backup/device transfer |
| Database/storage credentials | Secret manager/instance IAM role | App, code, client config |

### 10.2.2 No-login installation identity

The product does not add a conventional login screen. It still authenticates backend calls:

1. On first launch, the app generates a non-exportable asymmetric key in **Android Keystore**.
2. It registers an installation with the backend using the public key, app/device integrity signals (Play Integrity/App Check where available), and minimal metadata.
3. The backend issues a short-lived **access token** and a rotating **install refresh credential**, scoped to that installation's data and permissions. It never issues provider/broker secrets to the app.
4. The app signs/refreshes credentials using its Keystore key; refresh token rotation/reuse detection is enforced server-side. Revocation is immediate for access tokens (short TTL) and refresh credentials.
5. High-risk user actions (for example exporting all data, resetting a virtual account, changing kill-switch-like user settings) can require device biometric/PIN confirmation via Keystore user-auth binding where available. This is device verification, not an account login.
6. **Recovery:** Keystore keys do not survive uninstall/device loss. An encrypted backup restores non-secret workspace data, but credentials/secrets must be re-provisioned. Multi-device sync, if later approved, uses an explicit pairing/recovery code or optional sign-in decision (D13-09); Keystore ciphertext is never backed up.

**Limits:** a no-login app has no cross-device user identity by default. Losing the device or reinstalling may lose local credentials. The UI must explain this and avoid pretending a backup restores broker links. A compromised unlocked device can use the app; local device auth adds a barrier for high-risk actions but is not a server-side substitute.

### 10.2.3 Android cryptography baseline

- Use **Android Keystore directly** (with Tink or an approved AEAD library where needed). Do **not** start new work on `androidx.security:security-crypto`/`EncryptedSharedPreferences`; Google deprecated them in 2025 and points to platform APIs/Keystore.
- AES-GCM via Keystore-backed key for small credentials; random IV/nonce; never reuse nonce; authenticated encryption.
- Hardware-backed keys when available (`KeyInfo` security level); StrongBox optional. Do not claim hardware backing without checking at runtime.
- Do not log tokens/keys. Use a `Secret` wrapper that redacts `toString`; disable HTTP body logging for auth/secret endpoints.
- Keep credentials out of Auto Backup and device-to-device transfer via `dataExtractionRules` (Android 12+) and legacy `backup_rules.xml`; test both. Exclude encrypted credential files and FCM registration IDs.

### 10.2.4 Rotation and access control

| Secret type | Rotation | Access | Audit |
|---|---|---|---|
| Provider API keys (data/AI) | Per provider policy; at least on suspected exposure; dual-key rollout where provider supports | Only ingestion/AI gateway service identities; least privilege | Secret access logs (who/when/why), no secret values |
| Broker tokens | Refresh-token rotation; re-consent on expiry/revocation; immediate revoke on disconnect | Only broker adapter service identity for that connection; scoped server-side | Connection/consent events |
| Install access/refresh tokens | Short access TTL (proposed 15 min), refresh rotation with reuse detection (proposed 30 days idle) | Scoped per install | Auth events, anomaly alerts |
| Backup keys | Scheduled rotation with re-encryption plan; old keys retired after verification | Backup service + break-glass role | Key-use audit |
| Signing keys | CI/CD release signing hygiene (Play App Signing; upload key protected) | Release managers/CI | Release audit |
| Database creds | Managed rotation/passwordless IAM where possible | Service-specific DB roles | Connection/audit logs |

**Break-glass:** emergency admin access is time-bound, requires strong operator auth (MFA/SSO at the admin surface), is audited, and cannot edit immutable history. It is not part of the Android user UI.

## 10.3 No-live-execution boundary (architectural enforcement)

The ban on real-money order submission is enforced in **six layers**. Hiding a button is not one of them.

| Layer | Enforcement | Failure response |
|---|---|---|
| **L1 — Type/code boundary** | `ReadOnlyBrokerPort` exposes read/account/symbol/quote methods only; no `submit_order` method. `DemoBrokerPort` exists in a separate module and is callable only with explicit `DEMO` mode and capability proof. No generic execution port for brokers. | Build/test fails if a read-only adapter declares/exposes submission capability; AT-17/19. |
| **L2 — Domain/configuration guard** | Broker config schema allows only `mode ∈ {READ_ONLY, DEMO}` with validated base URLs/accounts. Live endpoint allowlist is denied. An `ExecutionPolicyGuard` checks venue, mode, capability, and account type before any demo submission. UI never offers live actions. | Config validation rejects invalid/live values; runtime guard rejects + audits; feature disabled. |
| **L3 — Credentials/scopes** | Live broker credentials, live account IDs, and live API keys are not accepted/stored. OAuth requests minimal scopes (`accounts` view-only or paper env; no trading scope in read-only). Demo uses broker demo credentials only. | Invalid/live credential rejected at onboarding; scope mismatch disables connection. |
| **L4 — Network/egress** | Product environments use an egress allowlist/proxy. Approved demo hosts only for demo adapters; live order hosts are blocked. AI/data egress restricted separately. | Egress denial logged and alerted; adapter unavailable. |
| **L5 — CI/release gate** | Static checks for forbidden terms/endpoints (live hosts, `submit_order` outside demo module, live credential fields), dependency graph review, config scan, AT-19 result required. | Release blocked on any finding. |
| **L6 — Runtime monitoring/audit** | Audit every broker request category and any demo order. Alerts on unexpected order-intent/endpoint categories, new hosts, or capability change. Kill switch for simulated trading/AI/broker adapters. | Incident response; disable adapter; preserve evidence. |

### 10.3.1 Venue labels and isolation

- `FOT_VIRTUAL`, `BROKER_DEMO`, `BROKER_READ_ONLY` are mandatory labels on orders, executions, positions, trades, UI tickets, and exports.
- A broker demo adapter may return `BROKER_DEMO` executions only. It cannot write to `FOT_VIRTUAL` ledgers/accounts.
- Read-only broker data is a separate read model; it cannot be transformed into an executable local virtual order without a new TradePlan, fresh Risk Gate 2, and user review.
- Demo order submission is allowed only after D13-01/02 approval, sandbox verification, and capability proof. If only local virtual is approved, demo adapters remain disabled/absent.

### 10.3.2 Kill switches

| Switch | Effect | Allowed while active |
|---|---|---|
| `simulated_trading_enabled=false` | Blocks new virtual order creation/approval; parks/cancels pending per policy | View history/positions; manage existing positions per documented emergency policy; no new risk |
| `signal_publication_enabled=false` | Blocks new ACTIVE signal publication | View existing signals/history; candidate generation may be disabled/paused |
| `cloud_ai_enabled=false` | Blocks all cloud AI egress | Deterministic analysis/cached results; AI panels UNAVAILABLE |
| `broker_adapter_enabled:<id>=false` | Disables broker adapter | Local virtual engine continues; broker features unavailable |
| `data_provider_enabled:<id>=false` | Disables ingestion/use of a feed | Other feeds/assets continue; affected features UNAVAILABLE/STALE |
| `user_registration_enabled=false` | Blocks new install provisioning | Existing installs continue within limits |

Switches are role-gated server-side, visible in UI health/audit, and cannot be flipped by AI, client input, or normal user actions. Changes require admin authorization and produce an AuditEvent.

## 10.4 Android application security

| Area | Requirement |
|---|---|
| Permissions | `INTERNET` only by default; `POST_NOTIFICATIONS` requested at runtime only if notifications enabled. No location, contacts, SMS, call log, broad storage, `QUERY_ALL_PACKAGES`, `REQUEST_INSTALL_PACKAGES`, or `USE_EXACT_ALARM` for market alerts. Requested permissions align with Play declarations. |
| Local data | Room/DataStore store only cached read models, drawings, settings, outbox, and minimal state. Secrets never in Room/plain prefs. If sensitive relational data must be encrypted, evaluate SQLCipher (community licence attribution or commercial) with a Keystore-wrapped random key; not default without need. |
| Local auth | No conventional login UI. Per-install credential; optional device biometric/PIN gate for high-risk actions via Keystore user-auth binding. Do not block background WorkManager with auth-bound keys; use scoped tokens. |
| Backup | Exclude credentials, Keystore ciphertext, refresh tokens, FCM registration data from both cloud backup and device transfer. Document that only non-secret workspace data is restorable; user-initiated encrypted export is separate. |
| Network | HTTPS/TLS only; reject cleartext; certificate/transparency validation; no user-overridable trust anchors; optional pinning only with a key-rotation/backup plan (otherwise standard TLS is safer). Auth headers never logged. |
| WebView (if hybrid chart) | No `addJavascriptInterface`; use `WebMessageListener` with origin allowlist if a bridge is needed. Disable file access; serve local assets via `WebViewAssetLoader`; no remote scripts; strict CSP; no secrets/tokens in JS; validate bridge messages. |
| Deep links | Validate scheme/host/path; allowlist routes; never accept raw URLs/commands into WebView; no secret in query strings; verify target entity and auth scope. |
| Intents/exported components | Minimize exported components; validate intent data; no sensitive data in implicit intents; FileProvider scoped read-only for exports. |
| Clipboard/screenshots | Do not copy secrets. If credential setup screens ever exist, mark secure/disable screenshots where appropriate. Chart/screenshot sharing is user-initiated. |
| Root/emulator/tamper | Treat as risk signals, not absolute identity. Use Play Integrity/App Check + rate limits. Do not hard-block all rooted devices if that harms legitimate users; degrade privileges per policy. |
| Dependencies | Pin versions, dependency verification/lockfiles, SBOM, vulnerability scanning, review before upgrade. Any native `.so` must satisfy 16 KB page-size requirements for Play updates from Feb 2027 (research date). |
| Updates | Distribute via Google Play/Play App Signing where possible; in-app update prompts must not bypass store policy. No executable code download outside Play; WebView JS exception still follows policy. |
| Logging | Debug logging disabled/redacted in release; no full request/response bodies containing tokens; crash SDK breadcrumbs scrubbed. |
| Offline storage | Cached market data is licensed; respect export/retention flags. If device storage is compromised, local read models may be exposed; do not cache secrets. |

## 10.5 Backend security

- **TLS and certificates:** modern TLS at load balancer/service ingress; HSTS where web-facing; private service links inside VPC/private network; DB/storage not publicly reachable.
- **API security:** per-install auth; server-side authorization checks installation ownership of every entity; input schema validation and canonicalization; size limits; pagination caps; parameterized SQL; SSRF protection (no arbitrary user-supplied URLs for provider calls); CORS not applicable to native app but enforce origin for any admin/web surface.
- **Rate limiting/abuse:** per-install and per-IP quotas at gateway and domain level; burst controls; AI provider budgets; job concurrency limits; circuit breakers; anomaly alerts (token reuse, unusual egress, repeated 4xx/5xx).
- **Services and least privilege:** ingestion, API, quant, AI, notification workers use separate service identities and scoped DB/secret permissions. Read-only replicas for analytics where possible. Egress allowlist per worker.
- **Admin surface:** separate from Android user API; strong operator authentication (SSO/MFA), least privilege, break-glass with audit. Admin cannot edit immutable records.
- **Data at rest:** DB/object-store/backup encryption with managed keys; field-level encryption only where needed; secrets excluded from dumps. Encrypt provider payloads if sensitive.
- **Database roles:** append-only tables use insert/select roles; no normal app role with DELETE on audit/ledger; migrations via controlled pipeline.
- **Supply chain:** pinned container images/dependencies, SBOM, vulnerability/licence scanning, signed artifacts/images, reproducible builds where practical, review of AI model weights and runtimes.
- **Logging/error reporting:** structured logs with correlation ID; redact tokens/keys/account data/prompts; never log raw provider payloads containing secrets; error reporter scrubbing tested with synthetic secrets.
- **Backup security:** encrypted, access-controlled, versioned, restore-tested; secret manager backup separate from app data backups; keys not co-located.
- **Deployment/update:** managed base images patched, secrets injected at runtime, no secrets in CI logs/config repos, environment separation (dev/test/prod), rollback plan.
- **Multi-install isolation:** tests for cross-install object access (IDOR), sync cursors, backup/restore, and broker adapters. A request cannot choose another `install_id`.

## 10.6 Reliability and operational protections

### 10.6.1 Operational safeguards matrix

| Safeguard | Detection / mechanism | Response | Evidence |
|---|---|---|---|
| **Data-feed health** | Heartbeat, expected-bar schedule, latency, gap count, error rate, provider status | Mark feed `DEGRADED`/`STALE`/`UNAVAILABLE`; stop new ENTER/orders using it; alert | DQ events, health metrics, AT-01/02 |
| **Stale-data detection** | Freshness age vs timeframe/provider threshold (default proposed 2× bar interval, configured) | Risk UNKNOWN/BLOCKED; UI stale badges; blocks order/plan; revalidate after recovery | AT-02, AT-10 |
| **AI provider failure** | Timeouts, 429/5xx, schema-invalid rate, budget exhaustion, circuit breaker | Approved fallback or UNAVAILABLE; no fabrication; critical critic failure blocks auto-publication | AT-08/09 |
| **Broker health** | Session/token expiry, heartbeat, request errors, rate-limit state, capability drift | Mark connection unavailable; disable broker features; local virtual continues; no order retry storms | AT-17/18 |
| **Background task recovery** | WorkManager/queue persistence, retry/backoff, idempotency, dead-letter queue | Resume safe work; park/expose failed tasks; no duplicate side effects | AT-23, sync tests |
| **Database integrity** | Constraints, transactions, FK/ledger checks, audit hash chain, PITR | Fail closed on integrity failure; restore from verified backup; incident record | AT-23/24 |
| **Duplicate signal prevention** | Dedupe key + unique constraint + idempotent command | Return existing signal; audit duplicate attempt | AT-16 (orders), signal tests |
| **Duplicate order prevention** | Idempotency key + unique constraint + transaction | Return same order; never create second execution | AT-16 |
| **Clock/timestamp consistency** | Server NTP; skew detection; event/known-at times; monotonic event sequence | Use server time for authority; warn/deny safety-critical client timestamps if skew > threshold | DQ/time tests, AT-21 |
| **Crash recovery** | DB transactions, WAL/PITR, persisted queues/outbox, idempotency | No partial ledger/order; unsynced state surfaced; resume idempotently | AT-11, AT-23 |
| **Kill switches** | Policy config + admin UI/CLI + audit | Halt new simulated orders/signals/AI egress/providers as needed | AT-10, AT-19 |
| **Backup/restore** | Scheduled encrypted backups, restore drills, hash checks | Restore verified; wrong key fails safely; secrets excluded | AT-24 |
| **Provider cost guard** | Budget counters, quotas, alert thresholds on AI/data usage | Cap/throttle; UNAVAILABLE rather than overspend; alert ops | Cost tests |
| **Audit chain verification** | Periodic hash-chain check, gap detection | Alert/incident; block exports if integrity uncertain | Audit test |

### 10.6.2 Error taxonomy (client-visible)

Backend errors map to stable codes; UI translates them without exposing internals:

| Code family | Examples | Retryable? | Client behavior |
|---|---|---|---|
| `AUTH_*` | token expired/revoked, install unregistered | Refresh once; else re-provision | Re-register install (no login screen); do not loop |
| `VALIDATION_*` | bad schema, invalid instrument, invalid plan | No | Inline field error |
| `CONFLICT_*` | version conflict, stale signal/plan, duplicate | Conditional | Show conflict/return existing; no silent overwrite |
| `RISK_*` | BLOCKED/UNKNOWN rule, stale data | After input changes | Show veto card; no bypass |
| `DATA_*` | feed unavailable, gap, licence expired | Maybe after backoff | Mark stale/unavailable; disable dependent actions |
| `AI_*` | provider timeout, schema invalid, budget | Maybe fallback | UNAVAILABLE/degraded; no fabricated answer |
| `BROKER_*` | auth expired, rate limit, capability, demo-only | Reconnect/relink, not blind order retry | Mark connection state; no live fallback |
| `SYSTEM_*` | internal/db unavailable | Maybe | Retry with backoff; correlation ID; offline cache |

### 10.6.3 Recovery objectives (proposed; not approved)

| Objective | Proposed target | Notes |
|---|---|---|
| Backend event/ledger RPO | ≤ 15 minutes | PITR/WAL archive; if stricter needed, increase sync/archiving frequency |
| Backend RTO | ≤ 4 hours | Managed DB restore + API/workers redeploy |
| Android local outbox durability | Survives process kill/restart | Room transaction + WorkManager; no loss of committed drafts |
| Android restore | Restore non-secret workspace from encrypted backup; reprovision install | Credentials/secrets are never restored |
| Backup restore test | Every release + at least quarterly | AT-24 evidence retained |
| Feed recovery | Automatic with bounded backoff; no permanent silent stale state | Watchdog page/alert in production |

## 10.7 Offline behavior matrix

| Feature | Offline behavior | Allowed? | UI message / requirement |
|---|---|---|---|
| Stored historical charts | Render from local canonical cache; as-of watermark | Yes | "Offline — data as of <time>" |
| Local drawings/notes/layouts | Edit/save locally; outbox sync later | Yes (local) | Sync status "Saved locally — pending sync" |
| Local indicator previews | Compute from stored data if supported; label indicative | Yes | Do not claim server-validated |
| Cached watchlists/signals/positions | Read-only cached view with as-of time and stale badge | Yes | Do not show as live/actionable if stale |
| Live OHLCV/ticks/quotes/spread | Unavailable; last cached values marked stale | No live refresh | Banner + feed status UNAVAILABLE/STALE |
| Cloud AI analysis | Unavailable | No | "AI analysis unavailable" — no fabricated text |
| New signal publication | Unavailable (server-side only) | No | Explain server required |
| Human review / order creation | Draft may be edited locally; submission requires network | Queue optional only if policy allows | "Order queued offline; revalidated before simulation; may be rejected" |
| Queued virtual order | Stored in durable outbox, state `QUEUED_OFFLINE`; on reconnect revalidate freshness/risk/expiry/price | On revalidation only | Reject with reason if invalid; never simulate from stale snapshot |
| Pending broker/demo actions | Unavailable | No | "Broker unavailable" |
| Risk revalidation | Unavailable | No | Existing risk shown as cached/unverified; new orders blocked/queued |
| Performance analytics | Cached snapshot viewable; recalculations disabled | Read-only | As-of label; no new calculations implied |
| Notifications | In-app alerts on foreground sync; push delivery not guaranteed | Limited | Delivery failure never changes signal/order state |
| Backup/export | Local export may work; cloud backup/restore unavailable | Limited | Explain what is local vs cloud |
| Real broker position protection | Never implied | No | "FOT does not monitor or protect real broker positions" |

## 10.8 Incident response, monitoring, and recovery

### 10.8.1 Severity levels and response

| Severity | Example | Initial response | Evidence / communication |
|---|---|---|---|
| **SEV-1 Critical** | Live execution path discovered, data breach, ledger corruption, audit chain failure, secret leak | Engage kill switches; isolate affected service/provider; preserve logs; notify owner/DPO as required; begin forensic timeline | Incident record, timeline, affected records, containment actions, post-incident review |
| **SEV-2 High** | Broker/demo isolation failure, risk veto bypass, duplicate orders at scale, AI key abuse, prolonged feed outage | Disable adapter/feature; roll back release; increase monitoring; notify owner | Audit/alert logs, rollback record, RCA |
| **SEV-3 Medium** | Single provider outage, stale feed for one instrument, failed backup job, elevated AI schema errors | Failover/disable provider; retry job; monitor | Ops alert + provider status + recovery log |
| **SEV-4 Low** | Cosmetic/UI error, single failed retry, non-critical telemetry gap | Normal backlog | Ticket/telemetry |

### 10.8.2 Incident runbooks (minimum)

1. **Suspected live-order path/secret exposure:** enable global `simulated_trading_enabled=false` and broker adapter kill switches; revoke affected credentials/tokens; rotate keys; inspect egress/audit; block release; notify stakeholders; document timeline; only re-enable after verification and tests.
2. **Risk bypass or duplicate order:** disable order creation; freeze affected accounts; verify ledger/events; restore from last consistent state if corruption; audit findings; add regression test; re-enable only after fix.
3. **Data-feed corruption/wrong scaling:** disable feed; quarantine raw/canonical records; find affected snapshots/decisions/signals; mark impacted records (not rewrite); notify user; re-ingest with corrected adapter; require revalidation of fresh signals.
4. **AI key abuse/cost spike:** disable `cloud_ai_enabled`; revoke/rotate key; review provider usage/audit; tighten budgets/quotas; scan prompts for data leak.
5. **Broker token compromise:** revoke broker connection/token at broker and FOT; disable adapter; audit broker requests/orders; require re-consent.
6. **Database corruption/outage:** switch read-only/offline mode; restore from PITR/backup; verify audit chain and ledger balances; replay safe outbox; communicate data loss window if any.
7. **Backup failure/wrong-key restore:** do not overwrite current data; verify key/manifest; restore to isolated environment first; run integrity tests; escalate.

### 10.8.3 Monitoring and alerting

- **Health endpoints/metrics:** API latency/error rate, DB connections/locks/replication lag, queue depth/dead letters, feed freshness/error rates, AI provider latency/schema-valid/fallback/cost, broker token expiry/rate limits, backup age/restore-test status, audit chain verification, kill-switch state.
- **Security alerts:** repeated auth failures, token reuse, egress attempts outside allowlist, secret access anomalies, unexpected broker endpoints, data export spikes, atypical AI spend.
- **On-call/alert ownership** is an operational decision for deployment (D13-08). For a single-user/private deployment, alerts go to the owner via approved channel; for commercial release, an on-call rotation and incident process are required.
- **No sensitive data in alerts:** alerts reference IDs and metadata, not secrets or raw account numbers.

## 10.9 Privacy, compliance, and store policy

- **Google Play Financial Services:** file the Financial features declaration for a market-intelligence/simulated-trading app; clearly label as simulated/educational; no binary options; no claim of real brokerage/execution or guaranteed returns. The exact declaration choices (for example "Stock trading and portfolio management" and/or "Other"; "Financial advice" only if personalized advice is actually emitted) must be confirmed in Play Console. Keep jurisdiction-specific licensing requirements in view if crypto/equities are offered.
- **AI-generated content:** if generative AI becomes a central user-facing feature, review Play's AI-generated content policy (in-app reporting of offensive AI output, AI declaration). Even if not central, provide a way to report/flag AI output and store feedback.
- **Data safety form:** reflect data collected/shared by FCM, Sentry/Crashlytics, and FOT itself; declare encryption in transit truthfully for every endpoint; provide deletion path if applicable; privacy policy link in store listing and app.
- **No mandatory account:** if the app has no account creation/login and all data is local, the Play account-deletion requirement does not apply as written; if backend install data exists, provide clear data deletion/export instructions and handle them in backend. Do not describe anonymous install data as "no data collected."
- **Permissions:** only necessary permissions; request notification permission in context with rationale; never use exact alarms for market alerts.
- **User data minimization:** prompts/telemetry contain only what the task needs; no raw account credentials, no full broker account numbers, no unnecessary personal data. Redact before sending to AI/observability.
- **Provider data processing:** each AI/market/push provider must be listed with data categories sent, purpose, region, retention/training terms, and approval state. Local-only/private mode should be available if cloud AI is disabled.
- **Retention/deletion:** apply D09/D13-18. Deleting user data must not delete immutable audit records where retention is required; document this distinction to the user. Legal hold and regulator requests follow approved process.
- **Financial disclaimer:** FOT provides market intelligence and simulated results, not personalized investment advice or guaranteed outcomes. Signals are probabilistic hypotheses with uncertainty; users remain responsible for decisions. The product does not execute real trades.

## 10.10 P1 acceptance criteria for D10

- Threats, assets, trust boundaries, and mitigations are defined.
- Credential storage, no-login install identity, Keystore, backend vault, rotation, backup exclusion, and revocation are specified.
- The no-live-execution boundary is enforced in code, config, credentials, network, CI, and runtime monitoring — not only UI.
- Android and backend security controls cover permissions, storage, TLS, backups, WebView, validation, rate limiting, dependency/SBOM, secure updates, error redaction, and admin access.
- All operational protections listed in prompt §13 are addressed with detection and response.
- Offline behavior is specified feature-by-feature and matches AT-22.
- Kill switches, incident severities, runbooks, recovery objectives, and backup/restore verification are defined.
- Privacy/store-compliance obligations are stated without claiming legal conclusions.
- No test or control is claimed as passed until implemented and evidenced in later phases.

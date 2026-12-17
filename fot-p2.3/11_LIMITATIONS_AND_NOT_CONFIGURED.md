# FOT P2.3 — Limitations and NOT CONFIGURED Items

This document lists every known gap and status boundary. Nothing here may be reported as connected, verified live, or production-ready without new evidence.

| Component / provider | Status | Limitation / requirement for next step |
|---|---|---|
| OpenRouter | NOT CONFIGURED | No API key supplied and no live call attempted. Gateway service code is IMPLEMENTED and mock-tested. Operator must deploy `:services:gateway`, set `OPENROUTER_API_KEY` server-side, configure the gateway URL in Research & Data, and perform an authorized live test before CONFIGURED/CONNECTED claims |
| FOT AI gateway (`ai.gateway`) | NOT CONFIGURED | No gateway URL configured in the Android app; health check only marks CONNECTED after a real HTTP response with evidence. Loopback mock tests are not live evidence |
| OpenRouter privacy / EU residency | ACCEPTED LIMITATION | `data_collection=deny` and `zdr=true` are fail-closed and sent only with verified endpoint support; no EU data residency claim is made because no contractual/technical evidence exists |
| Dukascopy historical network ingestion | BLOCKED | License/EULA written confirmation required; `FOT_DUKASCOPY_LICENSE_CONFIRMED=YES` is a hard gate and no request is made without it. Offline BI5 decode/ingest is IMPLEMENTED and tested. No scraping of undocumented endpoints |
| Dukascopy Parquet output | NOT CONFIGURED | Optional `pyarrow` dependency is not installed in the environment/CI; manifest records NOT_CONFIGURED and JSON/CSV outputs are available. S3 requester-pays (`boto3`) is also optional/NOT CONFIGURED |
| JForex SDK / live Dukascopy adapter (W7) | BLOCKED | No SDK jar bundled, no EULA acceptance, no authorized credentials. Stage B design only; `IClient`/`IHistory`/`onTick`/`onBar` integration not implemented or tested |
| Bitfinex public adapter | IMPLEMENTED (mock-tested) | Live connection NOT CONFIGURED and NOT TESTED. Go package is not embedded in Android; device-to-adapter transport is NOT CONFIGURED |
| Bitfinex book sequence | ACCEPTED LIMITATION | Public P0–P3 updates expose no monotonic sequence number; adapter does not fabricate one and enforces snapshot/update/completeness rules instead |
| VectorBT worker / adapter | IMPLEMENTED (mock) | Community VectorBT 1.2.2 optional (Apache-2.0 + Commons Clause); VectorBT PRO not used. Real-mode parity is INCONCLUSIVE; unsupported features return UNSUPPORTED; Android-to-worker process transport is NOT CONFIGURED; no trusted promotion evidence |
| Vibe-Trading | Reference only | MIT license inspected; no code copied; architecture patterns independently reimplemented. No dependency added |
| Separate Guardian microservice | Not justified | Embedded Integrity Guardian controls implemented with atomic persistence, backups, quarantine and human-authorized rollback. No standalone Guardian service exists or is claimed |
| Master Trader / Research & Data UI | IMPLEMENTED (synthetic evidence) | Runs on local synthetic/active chart series with deterministic engines. External AI model confidence is NOT CONFIGURED (null with explicit note); estimated probability is null/uncalibrated; combined score intentionally null |
| Autonomous Agent tools requiring external workers | NOT CONFIGURED | Bounded registry and permission checks IMPLEMENTED; tools that need an unattached worker/service fail closed with a typed error. No LLM code/SQL/shell execution |
| Live trading / brokerage / real-money execution | Not implemented by design | No broker SDK, order function, API-key collection or real-money path exists. Deterministic Risk Engine has final veto. D13 decisions remain UNDECIDED |
| Device/emulator validation and performance benchmarks | NOT TESTED | No emulator/device or benchmark run in this environment. No performance or speedup claims are made |
| Python optional dependencies | NOT CONFIGURED | `pyarrow`, `boto3` and `vectorbt` are optional and not required for CI mock tests; real-mode runs require explicit operator installation |

## Configuration boundaries

- Android app persists only: P2.3 config (`gatewayBaseUrl`, `paperTradingEnabled`, `preferredProviders`), Run Cards/research memory, and integrity backups/quarantine under `filesDir/p2.3`. It never persists the gateway token or any provider API key.
- Gateway reads environment only: `OPENROUTER_API_KEY`, optional `FOT_GATEWAY_TOKEN`, `FOT_GATEWAY_HOST`, `FOT_GATEWAY_PORT`, `FOT_OPENROUTER_BASE_URL`, `FOT_GATEWAY_MAX_REQUESTS`, `FOT_GATEWAY_MAX_COST_USD`. No secret is logged.
- Dukascopy network gate: `FOT_DUKASCOPY_LICENSE_CONFIRMED=YES` only after written license confirmation.
- Synthetic demo data remains the only usable market data in this runtime and is always labeled SYNTHETIC, never live.

No P2.3.1 or P2.3.2 follow-on work was started.

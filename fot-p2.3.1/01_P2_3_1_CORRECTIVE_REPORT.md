# P2.3.1 Corrective Hardening Report (W1–W6)

## A. ToolRegistry (`core/p23/.../agent/ToolRegistry.kt`) — IMPLEMENTED + VERIFIED (unit)

- Real execution timeout with monotonic deadline, bounded poll loop, `future.cancel(true)` on timeout/cancel, shared cancellation token now cancelled on timeout so a late executor cannot commit mutations; late results are discarded and never returned as success.
- Cooperative `ToolExecutionScope` with `authorizeMutation()`, `mutate()` and `requireActive()`; thread interrupt is also honoured. Caller cancellation returns `CANCELLED`.
- Bounded executor: fixed `ThreadPoolExecutor` (`maxConcurrency=4`, `ArrayBlockingQueue(queueCapacity=64)`, `AbortPolicy`); saturation returns explicit `SATURATED`; pool shutdown in `close()`.
- Audit entries, runtime metrics (`timedOut`, `cancelled`, `saturated`, `active`, `queued`), trace IDs, resource limits (input bytes, bars, output records), retries only for idempotent side-effect-free tools (`maxRetries` bounded by deadline).
- New tests `ToolRegistryHardeningTest`: timeout cancels token + blocks late mutation; caller cancellation stops waiting and discards output; bounded saturation and recovery; pre-cancelled invocation never executes. Existing `AgentToolRegistryTest` continues to pass.

## B. MasterTrader & RiskContext — IMPLEMENTED + VERIFIED (unit)

- `RiskContextEvaluator` only transforms explicit nullable context into `RiskInput`; no hard-coded equity/freshness/spread/slippage inside the evaluator. Missing account/equity/instrument/cost model/freshness becomes missing evidence/UNKNOWN; non-simulation context/account is BLOCKED; mismatched symbol/tick/cost is blocked; UNKNOWN/WARNING/BLOCKED never approve paper entries (`approvedForSimulatedPaper` only PASS).
- `SimulationRiskContextModel` is explicitly labelled `SIMULATION_MODEL` paper assumptions, not real account/venue data.
- `MasterTraderOrchestrator` uses `facade.riskContextFor(...)` + `evaluatePaperRisk`; report retains separate confidence dimensions (no combined score, no calibrated probability). New: institutional adaptive strategy summary attached (`MasterTraderCycleReport.institutionalStrategy`, serializable) and paper entry additionally gated on institutional `ENTER_PAPER` (fail-closed if no decision); run-card metrics record institutional action/risk/Big Trade mode/version.
- New tests `RiskContextHardeningTest` (missing/stale/no-equity/no-instrument/unknown-symbol/neutral request never PASS; live account/context blocked; bad R:R rejected by deterministic engine). Existing `MasterTraderTest` passes.

## C. Gateway (`services/gateway`) — IMPLEMENTED + VERIFIED (unit/integration)

- Mandatory authentication for remote bind and (by default) loopback (`GatewayStartupGuard`); explicit loopback opt-in only; constant-time token comparison; fail-closed startup validation.
- Request-size limits, bounded concurrency/queue, request timeouts, per-client token-bucket rate limit with bounded bucket map, opaque client key hashing, structured access entries, secret redaction (`GatewaySecurity.kt`: explicit secrets, Bearer, `sk-` keys, query/header secrets).
- SSRF guard (`GatewaySsrfGuard`): HTTPS required (plain HTTP only explicit loopback test), credentials rejected, metadata/loopback/private/link-local/CGNAT/reserved blocked for literal and resolved addresses, host allow-list added.
- New `GatewaySecurityHardeningTest` (4 tests) + existing `GatewayServiceTest` (10 tests): 14/14 pass.

## D. Bitfinex (`services/bitfinex_adapter`) — IMPLEMENTED + VERIFIED (Go tests)

- Explicit book sync state (`SYNCHRONIZED`/`DESYNCED`/recovery), snapshot + incremental `[price,count,amount]` handling, crossing/checksum integrity failure triggers resync, stale-book detection, sequence gap accounting, safe reconnect/resubscribe, public-only surface. Public REST/WS validation remains. `go test ./...` passes (cached after earlier successful run in this session).

## E. VectorBT (`services/vectorbt_worker`, `ResearchContracts.kt`) — IMPLEMENTED + VERIFIED (unit) / real parity INCONCLUSIVE

- Worker returns honest `UNSUPPORTED`/`INCONCLUSIVE` statuses; shared execution parity compare includes fees/spread/slippage/position sizing/fill timing/stop/target; intrabar ambiguity flagged; look-ahead rule rejects fills at/before signal bar. Deterministic worker tests: 7 pass (`python3 -m unittest`); `ResearchContractsTest` passes. Real live VectorBT parity run NOT EXECUTED (no Python environment with vectorbt configured / INCONCLUSIVE).

## F. Dukascopy — offline IMPLEMENTED; network BLOCKED; JForex NOT CONFIGURED / NOT TESTED

- Existing offline BI5 decode/ingest + license-gated network path preserved (`services/dukascopy_ingestor`, 11 Python tests pass).
- New isolated `JForexAdapter` read-only gate: feature flag `FOT_JFOREX_ENABLED=YES`, license `FOT_DUKASCOPY_LICENSE_CONFIRMED=YES`, eligibility `FOT_JFOREX_ACCOUNT_ELIGIBILITY=YES`, official SDK class probe, env-only credentials redacted; historical and read-only streaming gates separated; no order API; Forex tick volume warning always attached. 4 tests pass. See `08_DUKASCOPY_STATUS.md`.

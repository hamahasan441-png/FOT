# Evidence Report — R06 Knowledge Applicability Interface (Historical ↔ Live)

## 1. Identity
- Branch: `ccr-7cd3c1ba-rzbei2`. Commit: the `feat(R06)` commit that adds this report.
- PR: the Wave 3 draft PR.
- CI runs: listed in the PR body once they finish.

## 2. Scope delivered
| Scope item (prompt §6) | Done? | Where |
|---|---|---|
| 1. `MarketContextFingerprint`, `ApplicableKnowledge`, `KnowledgeApplicabilityService` (`07 §6`) | YES | NEW `core/p23/agent/knowledge/Applicability.kt`. The fingerprint adds `assetClass` and `regimeModel` to the sketch. `LedgerKnowledgeApplicability` implements the service over the R03 ledger |
| 2. Documented, deterministic similarity in 0..1, labelled "context similarity" | YES | `ContextSimilarity`: a weighted sum of instrument (0.30), timeframe (0.15), regime (0.30), volatility percentile (0.15) and session (0.10). Each part is in 0..1, the result is rounded to 4 decimals, and the table is in the KDoc and in `07 §6` |
| 3. Out-of-distribution flag | YES | `OutOfDistribution.check`. A context is OOD when its regime is not in the evidence regimes (or is UNKNOWN), when its volatility percentile is outside the evidence interval (or unknown while the claim has one), or when its asset class differs. A claim with no recorded evidence range is OOD, because the range cannot be checked |
| 4. `recordObservation` appends T7 evidence only; contradictions → `REVALIDATION_SUGGESTED`; never edits tier | YES | Uses the new `KnowledgeLedger.attachObservation(…, outcome, context, …)` overload; T5/T6 only, as R03 requires. `reviewFlag` derives the flag from the observations (policy `fot-applicability-1`: at least 3 contradictions that outnumber supports). The flag is not persisted, and no tier or transition is written |
| 5. Master Trader may cite knowledge; the Risk verdict is identical with and without it | YES | `MasterTraderOrchestrator(knowledge = …)`. The service is queried after the Risk Engine verdict and the action are fixed. `MasterTraderCycleReport.knowledgeCitations` and `knowledgeStatus` (NOT_CONNECTED / NONE_APPLICABLE / CITED / UNAVAILABLE) are additive fields with defaults |
| 6. Works with `feedMode = HISTORICAL` today, STREAMING later without code changes | YES | `MarketContextFingerprints.forBar(series, index, …)` builds a point-in-time fingerprint from a replayed series, using the regime model and a causal volatility percentile. The service does not branch on feed mode except to label a SYNTHETIC context |

**Data contract (prompt §9).** R03's schema 2 already had `observations[]`. R06 adds optional fields, so the research-memory payload moves to **schema 3**:
- `LiveObservation`: `outcome` (SUPPORTS / CONTRADICTS / NEUTRAL), `context` (the fingerprint) and `contextHash`.
- `ResearchMemoryEntry` and `ClaimDraft`: `evidenceContext` (`ClaimEvidenceContext`: instrument, asset class, timeframe, per-regime sample counts, volatility-percentile interval, sessions, regime model).

The migration from schema 2 to 3 leaves every entry unchanged and copies the old file aside first (`research_memory.json.v2-before-v3`). A schema-1 file still migrates in one step through the R03 path. Observation hashes keep the schema-2 formula when `outcome` is null, so existing chains still verify. A NEUTRAL observation is stored with `supports = false` and is not counted as a contradiction.

## 3. Acceptance criteria
| # | Result | Evidence |
|---|---|---|
| 1 Service returns ranked T4–T6 claims with OOD flags in replay | PASS | `KnowledgeApplicabilityTest.replayQueriesEveryBarPointInTimeAndRecordsObservations`: 29 bars of a 400-bar series, a point-in-time fingerprint at each bar, and a check that OOD equals "regime not in evidence". `applicableReturnsRankedT4ToT6ClaimsWithoutInvalidatedOnes` excludes T3, invalidated and zero-similarity claims, checks the order and checks the limit |
| 2 Observations never change tier | PASS | `observationsAppendT7EvidenceAndNeverChangeTier` (tier and transitions identical, chain verifies, duplicates are not appended, T4 is rejected, reload keeps the fields); `contradictionsSuggestRevalidationWithoutEditingTier` |
| 3 Risk verdict identical with and without knowledge | PASS | `riskVerdictIsIdenticalWithAndWithoutApplicableKnowledge`: `risk`, `action` and `actionReason` are equal across three runs (no service, a service that cites a claim, a service that throws). The throwing service yields UNAVAILABLE and the cycle completes |
| 4 No UI or log string presents similarity as a probability | PASS | `similarityIsNeverPresentedAsAProbability`: checks the runtime reasons and observation texts, and scans every main-source Kotlin string literal and `res/values` XML line that mentions "similarity" for probability or win-rate wording |
| 5 Existing tests and guard scans green | PASS | §4, §7 |

## 4. Tests
- NEW `core/p23/.../KnowledgeApplicabilityTest.kt` (11, one opt-in benchmark). Beyond §3 it covers:
  - known-answer similarity (1.0 and 0.39), determinism and bounds;
  - every OOD rule;
  - DEGRADED quality flagged but still computed; synthetic contexts labelled;
  - the STREAMING feed mode;
  - schema 2 → 3 migration with entries and hashes unchanged and the copy kept byte-for-byte.
- Existing tests modified: `KnowledgeLedgerTest`, three assertions that hard-coded schema `2` now expect `KnowledgeMigration.CURRENT_SCHEMA` (3). The checks are the same (version written, report target version, no second migration on reload).
- Full CI unit-test command (this container, `--continue`): BUILD SUCCESSFUL in 16m 36s. JUnit XML totals excluding `testReleaseUnitTest`: **1,585 tests, 0 failures, 8 skipped**. Wave 2 ended at 1,574 / 0 / 7, so this is +11 tests and +1 skip, the opt-in benchmark.

## 5. Visual evidence
N/A: no UI changed (prompt §16). Only `core/p23` sources changed, so no screen or baseline is affected.

## 6. Performance evidence
`FOT_BENCHMARK=1 ./gradlew :core:p23:test --tests '*KnowledgeApplicabilityTest*'`: `applicable(limit = 10)` over 10,000 claims has a **median of 8.38 ms** and a max of 22.56 ms over 21 runs after 5 warm-ups (budget 20 ms median). These are JVM numbers, not device evidence.

## 7. Guard scans
All PASS:
- phase 2–2.4 scans (6/8/7/9/9 checks);
- `verify_artifacts.py` (all phases);
- `fot-p1/tools/validate_p1.py`;
- `contrast_check.py`, `scan_tokens.py`;
- the `tools/v5` unit tests.

Lint is not applicable: `core:p23` is a JVM module, and no Android module changed.

## 8. Deviations and open items
1. **No tool-registry entry.** `ToolRegistry.kt` is listed among the relevant files but not in the scope. A read-only "applicable knowledge" tool would change the registry's tool count and skills; it is left to W05, which renders applicable knowledge in the decision card.
2. **`V4IntelligenceCoordinator` is not a consumer yet.** It was optional; only the Master Trader cites knowledge.
3. **Evidence range is written by R04.** Claims recorded before R04 have no `evidenceContext`, so they always come back out of distribution, with the reason stated. This is deliberate and conservative.
4. **Session is unknown in the Master Trader** (`session = null`): `MarketSeries` carries no session, so the session part scores 0.
5. **Similarity weights and the contradiction threshold are PROVISIONAL policy values** (`fot-applicability-1`). They are versioned and could move into `StatPolicy` with the R02 thresholds (V5-DEC-06).
6. **Downgrade compatibility.** An older build that reads a schema-3 file ignores the new observation fields. The observation hashes then fail to verify, so the R03 integrity hold blocks new transitions. That is fail-closed, but it is not a supported downgrade.

## 9. Honesty statement
- No live execution path added: yes. No live data connection exists, and the service runs on replayed or synthetic series.
- No probability of profit: similarity is labelled "context similarity" everywhere, and a test enforces it.
- The Risk Engine's veto is unaffected: the knowledge query runs after the verdict, and a test enforces it.
- Results above are from commands actually run in this container.

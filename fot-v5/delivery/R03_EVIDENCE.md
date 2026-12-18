# Evidence Report — R03 Knowledge Ledger

## 1. Identity
- Branch: `ccr-7cd3c1ba-rzbei2` (on top of R01, H01 and R02); head: the commit that adds this file.
- PR: #17 (draft).
- CI: GitHub runs listed in the PR; local results below.

## 2. Scope delivered
| Scope item (prompt §6) | Done? | Where |
|---|---|---|
| 1. Seven tiers with display name and entry rule | YES | `core/p23/.../agent/knowledge/KnowledgeTier.kt` (`KnowledgeTier`, with `entryRule` and `mover` from `07 §3.1`) |
| 2. Extend `ResearchMemoryEntry`; `ResearchMemoryFile.schemaVersion` | YES | `RunCards.kt`: `tier`, `datasetIds`, `licenceCap`, `transitions`, `invalidations`, `observations`, `ledgerNote` (all defaulted); payload `schemaVersion` (1 = absent, 2 = ledger) |
| 3. `KnowledgeLedger` API | YES | `KnowledgeLedger.kt`: `record`, `propose`, `invalidate`, `attachObservation`, `query(LedgerQuery)` (extends `MemoryQuery` with `tiers`, `minTier`, `includeInvalidated`), `mirrorPromotion` |
| 4. Five transition rules enforced | YES | §3 |
| 5. Migration v1 → v2 for all 8 categories, with count parity | YES | `KnowledgeMigration.kt`; run by `ResearchMemoryStore` on load |
| 6. Experiment ↔ Run Card ↔ ledger link enforced by `IntegrityGuardian.verifyResearchEvidence` | YES | Extended with an optional `ledgerEntries` argument; no new verifier |

`TierTransition`, `Invalidation` and `LiveObservation` live in `KnowledgeTier.kt` rather than a separate `TierTransition.kt`. They are small, and the tier and its event types change together.

## 3. Acceptance criteria
| # | Result | Evidence (`KnowledgeLedgerTest`) |
|---|---|---|
| 1 Seven tiers with entry rules | PASS | `sevenTiersAreDefinedInOrderWithEntryRules` |
| 2 All five transition rules enforced | PASS | Rule 1: `claimCannotJumpFromT3ToT5AndRejectionLeavesClaimUnchanged`. Rule 2: `t6IsWrittenOnlyByMirroringAHumanApprovedPromotion`, `t6OutsideTheMirrorIsAnIntegrityProblem`. Rule 3: `liveObservationsAttachToT5OrT6WithoutChangingTheTier`. Rule 4: `invalidationIsAppendOnlyAndAReProposalAddsHistory`. Rule 5: `syntheticClaimProposedForT5IsRejectedWithTierCapSynthetic`, `unknownLicenceClaimProposedForT5IsRejectedWithTierCapLicence`, `migratedSyntheticFindingStaysCappedAtT4` |
| 3 Migration count parity: fixture and 10,000 generated entries | PASS | `committedV1FixtureMigratesWithCountParityAndCategoryMapping`, `generatedTenThousandEntryStoreKeepsCountParity` |
| 4 No T6 write path outside the promotion mirror (test plus grep) | PASS | `noCodePathOtherThanThePromotionMirrorNamesT6`: in production Kotlin, `T6_PRODUCTION_APPROVED` appears only in `KnowledgeTier.kt`, `KnowledgeLedger.kt` (one `appendTransition`, inside `mirrorPromotion`) and `RunCards.kt` (the integrity check). The ledger has no `approve` or `promote` function |
| 5 Integrity chain verified by `IntegrityGuardian` | PASS | `tamperedChainBlocksTransitionsAndFailsIntegrityGuardian`, `integrityGuardianRequiresExperimentAndRunCardForLedgerMovesIntoT4` |
| 6 Existing tests and guard scans green | see §4 | |

## 4. Tests and commands
- New: `KnowledgeLedgerTest`, 17 tests (one is an opt-in benchmark). Locally: 17 run, 0 failures, 1 skipped (the benchmark, unless `FOT_BENCHMARK=1`).
- Committed v1 fixture: `core/p23/src/test/resources/knowledge/research_memory_v1.json`. It is a real `P23JsonStore` envelope with a schema-1 payload: no `schemaVersion` and no ledger fields; 10 entries covering all 8 categories; one non-synthetic and one synthetic Run Card.
- Full CI unit-test command with `--continue`: BUILD SUCCESSFUL in 10m 48s. JUnit XML totals: 1,370 tests, 0 failures, 0 errors, 5 skipped (2 documented G01 skips and 3 opt-in benchmarks: H01, R02 and R03).
- Guard scans (phase 2 to 2.4): PASS; no scan changed.
- Existing memory tests (`AgentToolRegistryTest`, `V3IntelligenceTest`, `V4AgentIntelligenceTest`, `MasterTraderTest`) are unchanged and pass.

## 5. Migration counts per category
Fixture (`committedV1FixtureMigratesWithCountParityAndCategoryMapping`):

| Category | Before | After | Tier after migration |
|---|---|---|---|
| VERIFIED_FINDING | 2 | 2 | mem-1 T5 (verified, completed, non-synthetic card); mem-2 T4 (synthetic card, capped) |
| REGIME_SPECIFIC_FINDING | 2 | 2 | mem-3 T5; mem-4 T4 (cited Run Card missing, with a migration note) |
| REJECTED_HYPOTHESIS | 1 | 1 | T3 (outcome kept in category and verification state) |
| INCONCLUSIVE_EXPERIMENT | 1 | 1 | T4 |
| UNTESTED_ASSUMPTION | 1 | 1 | T3 (no evidence references: keeps its tier, with a note) |
| FAILED_EXPERIMENT | 1 | 1 | T4 |
| KNOWN_DATA_LIMITATION | 1 | 1 | no tier (attached limitation) |
| STRATEGY_VERSION_HISTORY | 1 | 1 | no tier (link to the version store) |
| **Total** | **10** | **10** | T5 2 · T4 4 · T3 2 · no tier 2 |

Generated store: 10,000 entries in round-robin categories → 10,000 after, identical IDs and order, per-category parity.

Also tested:
- the v1 file is copied byte-for-byte to `research_memory.json.v1-before-ledger` before the v2 write;
- a reload reads schema 2 and does not migrate again;
- `verifyIntegrity()` is clean after migration.

Failure behaviour:
- if the parity check fails, or the copy or the save fails, the store keeps schema 1 in memory and on disk and reports `lastLoadWarning`;
- a partial v2 is never written, because `P23JsonStore` writes atomically with a backup.

## 6. Performance (prompt §11), JVM
`FOT_BENCHMARK=1 ./gradlew :core:p23:test --tests '*KnowledgeLedgerTest.ledgerBenchmark*'`:

| Measure | Result (median) | Budget |
|---|---|---|
| Load and migrate a 10,000-entry v1 store (includes the JSON decode, the v1 copy and the atomic v2 save) | 838 ms (5 runs) | ≤ 2 s |
| Tier query (`minTier = T4`, symbol filter) over 10,000 entries | 3.5 ms (21 runs) | ≤ 50 ms |
| Migration alone, 10,000 entries in memory (from the parity test) | 213 ms | — |

## 7. Visual verification
The V4 memory panel row now shows the tier next to the category: text only, for example `VERIFIED_FINDING · T4 Backtest result · mem-…`, or `no tier`, plus `INVALIDATED` when that applies.

Local `./gradlew :app:verifyRoborazziDebug --tests '*ScreenshotsTest*'` on the R03 head (R02 included): BUILD SUCCESSFUL, 743 matrixed screenshot tests, 0 failures, 2 documented G01 skips. No committed baseline shows a populated memory row, so neither R02 nor R03 changes a baseline and no re-record was needed. The CI run on PR #17 is the authority (G01).

## 8. Divergences and decisions
1. **Envelope versus payload version.** `P23JsonStore` treats an older envelope version as corrupt, so the schema bump is made in the payload (`ResearchMemoryFile.schemaVersion`). The envelope stays at version 1. This is documented in `07 §3.4`.
2. **Legacy `record()` is capped at T4.** A finding recorded through research memory (V3/V4 cycles) gets a tier from its category, but never above T4. Reaching T5 needs a ledger transition with `wfo:` and `r02:` evidence. This is stricter than the migration mapping, which keeps T5 for existing verified non-synthetic findings, as `07 §3.2` rule 6 requires.
3. **Licence.** No dataset licence field is read yet. `ClaimDraft.licenceUnknown` carries the H01 catalog licence state, and the orchestrator (R04) fills it. Migrated entries with no non-synthetic verified card are capped at T4.
4. **Contradiction threshold** (rule 3: re-validation flag) belongs to R07. R03 records the observation with `supports = false` and changes nothing.
5. **Retention** (D13-18) stays UNDECIDED: everything is kept.

## 9. Invariants
- The ledger has no API to approve or promote; T6 only mirrors a `StrategyVersionStore` record that is PROMOTED with an `OwnerApproval` and a HUMAN_APPROVAL → PROMOTED transition.
- No execution path, Risk Engine, paper engine or gate threshold changed.
- Missing Run Cards stay missing; they lead to a cap, never to an invented card.
- D13 decisions are untouched.

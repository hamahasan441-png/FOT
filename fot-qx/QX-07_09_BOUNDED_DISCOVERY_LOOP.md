# QX-07/09 — Bounded autonomous discovery loop v1

Parent: PR #30, head 866a32154c009dda169c176d0ca6effc6501df29. This is a stacked incremental delivery, not a second research engine.

- Freeze a batch with explicit catalog development bounds, dataset fingerprint, model, research question, costs, and 1–3 attempts. No calls during batch creation.
- Persist the attempt before each external request; count rejected and duplicate proposals against the limit. An uncertain interrupted external request is not silently retried.
- Reuse the existing AI recipe validator, frozen-plan store, research bridge and 15-step protocol. Preserve the same dataset fingerprint on freeze and resume. Persist plan and dossier references rather than duplicate scientific evidence.
- Exact recipe configuration deduplication within a batch. Prior recipe parameters and allowlisted scientific verdict labels (FAIL/INCONCLUSIVE first) may be included in the next model prompt, as disclosed in the UI. No raw candle payload, arbitrary dossier text, reserved-range access, automatic promotion or live trading.
- Existing Android Research panel adds batch create, load, run and cooperative pause; reopening a frozen plan can re-verify prior protocol steps, not guarantee exact-step continuation. No background execution guarantee or live step streaming.
- Three new tests authored for duplicate attempts, interruption, and resume with the same plan. New CI, real provider and physical-device validation pending.

## Limits
The batch journal is control state, not a replacement for canonical protocol or knowledge stores. Deduplication is exact and within a batch only; semantic similarity, cross-batch negative knowledge, independent final holdout, global multiple-testing correction and complete strategy evolution remain future work. One controller-owned loop instance is assumed; concurrent independent writers are not supported. COMPLETE means the protocol ended, not that a strategy passed or is profitable. The existing gateway remains required for AI requests. Direct Android provider access is not delivered.

The parent PR must pass review and merge before this dependent branch is retargeted to main and tested again. No automatic merge.

# Dukascopy Status (P2.3.1)

## Official access and licensing

- Historical and live access must use official Dukascopy SDK / authorized endpoints only. No undocumented endpoint scraping, no bypass, no license circumvention.
- Account eligibility and licensing review is required before any authorized access. The only allowed evidence is explicit written confirmation recorded by the owner in environment variables; no credentials or license text are stored in the repository or APK.

## Historical integration — offline IMPLEMENTED, network BLOCKED

- `services/dukascopy_ingestor`: offline BI5 LZMA decode for tick (20-byte) and candle (24-byte) records with explicit price scale and hour anchor; chunked ingestion, bounded retries, resume via manifest, SHA-256 checksums, atomic JSON/CSV outputs, optional Parquet if `pyarrow` installed (currently NOT CONFIGURED), quality manifest (gaps/duplicates/out-of-order/invalid/crossed).
- Network `https://` / `s3://` sources are hard-gated by `FOT_DUKASCOPY_LICENSE_CONFIRMED=YES`; without it status is `BLOCKED` and no request is made. Verified by 11 Python tests (`python3 -m unittest discover -s tests` → OK).
- Network ingestion itself has NOT been executed against Dukascopy servers: BLOCKED / NOT TESTED.

## Live / JForex integration — isolated gate IMPLEMENTED, NOT CONFIGURED / NOT TESTED

`core/p23/src/main/kotlin/com/fot/core/p23/marketdata/JForexAdapter.kt` implements a read-only access gate with separated historical and live read-only streaming decisions:

| Requirement | Environment / probe | Default | Failure status |
|---|---|---|---|
| Feature flag | `FOT_JFOREX_ENABLED=YES` | off | NOT CONFIGURED |
| License/EULA confirmation | `FOT_DUKASCOPY_LICENSE_CONFIRMED=YES` | off | BLOCKED when flag on |
| Account eligibility review | `FOT_JFOREX_ACCOUNT_ELIGIBILITY=YES` | off | BLOCKED when flag on |
| Official SDK present | reflective probe `com.dukascopy.api.IEngine` | absent | NOT CONFIGURED |
| Credentials | env-only `FOT_JFOREX_ACCOUNT_ID`, `FOT_JFOREX_PASSWORD`, `FOT_JFOREX_PIN` | absent | NOT CONFIGURED; names only reported, values redacted |

- No JForex SDK jar, broker DLL or broker dependency is in the build.
- When every gate passes, status is `CONFIGURED (SDK present; runtime connection NOT TESTED)`; runtime authentication, subscription and historical downloads are never attempted in this phase.
- No order/execution/account-mutation API exists. Historical and streaming paths are distinct decisions. Streaming warning states live streaming is untested and research/paper only; no live-money trading exists.
- Forex tick volume warning is attached to every decision: broker tick activity is not centralized global Forex volume or verified aggressor order flow.
- `JForexAdapterTest` 4 tests pass: default fail-closed, feature-flag-without-license BLOCKED, all gates+SDK allowed + secret redaction, missing SDK NOT CONFIGURED.

## Conclusion

Offline decode/ingest: IMPLEMENTED + VERIFIED. Network historical: BLOCKED by license gate (NOT TESTED). JForex adapter gate: IMPLEMENTED + VERIFIED (unit); live SDK/runtime: NOT CONFIGURED / NOT TESTED. No false live or centralized Forex volume claims exist.

# QX historical and market evidence — incremental delivery

Base main: 58fdf6a61459f02f473f16aec5b5f9a2596719a5. Previous QX PR #26 merged; both recorded Android CI workflows (50688536838 and 50688533914) concluded success.

## Delivered in this branch

- B03 confirmed swing support/resistance, B05 existing MarketObserver liquidity-sweep hypotheses, B07 existing ADX/EMA regime classifier. Eight source-wired QX roles total; remaining 59 not wired to QX, not a statement that legacy FOT lacks them.
- Explicit extended evidence switch (default false for existing core callers). UI enables it. Existing quality and risk gates preserved; contradictory available directional evidence vetoes an extended candidate.
- Historical input adapter accepts an explicit resolved catalog selection, matches source/ID and parent fingerprint, rejects missing/unknown/synthetic licence labels and synthetic series, checks chronological order and selects at most 4096 closed bars. Parent fingerprint and analysed/parent count shown in existing panel; source licensing and authenticity are not independently verified.
- Historical dataset selection uses existing H02 resolver and catalog; missing/quarantined data do not fall back to demo. Existing chart button is retained. No route, provider or order execution added.
- Five new JUnit tests, plus existing QX tests retained (registry count updated from 5 to 8). Tests authored; this branch's build/test results are pending.
- Calendar-aware gaps, full-year research, persistent QX reports, provider configuration, full role audit and real-device validation are not complete. Strict gap handling can block ordinary FX weekend gaps until a calendar adapter is implemented. The catalog resolver currently loads the selected series before bounded analysis; memory use for very large imports needs measurement.

## Review and next gate

Keep the PR draft. Verify actual CI, compatibility and on-device behavior. No automatic merge or APK claim. Next: checkpointed research execution through existing V4 research protocol, after QX-00 audit and source-specific data/session rules. No arbitrary generated code, fabricated true order flow or automatic strategy promotion.

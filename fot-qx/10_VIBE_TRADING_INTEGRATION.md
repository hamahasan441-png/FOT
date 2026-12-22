# Vibe-Trading integration in FOT

Reference revision [HKUDS/Vibe-Trading ec6b67a](https://github.com/HKUDS/Vibe-Trading/tree/ec6b67afcb0d5fd0f18d05ad55aadd3632888b2c). FOT remains an Android research application. An upstream capability needs a FOT entry point, input contract and verification before it can count as integrated.

| Upstream area | FOT behavior in this integration | Remaining work or dependency |
|---|---|---|
| Alpha Zoo | The evidence panel browses 478 offline catalog entries in five families, including required fields, universe, frequency, theme and warm-up. 434 entries have Android calculations in one formula library (401 different calculations). Entries that rank instruments run on several imported datasets with the same timeframe. See [PHASE05_FACTOR_LIBRARY.md](integration/PHASE05_FACTOR_LIBRARY.md). | 44 entries are catalog-only. Most need sector labels, a benchmark, factor returns or fundamentals. |
| Research skills and desk workflows | A Sorani or English support-sweep question scoped to the current snapshot selects data integrity, support and sweep evidence and opens a descriptive event study. | Other specialized desk and skill workflows need individual adapters. The local template does not run the upstream skill library or a general LLM desk. |
| Data tools and market context | Catalog identity, visible time window, integrity state and closed bars travel with the study. | Licensed trade, order-book, calendar, news and fundamental feeds require working source adapters. |
| Strategy construction and optimization | Existing QX AI recipes contain an explicit premise and alternative. The frozen research protocol owns execution costs and the matched development comparison. | An AI recipe can use a factor formula as its entry and exit score (long only, one instrument). Weighted combinations of factors and cross-sectional portfolios remain. |
| Portfolio research and paper tracking | The study reports event counts and separate 1-, 3- and 6-bar sample counts. Existing paper features remain available separately. | Cross-sectional rank IC is available as a research screen. Portfolios, transaction-cost modelling and shadow-account comparison need their own aligned series and test harness. |
| Research projects, memory and reports | Each snapshot displays its instrument, timeframe, source and fingerprint. Existing frozen dossiers and journals retain their current scope. | Saving a sweep study as a versioned experiment, exporting it and rerunning it against the same panel are separate deliverables. |
| Tool integrations, routing and actions | Local factor browsing and study calculations use no external service. BYO direct AI retains exact-model, consent and budget checks. | Review each additional connector for actual market coverage and device support. Brokerage execution is outside the product's research/paper policy. |

## Formula coverage and provenance

The catalog reproduces selected metadata fields, not third-party source bodies or executable prompts. The upstream Python implementations and FOT's Kotlin implementations use a signed epsilon in divisions. A zero denominator or an incomplete window yields an undefined measurement. Price-only Qlib158 includes 9 K-bar factors and 21 rolling methods at 5, 10, 20, 30 and 60 bars. Values shown on intraday FX or metals describe the selected bars. The upstream reference universe and frequency are displayed alongside them. Such measurements do not establish factor performance on these markets.

Rebuild the bundled catalog with `python tools/qx/import_vibe_catalog.py PATH_TO_UPSTREAM_CHECKOUT`. The app assets under `qx/zoo` include the upstream notices and licenses. `tools/qx/factor_golden.py` runs the pinned upstream functions on a deterministic panel, and `FactorLibraryTest` compares all 434 factors with that output. Older golden files for the 154 Qlib158 factors are still checked. This is numerical testing, not market evidence.

The eight volume-dependent methods cover volume averages, variability, positive and negative changes, price/volume correlations and volume-weighted return variability at five window sizes. The catalog maps exchange-volume semantics to the reviewed snapshot. Tick-count, absent, synthetic and unknown volume remain ineligible. Chart-only snapshots lack catalog volume provenance. The same eligibility rule governs the last closed value and every score in the forward-return study.

## Support-sweep study

The local study uses closed bars and the most recent prior confirmed swing low from StructureAnalyzer. It counts a breach below the low followed by a close back above it on the same bar. The event plot shows at most eight preceding and six subsequent closed bars. Each horizon excludes events whose outcomes are still outside the visible window. The displayed mean is an overlapping, gross close-to-close statistic without a control group, fees or significance test. It is not a forecast or a strategy backtest. The existing frozen-research route remains the path for a registered strategy comparison.


## Single-instrument factor evaluation

In Alpha Zoo, select a locally calculated factor after analyzing a chart or catalog dataset. Compare it with the subsequent three-bar close return on the same reviewed snapshot. The evaluator takes the most recent 256 candidate intervals on a stride of three from the start of the visible window. Each score is computed on its own closed prefix. Unavailable scores and incomplete outcomes are excluded. At least 20 usable pairs and varying ranks on both sides are required. The screen reports average-tie Spearman correlation and observation count. This is exploratory time-series evidence, separate from the upstream cross-sectional benchmark and the frozen strategy protocol.

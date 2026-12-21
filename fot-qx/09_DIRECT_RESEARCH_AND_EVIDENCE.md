# QX direct research and closed-bar evidence

Review against the 20 responsibilities in [08](08_MASTER_INTEGRATION_ACCEPTANCE.md). The reference baseline is b0ba2142. The earlier #35 ledger and #34 vault are on that baseline. This change adapts the unpublished #36 wire contract. The historical notes in 08 and QX-02 describe earlier revisions.

## Android review path

1. Open Settings → QX · Direct OpenRouter. Saving a personal key uses the dedicated Keystore alias and no-backup file. No credential ships with the app. A save makes no network call. The legacy gateway uses separate settings.
2. Select a non-synthetic catalog bar dataset with a declared licence. Open QX · Frozen research. Select an exact model, enter a public question and enter a cumulative USD reservation cap for this installation. A larger cap explicitly allows more total reservations. Changing keys does not reset them.
3. Review direct endpoints. Anonymous fixed-host model and ZDR metadata requests check model ID, canonical revision, published retention, capability, tag and price. Unsupported billing, ambiguous routes, unpriced or zero-total routes are withheld. Choose one displayed endpoint. Review the system and user text. The dataset ID, candles and ledger stay local.
4. Consent applies to one send and expires after two minutes. The app rechecks metadata, reads the key, syncs the reservation to disk and uses one authenticated HTTPS POST. No redirects, retries, tools or fallback. A five-second process-wide throttle applies to direct sends. The gateway batch remains separate.
5. The local cap reserves 8,192 input and 800 output tokens at quoted rates. The request also supplies price limits per million tokens. Failure or cancellation after reservation does not refund the local budget. Invoice amounts and provider behavior cannot be independently guaranteed. Clearing app data removes local history. Use account-side controls for a billing limit.
6. Only a matching provider and model with a completed response, bounded usage and a valid nine-field recipe can populate a draft. Freeze the draft explicitly before running. The app displays individual statistical outcomes, including inconclusive comparisons. No automatic promotion.

References for integration review include [routing preferences](https://openrouter.ai/docs/guides/routing/provider-selection), the [public model catalog](https://openrouter.ai/api/v1/models) and [ZDR endpoint list](https://openrouter.ai/api/v1/endpoints/zdr).

## Engineering evidence

| Responsibilities from 08 | Implementation and checks | Open work |
|---|---|---|
| 01–04 product, architecture and orchestration | One branch. Existing QxAiDiscovery, QxMasterCoordinator and registry reused. QxEvidenceQuery reads an audited snapshot in English or Sorani. | Topic and role lookup only. Full chat and task graph remain open. |
| 05, 16, 17 Android, design and performance | Existing Settings and Research panels, off-main work, bounded response bodies, cancellation, visible reservations and opt-in disclosure. | Physical device, lifecycle, accessibility, frame time, battery and memory measurements. |
| 06–09 research, execution, microstructure and strategy | Existing typed compiler, no orders. B04 confirmed mitigation zones and B06 closed UTC higher timeframe use MarketObserver. Corrected two empty preceding-window ranges in that observer. | No licensed live trades or book verification. OHLC never supplies aggressor delta. |
| 10–12 modeling, causality and statistics | B08 one-step EWMA scale, B23 eight block means over 64 log returns and B29 latest return versus previous 63 using median and MAD. One shared evidence group. | Descriptive and uncalibrated. No causal inference or fixed-candidate matched OOS certification. |
| 13–15 data, knowledge and risk | Earliest locally saved QX plan cutoff per catalog ID limits later QX plans, batches and historical evidence windows. Missing primary journal, invalid attempts and mismatched plans stop resume. Imported reviews replay deterministic evidence. | Other product views, earlier data access, reimports and deletion are outside this guard. A sealed final holdout and exact-step continuation remain open. |
| 18 security | Per-process vault lock, anonymous metadata, no-backup reservations, exact endpoint guard, no raw error text. User key is separate from the gateway server secret. | Owner review of direct-mode release policy, real device Keystore and real provider behavior required. |
| 19–20 QA and delivery | QxDirectSessionTest and QxOpenRouterHttpTest use fakes without DNS. MarketObserverTest, QxHistoricalMarketEvidenceTest, QxResearchBridgeTest and QxMasterCoordinatorTest cover regressions. Use Android CI for compilation, unit tests and packaging. | Independent review, real data, signed release and device tests are separate gates. |

14 of 67 registry roles have core adapters in this change. A connected adapter can still report unavailable when evidence is missing. The other 53 retain their original unconnected status. No release or profitability claim.

## Vibe-Trading planning in QX

The [upstream strategy workflow](https://github.com/HKUDS/Vibe-Trading/blob/main/agent/src/skills/strategy-generate/SKILL.md) informs the sequence from an idea to a testable result. FOT implements this sequence with its own Android components. The shared QX draft request asks the selected model for a closed-bar premise, a competing explanation and a baseline outcome that would weaken it. The user can inspect the hypothesis and alternative in Frozen research before saving a plan. These are instructions to the model. The local schema checks shape and bounds and cannot establish the scientific quality of free text.

The local plan binds the catalog data, date range, cost assumptions and optional time exit. Where eligible, the protocol records a paired development comparison and links the dossier to the frozen specification. A failed or inconclusive result remains visible. This integration does not install the upstream runtime or add a provider. Full natural-language task planning, a sealed final holdout and real-device acceptance are still open.

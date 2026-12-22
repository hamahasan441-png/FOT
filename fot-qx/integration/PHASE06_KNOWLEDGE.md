# Phase 06 increment — knowledge packs and one search

Status: connected in the app. AI Intelligence → Knowledge, the tool `SearchKnowledge`, and the background
of an AI proposal.

The Knowledge Ledger is extended, there is no second memory. Own results stay claims of the ledger with
their tier and hash chain. Knowledge from elsewhere comes in packs. One search reads both.

| Part | Where |
|---|---|
| Pack format, checks, versions | `core/p23/.../agent/knowledge/KnowledgePack.kt` |
| Search, contradictions, background text | `core/p23/.../agent/knowledge/KnowledgeVault.kt` |
| Pack of the app, 55 entries | `core/p23/src/main/resources/knowledge/fot-core.json` |
| Tool for roles | `ToolRegistry` and `P23Facade.searchKnowledge` |
| Results of a factor comparison | `QxFactorComparison.remember` |
| Screen | `feature/autonomous/.../KnowledgePanel.kt` |

## What the specification asks and what does it

| Requirement | Done by |
|---|---|
| Twelve kinds of knowledge | `KnowledgeSubject`; the pack of the app has entries of each kind |
| Local retrieval | BM25 over words, on the device, English and Kurdish |
| Deduplication | The same result on the same data is one entry with a count, not further evidence |
| Evidence ranking | Tier of a claim or grade of a pack entry; synthetic data has the lowest weight |
| Sources | References of an entry and evidence IDs of a claim |
| Contradictions | Links between pack entries; opposite results for the same strategy, instrument and timeframe |
| Versions | A changed pack needs a higher version; old versions stay readable for old reports |
| Market and timeframe | An entry from another market stays visible, ranks lower and has a warning |
| Availability time | An entry or claim is hidden from research on data that ended earlier |
| Expiration | Last valid day of a pack entry; own evidence counts half after a year |
| Ingestion of outcomes | Protocol runs as before; factor comparisons now also become claims |

## Who uses it

- Four roles may call `SearchKnowledge`: quant, strategy and learning researcher, and the critic. In a
  Master AI cycle the learning researcher searches for the strategy and the market state, and the critic
  searches for negative results. The report names the entries that were read.
- For market data the tool answers as of the last visible bar. A replay does not read later knowledge.
- A proposal of a strategy recipe receives up to 900 characters of background, as of the end of the
  development data. The draft records which entries it was. The text limit of a request rose from 4096 to
  5400 characters; the price estimate still assumes the full input limit of 8192 tokens.
- The text of an imported pack is never sent to an AI provider. Only entries of the app and the kind,
  instrument and outcome of own results are.

## Import a pack

A JSON file up to 4 MB:

```json
{"schema": 1, "id": "my-notes", "version": 1, "title": "My notes", "publisher": "Me", "licence": "Own work",
 "items": [{"id": "gold-spread", "subject": "EXECUTION", "title": "Spread of gold at rollover",
   "text": "The spread widens around the daily rollover.", "evidence": "REPORT",
   "availableFrom": "2024-01-01", "limits": "One broker."}]}
```

Optional: `references`, `expires`, `tags`, `assetClasses`, `timeframes`, `about` (`indicator:`, `factor:`,
`strategy:` or `tool:` with an ID) and `contradicts` (`packId#itemId`). A file with an unknown field, a
double ID or a wrong date is refused with the reason, and nothing of it is installed.

## Limits

- The search compares words. It has no language model and no embeddings, so another wording can be missed.
- The weights of the ranking are a policy. They are not estimated from data, and a score is not a probability.
- A pack states its own evidence grade. The app checks the form, not the truth.
- The pack of the app holds short summaries of cited works. The works themselves are not included, and the
  summaries were not reviewed by a second person.
- Searching changes no model. It is not training.
- Research memory has no size limit yet, and it is written as a whole on every change.

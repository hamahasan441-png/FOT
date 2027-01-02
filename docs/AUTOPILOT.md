# The autopilot: one idea, one permission, many nights

The owner gives FOT an idea in a sentence and one permission with limits. FOT then gets the prices, writes hypotheses, tests
them, decides, learns from what failed and chooses the next one, night after night, until a limit is reached. A rule that
passes every test becomes an engine that first speaks to nobody. Decision: V5-DEC-29.

Everything is research and paper trading. The autopilot has no way to send an order, to raise a limit or to approve an engine.

## What the owner does

| Where | What |
|---|---|
| Master AI, "Test it as an idea" | Write the idea in English or Kurdish. FOT says how it reads it: the claim, what would show that it is wrong, and a simpler reason. When it finds no reason that it can measure, it asks |
| The permission card | Markets, nights, rules, the most that the AI may cost, only while the phone charges. The one button "Allow and start" is the whole permission |
| Research, Autopilot | The campaign, what waits for the owner, all engines, and the way to the owner's own research |
| The Lab | Five parts, for a campaign and for a mission: Now, Hypotheses, Results, Engines, Log |
| The morning report | What the last night tested, what it taught, what comes tonight and what FOT needs from the owner |
| The page of an engine | Its past, the new prices since, and the only button that gives it a voice |
| Settings, "Stop all" | Ends all research, pauses the campaign, stops paper trading and the comparing of engines with new prices |

The idea is read on the phone with a list of words, not by a model. The same words always give the same answer.

## The loop

| Step | What happens |
|---|---|
| Understand | The idea becomes a claim, a sentence that would refute it, a simpler explanation, and the reasons that FOT can measure |
| Data | The prices of the market are brought up to date, at most once a night. BTC and ETH come from the public archive of Binance after the owner accepted its terms, gold from the source that the owner connected |
| Plan | The next hypothesis: first the idea itself, then what the last failure suggests, another market, another condition, a related reason |
| Test | An ordinary mission with the same rules and the same strictness as every other one. All tries go into the same register, so a campaign does not make it easier to pass |
| Decide | Passed, failed or unclear, with the cause. "Failed" means that no edge worth having is likely any more. "Unclear" means that the test could not tell, and it says how large an edge could still be |
| Learn | The lesson stands in the log and decides what is tried next |

Every step is saved before it counts, so a restart goes on where it was. One campaign runs at a time.

## The limits

| Limit | Value |
|---|---|
| The permission | At most 60 nights, 100 rules and 90 days. The card starts with 14 nights and 40 rules |
| The phone | 2 tests a night between 22:00 and 8:00, and 100 rules a month for all research together. The campaign, the researcher and the owner share them |
| AI costs | Without a paid model: 0. With one the card starts at $3 and the owner sees it before the tap. What a request may cost is booked before it is sent. An answer that is lost is still paid for |
| Three tests without an answer | The campaign ends and says why |
| "Test now" | One test in the daytime. It counts like every other one |

A paid model gets the idea, the results so far and facts about the prices, and may write a hypothesis in the closed language of rules.
It never runs code, and its rules pass the same tests. Without a model FOT writes all hypotheses with its own rules.

## The life of an engine

1. **Draft.** The rule passed every test. FOT counts what it said in the past. It is not made into an engine when it speaks too rarely,
   shows nothing in the later part, or says what a built-in engine says anyway.
2. **Silent watch.** It speaks to nobody. FOT compares it only with prices that **did not exist when it was made**. The strictness
   comes from the one budget for luck that all tests on new prices share.
3. **Your turn.** New prices speak for it. FOT cannot give it a voice, only the owner can.
4. **Voice.** It speaks on the chart of its own market and bar size. All found engines together are **one** voice, so they can support a Buy or
   Sell that the built-in engines carry, and never make one alone.
5. **Muted.** New prices speak against it, or an engine with a voice does not help on new prices any more. That happens by itself,
   also when the owner gave the voice.

The prices that a watched engine still needs are kept from new missions: otherwise a mission would reserve the newest part and the engine could never be compared with it.

## What was found while building it

- **The researcher took prices away from its own forward tests.** A new mission kept the end of the newest dataset for its final
  test, so a rule on the desk could not be compared with these bars any more. Missions now get prices from before that time.
- **The AI limit could be passed after a restart.** A campaign that was read before a lost request was booked allowed the next request
  too much. The test for costs found it. The book is settled first now.

## What was tested, and what was not

Tested on a computer, on made prices: the loop through many nights, restarts in the middle of it, lost AI answers, both limits, prices that are
missing, an engine from its draft to its voice and back, and every screen with the semantics tests of Robolectric.

Not tested:

- **A paid AI model.** The tests use a scripted one. The first real one is the owner's, with a small limit.
- **A phone.** Android decides when an app that is not open gets time, so a night can stay empty. An empty night does not count.
- **Whether it finds anything.** The test can see now also a rule that trades seldom ([design 4](../fot-qx/integration/PHASE09_VALIDATION_DESIGN.md)).
  Seven nights of the researcher on real prices were repeated with it: no rule passed, 15 of 17 earn nothing, and for 2 the test could not tell. And the 24 built-in engines gave
  no finding in 166 questions ([exam](ENGINE_EXAM.md)). Nothing here makes a finding likelier. A silent watch needs months of new prices.
- Gold needs a source that offers its past prices, see [data sources](../fot-qx/integration/PHASE04_SOURCE_DECISIONS.md).

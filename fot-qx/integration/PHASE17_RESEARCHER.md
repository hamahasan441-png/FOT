# Phase 17 — the researcher: FOT chooses its own questions

Status: step O3 of the plan "V7 OMEGA". Connected in the app. Tested without a phone, on made prices and on seven nights of real ones.
Everything is simulated; there is no code that sends an order. It asks no AI and costs nothing.

Research, Discovery, **Researcher**. The owner accepts the terms of the price archive once and switches it on. From then on FOT does
the whole round by itself at night: choose a question, get the prices, test the rules, attack the result, let what is left trade on
paper, compare it with new prices, and learn from the answer for the next choice.

## The questions

A question is a kind of idea on one market: "Does BTCUSDT 4H rise after a fast fall?" There are five markets (BTC, ETH, SOL, XRP,
PAXG) with bars of one and four hours.

| Kind | What is tested |
|---|---|
| The same rule on another market | A rule that passed is tested on the other markets, exactly as it is, before anything else |
| One reason | Ten reasons why a price can rise, each alone and under four conditions |
| Two reasons together | 45 pairs, open when one of the two gave a hint, or when nothing else helps |
| Support and resistance, known rules | The studies that a mission of the owner uses |
| Search over formulas | 240 formulas without a reason. Last, because it makes every later test on that market stricter |

**The reason belongs to the rule.** Each reason is a sentence that a person can read, the formula that measures it, and the sentence
that must be true when it is wrong. Whoever combines two rules combines their sentences (the idea of EoH). A formula that goes with the
opposite move is not turned around: its reason is refuted then, and its rules never come to the long test.

**The choice has a reason too.** `QuestionBook` counts for each kind how many rules were tried and how many entered better than chance, and
takes the kind whose results leave the most room (the upper end of the range of Wilson). A kind without a test comes first, one that
failed again and again comes later. When the last 20 rules did no better than chance, the least tried kind comes first and new pairs
open. The screen shows the next question, why it is the next, and what comes after it. Nothing is random: the same results give
the same list. A question is asked again after half a year of new prices.

Measured in a simulation of ten times 120 questions: when one of twelve kinds is good, more than a fifth of all questions go there instead of
a twelfth. When none is good, every kind is asked and no kind gets four times as many as another.

## The limits

| Limit | Value |
|---|---|
| Questions | 2 in a night, from noon to noon |
| Rules | 100 in a calendar month, the owner's own missions included; 6 for a question |
| Time | 60 minutes for a question, between 22:00 and 8:00 |
| AI | None. $0 |
| Phone | Only while it charges, unless the owner changes it. Heat, battery and storage hold it as every mission |

They are counted from the saved missions and not from a counter, so the end of the app, a restart or a restored backup changes nothing. A
mission that is not finished counts with everything it may still use. "Ask one question now" works in the daytime and counts as well.

## What happens to a rule that passes

1. It becomes a candidate. **Only the owner can approve it.**
2. It gets a slot of the paper desk. When all ten are taken, an observer makes room: the extra rules first, the trend rule of the same market
   last, because every rule is compared with it.
3. It is asked on the other four markets.
4. Only prices that **did not exist when it was found** can confirm it. The part of the data that a mission keeps back stays closed:
   FOT asks hundreds of questions a year, and after so many looks at the same bars one rule would fit them by luck. Each new month is compared before
   a new mission reads it.
5. When the desk shows that it loses more than luck explains, FOT takes it off. It comes back only after a comparison with new prices was
   better. FOT does not put back what the owner took off.

## What it checks in its own work

- The limits, and whether they held.
- Whether every rule that it tested is in the register of all tests. The strictness of a test comes from that register.
- Prices that are missing or old, and markets whose costs take more than a quarter of a usual target. These are not asked.
- Problems. After three missions in a row without an answer it switches itself off and says why.
- Its rules on the desk: how many trade, wait, or were taken off.

A diary keeps the last 200 lines: every question with its reason, every answer, every download and every change of the desk.

## Stopping it

"Switch off" stops it at the next safe point. "Stop everything" on the desk and in its notification stops the desk, the running mission
and the researcher. A mission that the owner paused stays paused until the owner switches the researcher on again.

## Seven nights on real prices

`realDataCheck --steps=researcher`, 8 to 14 December 2026, prices of the exchange until November 2026 (six years of 4H bars, four of 1H):

- 14 questions, 2 in each night. 18 rules went to the long test. In 5 questions the first look already refuted the reason.
- **No rule passed, and no entry beat random entries.** FOT said so for each question.
- PAXG 1H was not asked: its costs take 36 % of a usual target.
- In the fifth night FOT noticed that it was stuck and began with pairs.
- All 18 rules were in the register of tests. The download of all ten series takes 20 MB.
- A night took 2 to 80 seconds on the build machine, downloads included. The phone is slower and was not measured.

On made prices with a planted effect it found the rule, put it on the desk, saw that it does not work on a market without the effect, and
looked at the prices of the next month for it. One month had too few trades for an answer, and it said that too.

## Limits

- It cannot promise a profit. It makes an honest search cheap, and most answers are "no".
- Its reasons are the ten that are written in `IdeaBank` and their combinations. It writes no code and invents no new kind of reason.
- Six years of 4H bars show only strong effects. A weak one is missed.
- It only buys. Selling short comes in a later step.
- Android decides when an app that is not open gets time. A night can stay empty, and a phone whose maker ends background apps needs
  the exception in its battery settings.
- Not in this step: making positions smaller or larger by itself, a morning report, a live card on the chart.

Code: `core/p23/.../qx/researcher` (`IdeaBank`, `QuestionBook`, `ResearcherLimits`, `Researcher`), `MissionQuestion`, `MissionRunner.lookFirst`,
`ResearcherController`, `ResearcherSection`, `ResearcherWork`. Tests: `QuestionBookTest`, `ResearcherTest`, `ResearcherUiTest`.

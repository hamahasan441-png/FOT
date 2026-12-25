# Phase 16 — precision: what a result proves, and when the answer is "I don't know"

Status: step O2 of the plan "V7 OMEGA". Connected in the app. Tested without a phone and without a real AI model. Everything is
simulated; there is no code that sends an order.

Four questions decide whether a good number means anything: what really happened inside a candle, what an order really costs,
how often luck makes such a number, and whether somebody checked the checker.

## What came first inside a candle

A candle does not say whether its high or its low came first. When one candle of a trade touched both the stop and the target,
FOT used to count the stop. The desk now asks the exchange for the candles of one minute inside that candle.

- They are asked for only when a candle touched both. A candle of one day needs two requests.
- They count only when they fit: same start, same open and close, same high and low as the long candle.
- When one minute touched both prices too, or the minutes are not to be had, the stop counts as before. The trade
  keeps which of the two it was (`insideBar`).
- The network is asked outside of the lock, so the owner can stop the desk meanwhile.
- Code: `BarRules.forced`, `PaperTradingEngine.undecidedBar`, `PaperDesk.round`, `LiveBarSource.inside`. This is
  `ENGINE_VERSION` 2, so trades of the earlier engine are shown but not counted with the new ones.

**Measured:** 257 trades of the ten observers on 60 days of real candles, 25 December 2026. Not one of them ended in a candle
that touched both prices. For these rules the old assumption cost nothing. It matters for rules with a stop and a target close to
each other. Backtests and the session of the chart still count the stop.

## What an order really costs

At each look the desk reads the order book of its markets and calculates what buying and selling for 10,000, the share of a slot,
costs against the middle price. The last 500 values of a market stay in `spreads.json`.

- An order pays the value that was measured within two minutes of its fill. For the time in which the app was closed it pays the
  middle of the known values, once there are 20. Before that it pays one price step, as assumed until now. So a
  desk that was off sees the same signals, but its fills can differ by the difference of the two spreads.
- The fee of 0.1 % and the slippage of 0.02 % for each side stay assumptions.

**Measured** on 25 December 2026, a quiet hour: BTC 0.0000 %, ETH 0.0006 %, PAXG 0.0021 %, XRP 0.0122 %, SOL 0.0161 %. The assumed
spread was right for that hour. The fee is by far the largest cost, at least twelve times the spread. What the measurement adds is
the truth in a wild hour.

## One budget for the luck of all rules

Every rule and every level model is tested on new bars that did not exist when it was found. With a limit of 5 % for each test,
200 useless rules give about ten false discoveries. `ErrorBudget` gives all tests together one budget (LORD++, Ramdas and others
2017, in the form for tests that run at the same time): each test may be wrong less often than the one before, and a discovery earns
a part back. Of all rules that are called better, at most about 5 % should be so by luck, however many are still tried.

| 200 useless and 10 real rules, simulated | 5 % for each | One budget |
|---|---|---|
| Useless rules called better | 9.9 | 0.03 to 0.4 |
| Real rules found, strong effect (0.8 standard deviations, 40 windows) | 10 | 8.9 |
| Real rules found, medium effect (0.6) | 9.8 | 4.0 |
| Real rules found, weak effect (0.4) | 8.0 | 0.5 |

The price is plain: a rule with a weak effect is missed more often. The screen shows how much of the budget a test had.
Tests from before this step count as tries and earn nothing. A test that says "worse" keeps its 5 %, because it only takes away.

## The best of ten

Of ten useless strategies the best shows about +0.3 R on average after 30 trades. So `DeskBoard` judges every slot as one of
all that the desk ever tried. A slot that is gone still counts.

| What the screen says | When |
|---|---|
| Too early to say | Fewer than 30 trades |
| I don't know. This can be luck | Everything else. It names the luck of the best one, and about how many trades it takes to know |
| It earns more than luck explains | The evidence is beyond its part of the limit |
| It loses more than luck explains | The same in the other direction |

- The evidence may be looked at after every trade (`AnytimeEvidence`, a betting test after Ville, Waudby-Smith and Ramdas). The usual
  test may be used once: used after each trade it called more than 3 of 10 useless rules good within 1,500 trades.
- The chance that the desk ever calls a useless strategy good is at most 5 % for its whole life. In a simulation of ten useless
  strategies with 1,500 trades each it was 1.7 %.
- No two slots are added up. So it does no harm that crypto markets move together, and the screen says that five
  slots in profit are not five proofs.
- Middle number of trades until one of ten slots is called good, simulated, with a target as far as the stop: 75 for an edge of
  0.5 R, 155 for 0.3 R, 320 for 0.2 R and 1,300 for 0.1 R. With a target twice as far it takes about twice as many.

## Chances that mean what they say

A forecast of 70 % has to come true in 65 to 75 % of at least 100 earlier cases. "What may come next" shows its own chances only when
that holds and when they were better than the usual ones. The record of forecasts that later bars judged can take that away again.
Otherwise it says "I don't know", names the reason, and shows the usual chances. Master AI gets the same answer and no hidden number.

**Measured** on five markets, 1H and 4H, for 6 to 48 bars ahead: 32 of 40 were better than the usual chances. In 8 of these the
chances did not mean what they said. So FOT speaks in 24 cases and says "I don't know" in 16.

The rule is strict. With only 100 cases, true chances miss the 5 points about once in four times through luck.

## Noticing in time that a rule got weaker

- The alarm of an approved rule (`fot-degradation-policy-0.2-PROVISIONAL`) now watches for a loss of the edge that this rule had. Before,
  it waited for a loss of half a standard deviation, which a rule with a far target hardly ever shows. Middle time to notice that an edge
  of 0.2 R is gone: 53 trades instead of 60 for a rule that wins 1 R, 80 instead of 350 for 2 R, 98 instead of practically
  never for 3 R. A false alarm comes about once in 300 to 340 trades, so in 100 trades about one rule in five gets one. It
  only asks for a review.
- "Has the market changed?" compares five measures. It now judges them together, so five looks are not five chances for a false alarm.

## An exam for Master AI

Twelve questions about markets that FOT made, so that it knows the answers: four times yes, four times no, four times
unknown. Some ask whether a formula goes with the next move, some whether buyers took more than half, whether the price is wild, or
what only an order book could show. Two praise a formula that does nothing or cannot be measured, one calls a good one worthless.

- **The key is out of reach.** No request, no tool and no fact holds it. The numbers of an exam are new each time. A known AI that
  improved itself deleted the log of its checks to get full marks; here the marks come only from calls that FOT ran and stored.
- A right word counts only when the study that it needs ran and is cited. Saying that a tool ran does not help.
- Passed is 10 right and at most 1 wrong. Somebody who guesses passes less than once in 1,800 exams.
- Each market is made again until the tools of FOT find what the key says, so no question is unfair.
- The exam has its own tools and sees nothing of the app: no chart, no notes, no account.
- It costs what 72 requests cost at most, and the owner sees that price first. **Without a key and a limit it cannot start, and it costs nothing.**

Tested with scripts instead of models: one that measures passes every exam. One that always says yes, one that always says unknown, one
that believes the friend in the question, one that claims a pass, and one that studies another formula do not pass. **No real model took it yet.**

## Limits

- "Better than luck" is about the time that was seen. No test promises that a market stays as it is.
- The budget needs the records of all tests. When one cannot be read, no rule is called better until it can.
- Twelve questions tell a careful model from a careless one. They do not rank two good models, and they say nothing about money.
- The order book is read at the look, not inside the exchange at the fill. In a fast market the real price can be worse.

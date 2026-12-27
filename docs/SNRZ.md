# SNRZ: supports, resistances and zones on several bar sizes

Asked by the owner on 27 December 2026, with the course book "SNRZ Strategy, 2026 Master Class" as the source. The book teaches by pictures and leaves
much to the eye. FOT needs fixed numbers, so this page says what was taken from the book and what FOT had to choose. The book is not in this repository.

## 1 The rules

Code: `core/p23/.../omega/snrz`. `SnrzTracker` reads one bar size, `SnrzEngine` puts them together, `SnrzWalk` follows a signal to its end.

**Several bar sizes.** The zone is looked for on the large bars, the size between is skipped, and the confirmation is waited for on the small ones.

| Zone on | Skipped | Confirmation on | From |
|---|---|---|---|
| 1W | 1D | 4H | the table of the book |
| 1D | 4H | 1H | the table |
| 4H | 1H | 30m | the table |
| 1H | 30m | 15m | the table |
| 15m | | 5m | the table |
| 1H | 15m | 5m | the worked example of the book |

FOT reads all six at once. The book also names 1m for times of high volume. FOT leaves it out, because costs are a large part of so small a risk.

**Support and resistance** are turns of the line of closes, as the book says. *Chosen by FOT:* a turn counts after the price moved one average range of 14 bars
away from it.

**The five ways to draw a zone:** two supports (S+S), two resistances (R+R), a broken small high with the low that follows it (S+R), its mirror (R+S), and, only
when none of them is near, the shorter one of the two candles where the movement began.
*Chosen by FOT:* a zone is 0.15 to 1 average range high, and the second turn is at most 6 bars away.

**The topics**, in the order of strength of the book. The trend comes first there, so it adds points of its own.

| Rank | Buy | Sell | Rule |
|---|---|---|---|
| 2 | PO2 | PO2 | An inverted zone was visited once, the price then broke the turn from which it had come back, and now comes for the second time |
| 3 | PO2 inversion | PO2 inversion | Such a zone was broken itself |
| 4 | I.VR | I.VS | A valid zone was broken by a close, and the price comes back from the other side |
| 5 | GAP | GAP | The space between an old resistance and the higher low above it, and the mirror |
| 6 | VS | VR | A first movement away, a small pullback that stays outside, and a second movement beyond the end of the first |
| 7 | RBS | SBR | A broken resistance that became support, and the mirror |
| none | False breakout | False breakout | Broken one way and taken back the other way |
| none | SRR | RSS | A support whose rise broke at least two resistances, and the mirror |

**A signal** needs all of this, at the close of a small bar:

1. The price came back to a zone of the large bars that has a topic and was not visited more than once before.
2. After that, a zone of the same side was made or broken on the small bars, at the large zone, and it has a topic too.
3. The price came back to the small zone, closed in its better half, and the bar points in the direction of the trade.
4. The stop lies behind the small zone and its wicks. The way to the next opposite zone of the large bars is at least 1.5 times the risk.

*Chosen by FOT:* the wait in step 2 lasts at most 12 large bars, and there is one trade at a time for each pair.

**The plan.** At the first target half is taken and the stop moves to the entry. The first target is the next opposite zone of the small bars, or one times the
risk when none lies between. The second is the next opposite zone of the large bars, or three times the risk when none is known.

**Strength**, 0 to 100: the trend of the large bars 20, larger bar sizes up to 10, the topic of the large zone 15 to 30, that of the small one half as much, and 5 each
for a fresh zone, a taken stop level (sweep) and a large movement, 10 for a larger zone around it. 70 is strong, 50 fair. It is the order of the book in
numbers and **no probability**. The book speaks of 80 % in several places without a source. FOT does not repeat that number.

**Nothing looks ahead.** Everything is decided with finished bars. A test reads the past up to many points and compares: no signal changes later. On made prices
without memory the signals gain and lose nothing, as they must.

## 2 The measurement, written before any number was seen

This section was committed before the measurement ran. It is not changed afterwards.

**Markets.** Gold is the main market of the book: XAUUSDT perpetual, all complete months that exist. Beside it silver (XAGUSDT perpetual), EUR/USDT spot, and
BTC, ETH and SOL perpetual. Public 5-minute candles of Binance, January to November 2026. The larger sizes are built from them with the code of the app.

**Trades.** All signals of the six pairs. The entry is the open of the next bar. When one bar reaches the stop and a target, the stop counts.

**Costs** in and out: 0.02 % (a narrow gold account), 0.10 % (a perpetual at an exchange) and 0.24 % (spot, as elsewhere in FOT).

| | Question | It passes when |
|---|---|---|
| A | Do the signals gain before costs? | The mean is above 0 with t above 2, with each month as one group |
| B | Do they gain after 0.10 %? | The same after costs |
| C | Does the order of strength of the book help? | Strong signals beat weak ones, t above 2 |

**What follows.** The signals are built in any case, because the owner asked for them. If B fails, the page of SNRZ and every alert say that they are not
proven. If C fails, the page says that the strength is the order of the book and did not separate good from bad trades. No constant is changed because of
the result. A change would need markets that this measurement has not read.

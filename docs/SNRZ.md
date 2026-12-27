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

## 3 What came out

Measured on 27 December 2026 with `./gradlew :core:p23:realDataCheck --args="--dir=<folder> --accept-terms --steps=snrz"`, right after section 2 was committed.
6,464 signals. Results are in units of the risk, so +1.00 is one full stop distance.

| Market | Bars of 5m | Signals | First target | Second target | Before costs | After 0.02 % | After 0.10 % | After 0.24 % |
|---|---|---|---|---|---|---|---|---|
| XAUUSDT perpetual | 96,192 | 1,035 | 42 % | 22 % | +0.005 | -0.302 | -1.532 | -3.683 |
| XAGUSDT perpetual | 94,344 | 903 | 41 % | 20 % | -0.017 | -0.147 | -0.671 | -1.587 |
| EURUSDT spot | 96,192 | 858 | 44 % | 20 % | +0.024 | -0.774 | -3.965 | -9.550 |
| BTCUSDT perpetual | 96,192 | 1,297 | 46 % | 21 % | +0.043 | -0.093 | -0.634 | -1.582 |
| ETHUSDT perpetual | 96,192 | 1,102 | 45 % | 23 % | +0.065 | -0.035 | -0.432 | -1.128 |
| SOLUSDT perpetual | 96,192 | 1,269 | 44 % | 22 % | +0.014 | -0.067 | -0.393 | -0.964 |
| All | | 6,464 | 44 % | 21 % | +0.024 | -0.209 | -1.143 | -2.778 |

| | Question | Answer |
|---|---|---|
| A | Do the signals gain before costs? | **Not shown.** +0.024 with t 1.62. That can be luck |
| B | Do they gain after 0.10 %? | **No.** -1.143 with t -22.84. Even 0.02 % is too much for them: -0.209 with t -13.01 |
| C | Does the order of strength help? | **No.** Strong minus weak is -0.003 with t -0.06 |

**The costs decide.** The stop lies behind a zone of the small bars, so the risk is small and the same costs are a large part of it.

| Pair | Signals | First target | Second target | Before costs | t | After 0.02 % | After 0.10 % |
|---|---|---|---|---|---|---|---|
| 15m, then 5m | 1,840 | 44 % | 22 % | +0.001 | 0.04 | -0.311 | -1.560 |
| 1H, then 5m | 3,296 | 42 % | 20 % | -0.002 | -0.09 | -0.239 | -1.186 |
| 1H, then 15m | 636 | 47 % | 24 % | +0.076 | 1.22 | -0.065 | -0.630 |
| 4H, then 30m | 488 | 47 % | 24 % | +0.132 | 2.60 | +0.028 | -0.387 |
| 1D, then 1H | 204 | 45 % | 23 % | +0.232 | 1.85 | +0.164 | -0.106 |

The larger pairs look better, and only they stay above zero with the lowest costs. That is a lead and no proof: five pairs were looked at, and the best of five
is often lucky. 1W with 4H gave no signal, because eleven months hold too few weeks. The trend, the topics and the kinds of confirmation showed no order that
would hold after so many looks either. PO2, which the book puts near the top, had 49 signals, too few to say anything.

**What this means in the app**, as section 2 said before: the signals are there, the page of SNRZ and every message say that they are not proven, the page says that
the strength did not separate good trades from bad ones, and each signal shows its costs as a part of its risk. No constant was changed.

## 4 In the app

**The template.** Templates, "SNRZ Multi-Timeframe": 1H above, 5m below, on the market that is already on the chart. The layer "SNRZ" can also be switched on by itself
on any chart. While it is on, the general reading is off with this template, so that one chart gives one answer; the owner's mode comes back with the next template.

| Where | What |
|---|---|
| Chart | The zones of the larger bars and the confirmation, entry, stop and both targets of the signal, on each pane of the market |
| Pill under the chart | The answer of the chosen pair: buy, sell, wait at a zone, wait, or too few bars |
| Page of SNRZ | All six pairs, the open signals, the signals of the past, how they went, the costs of this trade as a part of its risk, and what section 3 found |
| Live market | While the layer is on, FOT loads 5m, 15m, 30m, 1H, 4H and 1D of the live market on the chart, 500 bars each. Weeks are built from the days |
| Saved signals | `snrz_signals.json`. See below |
| Messages of the phone | Settings, Notifications, "SNRZ signals": up to five pairs, off until the owner chooses them. Each message has entry, stop, both targets, its age, and that the rules are not proven |
| Master AI | The tool `ReadSnrz` says the same as the page. It makes no order |
| Replay | Only what was known at that time |

**A signal that was written stays.** Live signals are saved with their entry, stop and targets, and these numbers are never changed afterwards. Later bars only add how the
signal went: first target, second target, stop, or out at the entry. Signals remain when the app starts again, and when their bars are no longer loaded. Only the owner can
delete them, on the page. When FOT was closed so long that the bars after a signal are no longer among the loaded ones, the page says that its end is not known,
and it is not counted. The limit is 3,000 signals; then the oldest finished ones go first.

A saved list has two kinds. A signal that FOT saw when it happened may give a message. One that was already past when FOT first read the bars is saved without a message.

**What a closed app can do.** Android decides when FOT may look, at best every 15 minutes. A message says how old its signal is.
A signal that is older than 20 minutes, or than one of its small bars if that is longer, is saved without a message, because its entry is over by then.

## 5 One look at the live market

On 27 December 2026 the live feed of the app read real bars of Binance twice: three markets for 12 minutes, then ten markets for 25 minutes with the same file of saved
signals. This shows that it works. It says nothing about gain.

| Market | Pair | Bar ended | Found | Entry | Stop | Targets | At 23:20 UTC |
|---|---|---|---|---|---|---|---|
| BTCUSDT, sell | 1H, then 5m | 23:05 | 23:05:04 | 49,542.85 | 49,728.23 | 49,357.47 and 49,239.95 | Second target |
| XRPUSDT, sell | 1H, then 5m | 23:05 | 23:05:05 | 0.7960 | 0.7989 | 0.7931 and 0.7905 | Second target |
| DOGEUSDT, sell | 15m, then 5m | 23:05 | 23:05:05 | 0.04833 | 0.04865 | 0.04801 and 0.04738 | First target, the rest runs |

- The entries and the prices after them agree with the bars that the exchange gives on another request.
- The three came in the same minute from one fall of the whole market, so they are one event and not three. Section 3, with 6,464 signals, is what counts.
- The 30 signals of the first look were all there after the restart, with the same numbers.

Run it again: `./gradlew :core:p23:realDataCheck --args="--dir=<folder> --accept-terms --steps=snrzlive --symbols=BTCUSDT,PAXGUSDT --seconds=600"`.

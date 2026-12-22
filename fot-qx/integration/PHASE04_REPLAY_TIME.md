# Phase 04 increment — replay as a point in time, and real instruments in the watchlist

## Defect that was repaired

The replay position was a number of bars. Every pane used the same number, and it stayed the same after
a change of instrument or timeframe. Two panes with different timeframes therefore ended at different
moments, so one of them could show candles that ended after the replay time of the other. After a restart
the same number could mean another candle, because a live series or a long dataset starts elsewhere then.

A replay is now a time (`ChartState.replayAsOfMs`). Every pane shows the candles that had **ended** by it.
A candle that was still running is hidden. The number of bars is only calculated for display.

| Action | Result |
|---|---|
| Another timeframe, instrument or pane | the same moment |
| Restart | the same moment, also for a part of a long dataset |
| A live series that starts again | the pane keeps the candles it has until the replay ends |
| Bars that a frozen plan reserves meanwhile | they disappear, and the replay ends if its time is not inside any more |

Replays that were saved by an earlier version end once with this update. The chart then shows the newest
candles.

## Go to a time

"Go to time" next to the replay buttons takes a UTC time. The chart holds at most 5000 bars of a dataset.
When the time lies outside them, FOT reads the part around it: about 2500 bars before and after. "Exit
replay" brings the newest bars back. A time before the first or after the last candle is refused with
that candle's time. Reserved bars are never read.

## Watchlist

The watchlist showed four made-up prices and said that live data was not configured. It now has three
groups:

- **Live crypto**: the owner's symbols with the newest price, the change over the last 24 finished hours
  and the state of the feed. While the list is open the feed also follows one-hour candles of these
  symbols, one request a minute for each.
- **Imported datasets** that a pane shows.
- **Demo**, marked as made up.

During a replay the list shows no prices, because they are from after the replay time.

## Tests

`ReplayTimeTest`, `LiveDataTest`, `H02DatasetControllerTest`, `ChartEngineTest`.

The dialog around the form is not covered: in the test environment a text field inside a Material dialog
never becomes idle, also without any FOT code. The form itself is tested.

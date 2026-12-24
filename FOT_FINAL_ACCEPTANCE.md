# Final acceptance

State on 24 December 2026. Branch `claude/loving-faraday-5kwiy3` (#53), built on `8d23748` of `main`. What it added is in
[PHASE14](fot-qx/integration/PHASE14_SCENARIOS_AND_SAFETY.md).

**The master directive of 24 December is not complete.** Its table below says for each phase what runs and what is missing. The later
sections describe the work of #47 and #48 and were brought up to date where a number changed.

## The phases of the master directive

"Tested" means unit and interface tests on a computer. **Nothing was verified on a real phone, and no real model used the tools.**

| Phase | State | What is missing |
|---|---|---|
| 0 Audit | Done | |
| 1 to 3 One app, one provider, typed tools | Implemented, integrated, tested | A run with a real model needs a key of the owner |
| 4, 5 Restrained look, chart workspace | Implemented, integrated, tested | The time zone of the chart is always UTC. The look was not judged on a phone |
| 6, 7 Live research with several cursors | Implemented, integrated, tested | Smoothness was not measured on a phone |
| 8 JForex | **Blocked** | A written permission of Dukascopy, a demo account and a test on a phone. [Report](fot-qx/integration/PHASE08_BROKER_COMPATIBILITY.md). Live prices come through the optional [JForex bridge](services/jforex_bridge/README.md), which was not tested with an account |
| 9 Dukascopy binary options | **Unsupported.** The study of such contracts on own data works | The bank publishes no interface for applications |
| 10 Data | Partly | Live forex and metals, and an order book as a stream |
| 11, 12 Discovery, formulas | Implemented, integrated, tested | |
| 13 Evolution of strategies | Implemented, integrated, tested | |
| 14 Backtest | Partly | Margin limits |
| 15 Walk-forward in which the strategy changes | Implemented, integrated, tested, measured on real prices | It stops only as a whole: a run that was killed starts again |
| 16 Failures | Partly | News, and the spread at the moment of a loss |
| 17 Validation | Implemented, integrated, tested | Survivorship is not checked |
| 18 Memory | Implemented, integrated, tested | |
| 19 Strategy library | Partly | Strategies of missions have no file yet. Those of the strategy builder have one and stay after a restart |
| 20 Research screen | Partly | Heat maps of parameters and maps of market states |
| 21 Settings | Partly | App lock, notifications, backup and restore. They are missing in the app, so no switch pretends to offer them |
| 22 Account | Partly: paper trading only | A broker account needs phase 8. **Real orders do not exist in the app** |
| 23 Performance | Partly | No number from a phone. The measurements for a device fit the app again and were not run |
| 24 Security | Implemented, integrated, tested | App lock |
| 25 Tests | Done on a computer | Tests on a real phone |
| 26, 27 Decisions | Done | |
| 28 Release | **Blocked** | A signing key of the owner |

## State of each part

| Part | Implemented | Tested | On real data | On an Android device |
|---|---|---|---|---|
| Master AI chooses and runs tools | Yes | Yes, with scripted models | **Not verified:** no provider key | Not verified |
| Tasks go on after a restart | Yes | Yes, from the stored file | Not needed | Not verified |
| State of the market before the first step, with source, time and limit | Yes | Yes | Not verified | Not verified |
| Drawings of Master AI, with undo; it opens markets, layers and indicators | Yes | Yes | Not needed | Not verified |
| The steps of the AI shown on the chart | Yes | Yes | Not needed | Not verified |
| Stored formulas, indicators of several lines, lists of steps, template drafts | Yes | Yes | Not verified | Not verified |
| One condition in all markets | Yes | Yes | Not verified | Not verified |
| Event core with orders and latency | Yes | Yes | **Yes:** 3,419,864 trades | Not verified |
| Fills from an order book | Yes | Invented books only | Not verified | Not verified |
| One set of rules for fills in backtest, walk-forward, replay and paper trading | Yes | Yes | The candle engine: yes | Not verified |
| Perpetual futures with funding, open interest and long/short ratios; every engine charges the funding | Yes | Yes | **In part:** one month of LTCUSDT, 744 bars, equal to an independent reading. The nine formulas: not yet | Not verified |
| What each part of a rule adds; catalogs that count everything once | Yes | Yes | Not verified | Not verified |
| Patterns without a name, alone, by market state and in groups | Yes | Yes | **Yes:** no more hits than chance | Not verified |
| 22 patterns with a name | Yes | Yes | **Yes:** none of 203 joint tests held | Not verified |
| Range of uncertainty on the chart | Yes | Yes | **Yes:** held in 72.5 to 80.8 percent, 80 was asked | Not verified |
| Evolution of formulas and rules, all items of section 15 | Yes | Yes | In part: search and market states | Not verified |
| Every tried idea counts | Yes | Yes | Not verified | Not verified |
| Mission from one sentence to a rule, an indicator and evidence on the chart | Yes | Yes, on made prices with a known cause | The rules and studies: yes. A year of gold: **no**, no file was at hand | Emulator, Android 15, for the earlier parts |
| Chances of the next bars, with a record | Yes | Yes | **Yes:** better than the usual chances in 84 of 84 tests, by little. No edge in the direction | Not verified |
| Weekly loss limit, bars that shoot away, strategies in a file | Yes | Yes | Not verified | Not verified |
| Live prices, order book snapshots and trades | Earlier work | Yes | Earlier work | Not verified |
| Forex and metals live | No | No | No | No |
| Advanced order flow from a streamed book | No | No | No | No |

Nothing ran on a real phone in this work.

## Checks

| Check | Result |
|---|---|
| All unit and UI tests, on the build machine at `50d14ff`, the last commit with code | 1,849 tests, 0 failed, 9 skipped |
| Release, benchmark, chart and debug builds at `50d14ff` | All four build |
| Android lint at `50d14ff` | No errors, 43 warnings |
| Before this work (`8d23748`) | 1,801 tests, 0 failed, 9 skipped |
| Test on an emulator in Android CI | One crash inside Compose at `50d14ff`, and it passed at the next commit, which changed only documents (DEF-048) |
| All unit and UI tests at `4dc4379` | 1,795 tests, 0 failed, 8 skipped |
| Release, benchmark, chart and debug builds at `4dc4379` | All four build |
| At the end of #48, at `bc3727b` | 1,760 tests, 0 failed, 8 skipped |
| All unit and UI tests, on the build machine at `6c96dd1` | 1,719 tests, 0 failed, 8 skipped |
| All unit and UI tests on the state just before `ef39c11` | 1,758 tests, 3 failed, 8 skipped. The three were repaired. Their classes and all tests of `core:model`, `core:autonomous` and `core:p23` passed afterwards. |
| At the end of #47 (`d776ebf`) | 1,560 tests, 0 failed, 8 skipped |
| Before this work (`ce591f9`) | 1,479 tests, 0 failed, 8 skipped |
| Android lint at `4dc4379` | No errors, 42 warnings |
| 17 guard scans, among them the Python tests of the services and the Go tests of the Bitfinex adapter | Pass |
| Android CI | See the pull request. This file does not repeat its state, because it can change after this text |

The 9 skipped tests were skipped before this work too.

Tests that changed, each for a reason:

- The number of registered tools rose from 34 to 44.
- The invented exchange of the tests ignored the end of the time that was asked for. It honours it now, as Binance does, so a scan of a
  past time expects an answer for BTCUSDT too, with the last bar that had ended by then.
- Four main screens became three, so the tests of the navigation expect three.
- Trials on another timeframe of the same prices count since #47, so two expected counts rose.
- `ResearchProtocol.ENGINE` rose from 3 to 5, so stored plans run again and one stored record hash changed.
- The second backtest engine is gone. Its tests check the engine in use, with the same bars and the same numbers. One rule differs and
  has its own test: a rule that is still true at the close of the exit bar buys at the next open, where the first engine waited.
- Two tests of the fold splitter of that engine went with it. The splitter in use has its own tests and a comparison with the old
  boundaries in more than 500 cases (`FoldPlanParityTest`).

## Backtest and paper trading

- `BarRules` decides about stops, targets, gaps and sizes in the backtest, the walk-forward, the replay and paper trading. 1,000 random
  cases gave the same 44,528 backtest trades and 27,383 paper trades before and after the change.
- 400 random cases: paper trading makes the trades of the backtest, also when the session is saved and opened again on the way
  (`ExecutionPropertiesTest`).
- The event core matches orders with its own code and makes the trades of the candle engine from the same bars, with the same funding
  on a perpetual (`EventEngineTest`).
- On real single trades both made the same number of trades for each strategy, except one with 15 against 14.

## Counts

- 44 tools are registered. 43 give a result on the phone, and 1 needs a computer.
- A model gets 37 tools, and 40 when the owner allows it to read the simulated account and its notes.
- 67 roles, of which 66 have a working engine. The role for news has no source.
- 72 capabilities: 61 verified, 3 partial, 1 unconnected, 4 missing, 3 blocked.
- 443 formula names in the library are 381 different signals.
- 57 repositories were checked at fixed commits: 11 ideas built independently, 3 integrated earlier, 13 kept as reference, 18 deferred, 12
  rejected. Source files were read for 34 of them.
- 48 defects found since #47: 43 repaired, 2 measured and kept as they are, 2 open, 1 blocked.

## Performance

On the build machine: 3 to 6 seconds for six pattern studies on 9,988 bars, and about one second to replay three days with 3.4 million
trades for one strategy. The mission of the instruction on 75,000 bars took about 35 seconds. Memory, battery and speed on a phone were
not measured. Rust was not added, because no measurement asks for it.

## Release file

| | |
|---|---|
| File | `app/build/outputs/apk/release/app-release-unsigned.apk`, from `./gradlew :app:assembleRelease` |
| Version | 0.3.0 (code 5), `com.fot.app`, for Android 7 and later |
| Size | 26,778,981 bytes |
| SHA-256 | `aeb159cb507cd79b360de938e41b16b4a2cb911f0481791ab927836db6dddcdc` |
| Built at | `50d14ff`. Later commits of this work change only documents, unless the pull request says otherwise |
| Signature | **None.** A phone does not install it |
| Installed | Never |

A test build of the same commit (`app-debug.apk`, signed with the public debug key) can be installed for a trial. It is not a release.

## Open and blocked

| What | Needs |
|---|---|
| Real test of Master AI | A provider key of the owner and a small money limit |
| A year of XAUUSD in five-minute bars | A file that the owner imports, for example from Dukascopy |
| Forex and metals live | An application that the owner registers at cTrader, or a contract for Dukascopy FIX |
| JForex | A written permission of Dukascopy and a demo account of the owner |
| Streamed order book | Access to the stream host of an exchange in the environment of this work |
| Signed release | A signing key of the owner |
| Real phone | The owner, or a phone in a test service |

The open defects are in [FOT_DEFECT_REGISTER.json](FOT_DEFECT_REGISTER.json). The terms of the Binance archives allow personal use only.
Selling FOT with this data needs a licence from Binance.

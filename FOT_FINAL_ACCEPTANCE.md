# Final acceptance

State on 23 December 2026. Pull request [#48](https://github.com/hamahasan441-png/FOT/pull/48), branch `ccr-21327d9d-lsgusq`,
built on `d1005d6` of `main`, which holds #47. Before both pull requests `main` was at `ce591f9`.

**The instruction is not complete.** What can be built and tested on a computer runs and is tested. Open are more live sources
(phase E), order flow from a streamed book (F), a real model in the loop, a real phone and a signed release (L). Each needs
something from the owner, named at the end.

## State of each part

| Part | Implemented | Tested | On real data | On an Android device |
|---|---|---|---|---|
| Master AI chooses and runs tools | Yes | Yes, with scripted models | **Not verified:** no provider key | Not verified |
| Tasks go on after a restart | Yes | Yes, from the stored file | Not needed | Not verified |
| State of the market before the first step, with source, time and limit | Yes | Yes | Not verified | Not verified |
| Drawings of Master AI, with undo; it opens markets, layers and indicators | Yes | Yes | Not needed | Not verified |
| The steps of the AI shown on the chart by light | Yes | Yes | Not needed | Not verified |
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
| Live prices, order book snapshots and trades | Earlier work | Yes | Earlier work | Not verified |
| Forex and metals live | No | No | No | No |
| Advanced order flow from a streamed book | No | No | No | No |

Nothing ran on a real phone in this work.

## Checks

| Check | Result |
|---|---|
| All unit and UI tests, on the build machine at `6c96dd1` | 1,719 tests, 0 failed, 8 skipped |
| All unit and UI tests on the state just before `ef39c11` | 1,758 tests, 3 failed, 8 skipped. The three were repaired. Their classes and all tests of `core:model`, `core:autonomous` and `core:p23` passed afterwards. Lint and the release build were not repeated after `6c96dd1` |
| At the end of #47 (`d776ebf`) | 1,560 tests, 0 failed, 8 skipped |
| Before this work (`ce591f9`) | 1,479 tests, 0 failed, 8 skipped |
| Android lint | No errors, 39 warnings |
| 17 guard scans, among them the Python tests of the services and the Go tests of the Bitfinex adapter | Pass |
| Android CI | See the pull request. This file does not repeat its state, because it can change after this text |

The 8 skipped tests were skipped before this work too.

Tests that changed, each for a reason:

- The number of registered tools rose from 34 to 41.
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

- 41 tools are registered. 40 give a result on the phone, and 1 needs a computer.
- A model gets 34 tools, and 37 when the owner allows it to read the simulated account and its notes.
- 67 roles, of which 66 have a working engine. The role for news has no source.
- 63 capabilities: 54 verified, 3 partial, 1 unconnected, 3 missing, 2 blocked.
- 443 formula names in the library are 381 different signals.
- 57 repositories were checked at fixed commits: 11 ideas built independently, 3 integrated earlier, 13 kept as reference, 18 deferred, 12
  rejected. Source files were read for 34 of them.
- 43 defects found in this work: 39 repaired, 2 measured and kept as they are, 1 open, 1 blocked.

## Performance

On the build machine: 3 to 6 seconds for six pattern studies on 9,988 bars, and about one second to replay three days with 3.4 million
trades for one strategy. The mission of the instruction on 75,000 bars took about 35 seconds. Memory, battery and speed on a phone were
not measured. Rust was not added, because no measurement asks for it.

## Release file

| | |
|---|---|
| File | `app/build/outputs/apk/release/app-release-unsigned.apk`, from `./gradlew :app:assembleRelease` |
| Version | 0.3.0 (code 5), `com.fot.app`, for Android 7 and later |
| Size | 19,645,635 bytes |
| SHA-256 | `ff39a157514a511c7caa36fcf2b72bbfb22d330503c53f0aaf35528258683192` |
| Built at | `6c96dd1`. Later commits change code too (`bdb0dc2`, `99d7b1e`, `2c17a03`, `ef39c11`), and no file was built from them |
| Signature | **None.** A phone does not install it |
| Installed | Never |

A test build of the same commit (`app-debug.apk`, signed with the public debug key) can be installed for a trial. It is not a release.

## Open and blocked

| What | Needs |
|---|---|
| Real test of Master AI | A provider key of the owner and a small money limit |
| A year of XAUUSD in five-minute bars | A file that the owner imports, for example from Dukascopy |
| Forex and metals live | An application that the owner registers at cTrader, or a contract for Dukascopy FIX |
| Streamed order book | Access to the stream host of an exchange in the environment of this work |
| Signed release | A signing key of the owner |
| Real phone | The owner, or a phone in a test service |

The open defects are in [FOT_DEFECT_REGISTER.json](FOT_DEFECT_REGISTER.json). The terms of the Binance archives allow personal use only.
Selling FOT with this data needs a licence from Binance.

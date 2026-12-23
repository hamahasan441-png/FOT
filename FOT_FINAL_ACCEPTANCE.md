# Final acceptance

State on 23 December 2026. Pull request [#47](https://github.com/hamahasan441-png/FOT/pull/47), branch `ccr-21327d9d-lsgusq`,
built on `ce591f9` of `main`.

**The instruction is not complete.** The agent, the event core, the counting of trials, the pattern study, stored formulas and
steps, and drawings run and are tested. More live data sources, advanced order flow and new kinds of evolution are not done.

## State of each part

| Part | Implemented | Tested | On real data | On an Android device |
|---|---|---|---|---|
| Master AI chooses and runs tools | Yes | Yes, with scripted models | **Not verified:** no provider key | Not verified |
| Tasks go on after a restart | Yes | Yes, from the stored file | Not needed | Not verified |
| Drawings of Master AI, with undo | Yes | Yes | Not needed | Not verified |
| Stored formulas and lists of steps | Yes | Yes | Not verified | Not verified |
| Event core with orders and latency | Yes | Yes | **Yes:** 3,419,864 trades | Not verified |
| Fills from an order book | Yes | Invented books only | Not verified | Not verified |
| Patterns without a name | In part | Yes | **Yes:** 60 studies on five markets, no more than chance | Not verified |
| Every tried idea counts | Yes | Yes | Not verified | Not verified |
| Research missions, key and budget after a restart | Earlier work | Yes | Earlier work | Emulator, Android 15 |
| Live prices, order book snapshots and trades | Earlier work | Yes | Earlier work | Not verified |
| Forex and metals live | No | No | No | No |
| Advanced order flow from a streamed book | No | No | No | No |
| New kinds of evolution | No | No | No | No |

Nothing ran on a real phone in this work.

## Checks

| Check | Result |
|---|---|
| All unit and UI tests, on the build machine at `d776ebf` | 1,560 tests, 0 failed, 8 skipped |
| Before this work, at `ce591f9` | 1,479 tests, 0 failed, 8 skipped |
| Android lint | No errors |
| Guard scans, Python tests of the services, Go tests of the Bitfinex adapter | Pass |
| Android CI on `d776ebf`, the last commit that changes the app | Both runs passed: tests, APK files, lint |
| Android CI on `b50eb8e` and `ab3a96e` | Two runs each: one passed, one failed |
| Emulator test of storage and restart (`QX Android persistence`) up to `d776ebf` | Passed |

The 8 skipped tests were skipped before this work too. The two failed runs had the same cause: a server refused one file that the test
library loads itself. `bbe7b18` lets Gradle load it. For its CI result see the pull request.

No test was removed. These expected values changed, each for a reason:

- The number of registered tools rose from 34 to 38 (three test files).
- Trials on another timeframe of the same prices now count, so two expected counts rose.
- `ResearchProtocol.ENGINE` rose from 3 to 4, so one stored record hash changed.

## Backtest and paper trading

- 400 random cases: paper trading makes the trades of the backtest, also when the session is saved and opened again on the way
  (`ExecutionPropertiesTest`).
- The event core makes the trades of the candle engine from the same bars (`EventEngineTest`).
- On real single trades both made the same number of trades for each strategy, except one with 15 against 14.
- Paper trading still has its own code for fills (DEF-014).

## Counts

- 38 tools are registered. 34 give a result on the phone, 3 change nothing, and 1 needs a computer.
- A model gets 29 tools, and 32 when the owner allows it to read the simulated account and its notes.
- 67 roles, of which 66 have a working engine. The role for news has no source.
- 57 repositories were checked at fixed commits: 9 ideas built independently, 3 integrated earlier, 14 kept as reference, 19 deferred, 12
  rejected. Source files were read for 34 of them.
- 22 defects: 12 repaired, 9 open, 1 blocked.

## Performance

On the build machine: 3 to 6 seconds for six pattern studies on 9,988 bars, and about one second to replay three days with 3.4 million
trades for one strategy. Memory, battery and speed on a phone were not measured. Rust was not added, because no measurement asks
for it.

## Release file

| | |
|---|---|
| File | `app/build/outputs/apk/release/app-release-unsigned.apk`, from `./gradlew :app:assembleRelease` |
| Version | 0.3.0 (code 5), `com.fot.app`, for Android 7 and later |
| Size | 19,367,107 bytes |
| SHA-256 | `f7d6c66cc8e3ebe72e5ad5665f6e1c37a0cc56407e52d2eaaab60c15d535cce0` |
| Built at | `d776ebf`. Later commits change only tests, build settings of tests, and documents |
| Signature | **None.** A phone does not install it |
| Installed | Never |

The file is aligned and not debuggable. A search for keys of common services found none. Another machine may build a file with another
checksum. The debug file of CI can be installed for a trial.

## Open and blocked

| What | Needs |
|---|---|
| Real test of Master AI | A provider key of the owner and a small money limit |
| Forex and metals live | An application that the owner registers at cTrader, or a contract for Dukascopy FIX |
| Streamed order book | Access to the stream host of an exchange in the environment of this work |
| Signed release | A signing key of the owner |
| Real phone | The owner, or a phone in a test service |

The open defects are in [FOT_DEFECT_REGISTER.json](FOT_DEFECT_REGISTER.json). The terms of the Binance archives allow personal use only.
Selling FOT with this data needs a licence from Binance.

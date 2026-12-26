# OMEGA: checklist

The order of the work. `docs/OMEGA_TRACEABILITY.md` says for each requirement which code and tests prove it, and
`docs/OMEGA_WORKLOG.md` says what was run and what comes next. A box is ticked only when its tests ran and passed.

## A. Audit and baseline
- [x] Read the contract, the code, the open defects and the owner's decisions (`docs/OMEGA_AUDIT.md`)
- [x] One row for each requirement, checked by `tools/omega/check_traceability.py`
- [x] All unit tests, lint, APK builds, scans and service tests once before the first change
- [x] The checker runs in CI

## B. Build, crashes, security
- [x] Failures of the baseline: there were none (1,950 tests, 0 failed, 0 lint errors, see the worklog). The defects that the audit found are lines of their own
- [x] Look ahead in the invalidation price of a structure break (OA-07)
- [x] Errors that `runCatching` drops are kept where they matter
- [x] Scan for keys in every file
- [x] Known problems of the libraries, asked in CI (first real answer: 158 libraries, none has a known problem)
- [x] Old saved data still loads (missions, plans, settings, database): `OldFilesTest`, `DatabaseMigrationTest`
- [x] DEF-048 looked at again

## C. Data and providers
- [x] The ten kinds of events, checks and flags
- [x] Order, duplicates, holes and restart of numbered streams
- [x] Order book from a snapshot and its changes (DEF-015)
- [x] Stream of trades, best prices and book of the exchange, with the old way as the fallback
- [x] Bid and ask ticks saved in checked daily files, and given to the event simulator
- [x] Contracts with tick, multiplier, currency, sessions, expiry
- [x] Futures joined without a look ahead
- [x] Trades of one market are never the order flow of another
- [x] Screen with the true state of each source
- [x] Real market or empty state at the first start

## D. Chart, UI, performance
- [x] Layout, texts and gestures of the chart without repeated work
- [x] Frame times p50, p95, p99 and jank in Diagnostics
- [x] Smart, Pro and X on the same chart and state
- [x] Tentative and confirmed signals, saved once
- [x] Mission form and OMEGA Lab
- [x] Settings: profiles, storage, deletion, notifications

## E. Engines
- [x] Contract, registry and bus of the 24 engines
- [x] Engines 1 to 4, 5 to 8, 9 to 12, 13 to 16, 17 to 20, 21 to 24
- [x] Evidence graph and World Model
- [x] No result changes when later bars come, tested for each engine
- [x] The engines, the World Model and the saved signals on the screens

## F. Master AI
- [x] Provider adapters with streaming, limits, cost and usage
- [x] Mission, inventory, compute and compare tools
- [x] Voice on every screen
- [x] Hostile texts give no permission

## G. Mission, simulator, validation
- [x] Exact dates, frozen baseline, state machine
- [x] Strategy DNA, operators, archive, loops for parameters, structure and discovery
- [x] Fourth loop: the choice of the method
- [x] Hypothesis graph and conditions for a new test
- [x] Multiplier, margin, currency, sessions in the simulator
- [x] All stress tests, export, same result on a rerun

## H. Paper, demo, risk
- [x] Full gate, kill switch, order IDs, reconciliation
- [x] Locked demo adapter; no code for orders with real money
- [ ] Trial of the demo adapter on a demo account (BLOCKED: needs the owner's account)

## I. Release
- [x] Profiles, process death, low storage, lost network, refused permissions, on the computer
- [ ] Clean build, lint, all tests, release APK with checksum
- [ ] Second pass over the contract and the final report

## Acceptance list of the contract (section 13)
Each line is ticked in the last pass only.
- [ ] Existing features inventoried and preserved or migrated
- [ ] Three screens, one chart, Smart/Pro/X, fullscreen Lab, voice and text
- [ ] 24 engines wired, tested, aware of what data they have
- [ ] One Master AI, seven layers, four loops, chosen provider and model
- [ ] Real provenance, authorised adapters, no server of our own
- [ ] Exact dates, one instrument, optional idea, ZIP import, budgets
- [ ] Live view of the research, pause, resume, cancel, checkpoints
- [ ] Frozen baseline, hypothesis graph, DNA, formulas, negative knowledge, meta learning, champion and challenger
- [ ] No repaint, saved signals, no second alert, no leak
- [ ] Costs, walk-forward, untouched holdout, stress, same result again
- [ ] Paper, demo and real apart, fixed risk gate, safe keys
- [ ] Smooth UI measured under load, accessible, adapts to the device
- [ ] No made data or results, no dead controls, no silent failures
- [ ] Regression tests, release build, evidence, known limits

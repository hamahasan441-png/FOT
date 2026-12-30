# 11 — Decisions Required from the Owner

The roadmap (`08`) can start without most of these. Wave 0 (G01, G02, R01, H01) needs no decision. Each entry gives the question, the options, a recommended default, what the decision blocks, and what proceeds without it. A package that depends on an open decision uses the stated default, marks it **PROVISIONAL** in its evidence report, and changes nothing that would be hard to reverse.

The 20 D13 decisions from Phase 1 (`fot-p1/registers/decision_register.json`) remain **UNDECIDED**. This document does not decide them. §2 lists the ones that V5 packages touch and how each package stays neutral.

## 1. New decisions raised by V5

> **Owner decision (2026-12-18):** the owner accepted all recommended defaults in this section ("I accept all recommended defaults in 11_DECISIONS_REQUIRED.md"). Each entry below is recorded as **DECIDED** on 2026-12-18 with the recommended default named. Packages that already shipped a PROVISIONAL default (none before 2026-12-18: G01 uses no decision) must now use these values.

### V5-DEC-01 — Visual identity and palette

- **Status:** **DECIDED** — 2026-12-18. Owner accepted the recommended default: (a) adopt `06 §1` as specified.
- **Question:** Adopt the unified "FOT Obsidian" palette (`06 §1`): obsidian and graphite surfaces, restrained gold accent, orange warning, re-measured muted text, ask and VWAP moved off gold. This replaces both the teal P2 theme and the current Institutional gold theme.
- **Options:** (a) adopt `06 §1` as specified; (b) adopt with named changes; (c) keep two themes (not recommended: the audit shows they read as two products, V-13).
- **Recommended default:** (a). All proposed text roles pass WCAG AA (`python3 tools/v5/contrast_check.py`).
- **Blocks:** D02 (identity migration).
- **Proceeds without it:** D01 (zero-diff token refactor), D03, D04, D05, and all backend tracks.

### V5-DEC-02 — Information architecture and navigation grouping

- **Status:** **DECIDED** — 2026-12-18. Owner accepted the recommended default: (a) approve `05` as written (six groups plus System; phone bar Home · Trade · Intelligence · Research · More; large desktop displays means Android large-screen and desktop windowing, not a separate desktop application).
- **Question:** Approve the six groups plus System (`05 §1`), the phone bottom bar Home · Trade · Intelligence · Research · More, and the meaning of "large desktop displays": Android large screens and desktop windowing, not a separate desktop application.
- **Options:** (a) approve `05` as written; (b) approve with a different phone bar; (c) a different grouping.
- **Recommended default:** (a).
- **Blocks:** N01 group values (provisional values allowed), N02 (shell).
- **Proceeds without it:** G, D, C, H and R tracks.
- **Related:** D13-13 (phone/tablet layout priorities) stays UNDECIDED. V5-DEC-02 fixes only the navigation structure, not which features a phone prioritises.

### V5-DEC-03 — Retire the "25 canonical screens" contract

- **Status:** **DECIDED** — 2026-12-18. Owner accepted the recommended default: (c) approve changing the contract to "all 25 legacy screen IDs still resolve to a destination"; fixture screens survive only behind the explicit Demo data source and are retired only after their replacements are certified (Q04).
- **Question:** Earlier phases treated the 25 P2 screens as canonical (`NavigationAndShellTest.kt:89-96`, the More hub, guard scans). V5 consolidates them into 30 workspaces backed by real engines. Approve changing the contract to "all 25 legacy screen IDs still resolve to a destination", with fixture screens retired only after their replacements are certified (Q04).
- **Options:** (a) approve; (b) keep the 25 screens permanently alongside the 30 workspaces (doubles maintenance; keeps fixture screens in navigation); (c) approve, but keep the fixture screens as Demo-mode previews.
- **Recommended default:** (c): fixtures survive only behind the explicit Demo data source.
- **Blocks:** N01 test change (until approved, N01 keeps the old assertion and adds the new one), N03 (dissolving the Quant OS chip shell), Q04 (retirement).
- **Proceeds without it:** everything else. Legacy routes remain as aliases.

### V5-DEC-04 — Minimum text sizes

- **Status:** **DECIDED** — 2026-12-18. Owner accepted the recommended default: (a) 11sp minimum UI text and 10sp for chart axis text.
- **Question:** Set the minimum UI text at 11sp and chart axis text at 10sp (`06 §2`). Today 407 text sizes are below 11sp (`01 §5.2`), many at 8–9.5sp.
- **Options:** (a) 11sp UI / 10sp chart axis; (b) 12sp UI / 10sp chart; (c) keep the dense Institutional sizes (not recommended: fails legibility at arm's length and conflicts with A4 at 200%).
- **Recommended default:** (a). It keeps the terminal dense while meeting legibility.
- **Blocks:** D02 typography migration.
- **Proceeds without it:** D01, D03 (components take sizes from tokens, so the value can change later in one place).

### V5-DEC-05 — Device lab and performance budgets

- **Status:** **DECIDED** — 2026-12-18. Owner accepted the recommended default: (b) a cloud device farm (for example Firebase Test Lab) for automated runs plus at least one owned device for manual TalkBack and thermal checks, with the performance budgets as proposed in `10 §4`.
- **Question:** Name the physical reference devices (`10 §2.2`) and accept the proposed performance budgets (`10 §4`).
- **Options:** (a) four devices as proposed (low-end, mid-range, tablet or foldable, large screen); (b) a cloud device farm (for example Firebase Test Lab) for automated runs plus at least one owned device for manual TalkBack and thermal checks; (c) no devices (Q01 and Q02 stay NOT TESTED; the release gate cannot pass).
- **Recommended default:** (b) for coverage, with budgets as proposed in `10 §4`.
- **Blocks:** device rows of Q01 and Q02; therefore Q03 and Q04 certification.
- **Proceeds without it:** all implementation; JVM and emulator measurements (labelled non-acceptance).

### V5-DEC-06 — Statistical validation thresholds

- **Status:** **DECIDED** — 2026-12-18. Owner accepted the recommended default: (a) accept the default statistical policy (`07 §5`), versioned as `StatPolicy` v1 and shown in every verdict.
- **Question:** Accept the default statistical policy (`07 §5`): PBO ≤ 0.2; deflated Sharpe ≥ 0.95; embargo = maximum holding period; minimum trades and folds; stability fragility margin; block-bootstrap run cap 2,000.
- **Options:** (a) accept defaults; (b) stricter (fewer strategies pass; less overfitting risk); (c) looser (not recommended).
- **Recommended default:** (a), versioned as `StatPolicy` v1 and shown in every verdict, so a later change is visible and auditable.
- **Blocks:** nothing technically. R02 ships with PROVISIONAL thresholds. Tier T5 transitions (R03, R04) use them, so findings promoted before the decision carry the provisional policy version.
- **Proceeds without it:** all R work.

### V5-DEC-07 — Optimizer allowlist governance and human confirmation

- **Status:** **DECIDED** — 2026-12-18. Owner accepted the recommended default: (1a) owner-only additions to the optimizer allowlist, with bounds and rationale recorded in a versioned policy file; (2c) typed confirmation phrase for promotion and two-step confirm with consequence text for rollback.
- **Question:** (1) Who may add a parameter to the optimizer allowlist (today only `valueAreaPct`, `V4Evolution.kt:437`) and with what evidence? (2) Should promotion and rollback require a typed confirmation phrase in the dialog, or a two-step confirm? Today the code supplies the phrase itself (`AutonomousController.kt:583`), and rollback has no confirmation at all (`02 §6`).
- **Options for (1):** (a) owner-only, with bounds and rationale recorded in a versioned policy file; (b) owner or a named reviewer.
- **Options for (2):** (a) typed phrase for promotion and rollback; (b) two-step confirm with consequence text; (c) typed phrase for promotion, two-step confirm for rollback.
- **Recommended default:** (1a) and (2c).
- **Blocks:** R07 policy content (the mechanism ships with "owner-only, no change to today's allowlist").
- **Proceeds without it:** R07 mechanism, W03.

### V5-DEC-08 — Screenshot tests

- **Status:** **DECIDED** — 2026-12-20. Owner instruction: no screenshot work, and remove the screenshot tests ("i dont want screnschot remove this test").
- **Effect:**
  - Removed the Roborazzi screenshot tests (`*ScreenshotsTest.kt`, `ScreenshotMatrix.kt`, `ScreenshotSupport.kt`), the 809 committed baselines under `app/src/test/screenshots/`, the Roborazzi Gradle plugin and dependencies, and the CI verify/record steps and the `record_baselines` dispatch input.
  - The G01 visual-regression gate (`08`, `10 §1`, `10 §2.1`) is therefore retired. Visual acceptance items in later prompts ("baselines", "before/after") are not produced.
  - Behaviour, layout and accessibility stay covered by the Robolectric UI tests (semantics, test tags, measured chrome).
  - The documentation images under `fot-p2*/visual`, `fot-v3`/`fot-v4` `visual/` that the phase scans check are kept; they are not tests.

### V5-DEC-09 — Unique animations and a premium fantasy look

- **Status:** **REPLACED** by V5-DEC-10 on 2026-12-24. Decided on 2026-12-23 by an owner instruction (Sorani Kurdish), in English: unique animations for the actions and movements; the steps that the AI does on the chart shown with extraordinary, stunning animations; the tools, indicators and drawing tools in an amazing, fantasy style; a premium and fantasy design for everything.
- **Effect:**
  - `06 §8` no longer forbids looping movement in general. A light may loop only while something real happens (Master AI works, data loads, a live feed runs) and stops with it. `06 §11` describes the look.
  - The Obsidian look gets glass, gold and light through one token group, `FotFxTokens`. High contrast and the legacy looks stay flat, without any glow or gradient.
- **What does not change, because the numbers of the app must stay honest:**
  - No price, bar, volume or indicator value moves between two states. A drawing or an indicator is only revealed, and it ends in exactly the lines that the chart draws without movement.
  - The chart shows a step of Master AI only when that step ran. A step has its text beside its light, and a failed step looks and reads different from a finished one.
  - Text keeps at least the contrast of `06 §1`, and Reduce Motion shows the end of every movement at once.

### V5-DEC-10 — A restrained look, live research on the chart, three main screens

- **Status:** **DECIDED** — 2026-12-24. The master engineering directive of the owner asks for a professional, restrained workspace ("No fantasy animation. No excessive gradients. No neon effects. No decorative AI avatars."), for research that is seen on the chart while it runs, and for three main screens: Chart, Research and Settings.
- **Effect:**
  - It replaces V5-DEC-09. Glass, gold, glows, orbs, sparks and moving lights are gone. `FotFxTokens` holds sizes and times only, and every colour comes from `FotColorTokens`.
  - A movement says that something changed. A drawing appears in 280 ms and the chart moves in 320 ms. Nothing loops, and Reduce Motion shows the end at once.
  - What moves on the chart while Master AI works comes from events of the engines (`core.autonomous.live`): bars that are tested, trades, windows, findings, and one cursor for each part that works. No event, no movement.
  - The main screens are Chart, Research and Settings. Research holds the areas Research, Analysis and Memory, and a list opens each section. Earlier routes and saved layouts still work. Master AI is a sheet over every screen, and the screen behind it stays visible.
  - One bar stands above the chart. All other controls are in a toolbox that opens on demand. The full chart hides the bars of the shell. It is the only place without the provenance badge, and its own line names the source of the prices; `tools/v5/scan_shell.py` checks both. On a phone of 412 × 915 dp the chart takes 79 % of the screen with the bars and 94 % without them (`N02AppShellPhoneTest`).
- **What does not change:** the rules of V5-DEC-09 for honest numbers. No price, bar or value moves between two states, a step is shown only when it ran, and colour is never the only difference.
- **Speed and result:** the engine is the same with and without a view. The pace only adds waiting between bars, and only while the chart is on the screen (`LiveResearchTest`, `LiveMissionTest`).

### V5-DEC-11 — Brokers: an edge without a connection

- **Status:** **DECIDED** — 2026-12-24, under the master engineering directive ("report it honestly and preserve a clean adapter interface").
- **Effect:** JForex is blocked and Dukascopy binary options are not supported. `BrokerAdapter` holds the state and the reason of every function. The measurements are in `fot-qx/integration/PHASE08_BROKER_COMPATIBILITY.md`.
- **Reason:** the official SDK is the desktop client, states no licence for another app, and was never tried on a phone. For binary options no interface for applications exists.
- **What would change it:** a written permission of Dukascopy and a demo account of the owner, or a FIX contract.
- **Later on the same day:** V5-DEC-13 adds live prices through a bridge that the owner runs. The state of the functions in `BrokerAdapter` did not change, because the bridge is a source of prices.

### V5-DEC-12 — A strategy that changes between the tests of a walk-forward

- **Status:** **DECIDED** — 2026-12-24, under the master engineering directive.
- **Effect:** `EvolvingWalkForward` trains, checks, freezes one version, tests it, and looks at the losing trades of the finished test. They choose which changes of a fixed list are tried next. A change is taken only when it wins in training and in the check, on bars before the next test.
- **Why the comparison with two others:** the rule of the change is a part of the strategy that is tested. The strategy that never changes shows whether changing helped. The strategy that changes by lot shows whether the look at the failures helped.
- **Limits:** below 30 test windows no difference is claimed. The kinds of failure are observations and no proven causes. The result is research on development bars and promotes nothing.

### V5-DEC-13 — Live prices of Dukascopy: the official SDK in Termux, and the page of the bank

- **Status:** **DECIDED** — 2026-12-24, by the owner, who asked for live Dukascopy data with a demo and a live login, without a VPS.
- **Effect, prices:** `services/jforex_bridge` runs in Termux on the same phone. The owner downloads the official SDK from Dukascopy and logs in there. FOT asks `127.0.0.1:47615` with a pairing code and gets candles and the offer. The bridge has no function for orders. FOT never sees the login. The bridge is optional: FOT works without it.
- **Effect, web platform:** Settings > Market data opens JForex Web of the bank in a visible browser view. FOT reads nothing from it.
- **Guard:** `tools/phase2/scan_phase2.py` and the network security config allow cleartext for `127.0.0.1` only, in one file and with one port. The two login pages of the bank are allowed in one file.
- **Rejected:** collecting the token of the bot check of `jetta.dukascopy.com` in a hidden browser view and sending it with own requests. It goes around a block of the bank, and the terms of the bank forbid automated tools on its pages.
- **Not tested:** the login, live prices and the whole way on a phone. The build environment has no account.
- **Later on the same day:** the owner started the bridge in Termux, and the login server of the bank accepted the demo account.

### V5-DEC-14 — The JForex SDK inside the app

- **Status:** **DECIDED** — 2026-12-24, by the owner, who wants live and past Dukascopy prices inside FOT without Termux.
- **Effect:** Settings > Market data > Dukascopy > Inside FOT downloads the official SDK from the public repository of the bank and from Maven Central (`core/p23/src/main/resources/jforex/sdk.lock`, the same SHA-256 as the bridge). D8 of Google, which FOT now carries, turns it into Android code once on the phone. FOT loads it in a class loader of its own and drives it by reflection, so FOT is built without any part of it. The owner logs in with a demo account; login and password stay in memory and are never stored. After the login FOT lists every instrument of the account.
- **Same edge as the bridge:** the in-app answers go through `JForexBridgeSource`, so the checks of every answer, the feed and the screens are the same. There is no function for orders.
- **Limits:** Android 8 or later. A live account needs a PIN picture, which the SDK makes with desktop Java that Android lacks, so live accounts use the Termux bridge. The chart window of the SDK is refused on purpose. The app is larger by the size of D8.
- **Guard:** `tools/phase2/scan_phase2.py` allows the two download sources in `JForexSdk.kt` and the two login files in `JForexEngine.kt`.
- **Rejected again:** the hidden token of the bot check of the bank, as in V5-DEC-13.
- **Desktop parts of Java (2026-12-26):** on the phone of the owner the demo login ended with `NoClassDefFoundError: java/lang/management/ManagementFactory`. Once the login server answers, the SDK builds its transport client, which registers statistics of itself with `java.lang.management`, and Android has no such package. Before D8 runs, `SdkRewriter` now changes in the class files of the SDK the names of five desktop packages that Android lacks (`java.lang.management`, `javax.management`, `javax.naming`, `java.rmi`, `sun.security.action`) to stand-ins of FOT under `com.fot.core.p23.marketdata.live.jforex.shim`, which the class loader of the SDK takes from the app. The stand-ins answer as a desktop Java on which no monitoring tool runs: statistics are kept in memory and read by nobody, and a lookup finds nothing. Only names in the constant pool change; no code of prices, login or orders is touched. A phone that turned the SDK into Android code before turns it again once, because the stamp of `JForexDexer` holds the version of the rewriting.
- **Not tested:** the SDK on Android itself. The build environment has no phone and no account, and the login server of the bank is not reachable from it. On a Java without `java.management`, `java.naming` and `java.rmi`, the unchanged SDK fails with the error of the phone when it builds its transport client, and the rewritten SDK builds it (`SdkRewriterSdkCheck`). The login itself reaches the first network call. Steps after the answer of the login server can still need a desktop part that no test here reaches.

### V5-DEC-15 — A finished test is played on the chart, and quick actions below it

- **Status:** **DECIDED** — 2026-12-24, by the owner, who approved a prototype with this playback and asked to build it into the app, the chart first.
- **Effect:**
  - A backtest or a walk-forward that the owner starts plays on the chart: play and pause, three speeds, one bar on or back, the trade before and the next trade, and a line of the whole run that can be dragged. The later bars are not on the chart. The place after the last known bar says "Not known yet".
  - Each bar names the step of the engine (Watch, Signal, Fill, Manage, Exit) and says in one sentence what happened. The cursor of the engine stands at the bar and the price of that step. In a walk-forward it is called Learner on the learning bars and Tester on the unseen bars.
  - The walk-forward of the chart now has something to learn: nine settings of stop and target in each window. The best one on the learning bars is tested on the bars after them. All nine count as tried (`ShownTrials`), so a later test on the same prices corrects for them. A long series gets longer windows and at most eight of them; the 240 demo bars keep their windows of 90 and 45 bars.
  - One row of quick actions stands below the chart: Backtest, Walk forward, Plan trade, Structure, Practice and the strategy. It is not there on a low window, in the full chart or while a run plays.
- **What it changes in V5-DEC-10:** on a phone of 412 × 915 dp the chart takes 72 % of the screen with the bars (79 % before) and still 94 % without them. The least that `N02AppShellPhoneTest` allows stays 70 %.
- **What does not change:** every number is the one of the engine, and no value moves between two states. `RunPlaybackTest` runs the same test on a series that ends earlier and compares every place: later bars change nothing that is shown before them. A run plays only after the owner started it, and with Reduce Motion it waits for the owner. Below 30 windows the text says that they are too few for a proof (V5-DEC-12).
- **Numbered marks (second part):** an answer of Master AI puts a numbered mark on each place that it rests on: support and resistance, the last four swings, swept lows, named patterns and its own drawings. The number is the number of the source (mark 1 is source E1). A tap on a mark opens the conversation at that source; the source has a button that brings the chart back to its bars. The bar and the price come from the engine, never from the text of a model, and they are not sent to an AI provider.
  - Each place keeps the end of the last bar that was read for it. A chart that stands before that time, as in Practice, shows no mark, also when the bar itself is in view. Other prices, another bar size and a run that plays show none either.
  - New marks are set one after the other by the cursor of the part that found them, once and in at most 2.4 seconds. With Reduce Motion they are there at once. A screen reader gets the names and one action for each source.
  - The chip "Master AI marks" below the chart takes them away and brings them back. They stay until a newer answer has its own. After a restart the chart starts clean, and the source of a stored answer can show them again.
- **Not done yet from the prototype:** the simple and the full view of the chart, and the rounder look.

### V5-DEC-16 — A weekly loss limit for paper trading

- **Status:** **PROVISIONAL** — 2026-12-24. The owner asked for a weekly loss limit in the instruction of that day and named no number.
- **Default:** no new entry once the account lost 5 % since Monday 00:00 UTC. The daily limit of 2 % and the drawdown limit of 10 % stay.
- **Saved sessions:** they keep their own numbers. Their weekly limit is 5 %, or their daily limit when that is higher.
- **To change it:** `RiskEngine.DEFAULT_MAX_WEEKLY_LOSS_PCT`. It applies to simulated money only.

### V5-DEC-17 — A backup in one file, and an app signed with the owner's key

- **Status:** **DECIDED** — 2026-12-25, by the owner, who approved the plan "V7 OMEGA" and its first step O0: protect the data before the app researches for weeks.
- **Why:** Android backup is switched off for every kind of data, and each debug build of CI has another key. An update therefore meant removing the app and losing all research.
- **Effect, backup:** Settings > Storage and integrity > Backup writes everything under `files/fot` and the preferences to one ZIP file that the owner places, with or without price history. FOT reads the file back and compares it before it says that it is saved. `AppBackup` holds the rules.
  - The AI key, the identity of the installation and the record of AI spending are kept outside of these folders and are never in the file. A file with a text like an AI key, for example one typed into the chat, is left out and named.
  - The file is not encrypted, and the screen says so. Unfinished downloads and the JForex SDK are left out.
  - While research runs, a backup waits for its end or its pause.
- **Effect, restore:** the file is checked byte by byte and unpacked beside the data. After the owner agrees, the app starts again and exchanges the folders before it opens a stored file. Every step is a rename that a later start can finish. The replaced data stays until the owner deletes it, and the owner can go back to it.
- **Effect, signing:** the release build takes a key from the environment or from `keystore.properties`. The workflow "Signed app" runs by hand only. The owner makes the key with `tools/signing/make_key.sh`; it is never in the repository, and nobody else needs it. See `tools/signing/README.md`.
- **What does not change:** no cloud and no server. D13-09 (cloud sync) stays UNDECIDED, and the exclusion rules of the Android backup stay as they are.
- **Limits:** the data of an app that is older than this step cannot be taken along to the signed app, because Android refuses to install a build with another key over it. Nothing was tried on a real phone yet.

### V5-DEC-18 — A paper desk that also runs with the app closed

- **Status:** **DECIDED** — 2026-12-25, by the owner, who approved step O1 of the plan "V7 OMEGA".
- **Why:** a rule needs months of forward trades before anyone can judge it. One session that runs only while the app is on the screen never collects them.
- **Effect:** up to ten strategies trade on paper on one simulated account with shared limits of 2 % in a day, 5 % in a week and 10 % from the highest value. `fot-qx/integration/PHASE15_PAPER_DESK.md` holds the rules.
- **Effect, permissions:** the app asked for internet only. It now also declares these, and no others:
  - `FOREGROUND_SERVICE` and `FOREGROUND_SERVICE_SPECIAL_USE`: the desk with its notification. The other types have a time limit or are for other purposes.
  - `POST_NOTIFICATIONS`: Android 13 and later asks the owner. The desk runs without it too.
  - `RECEIVE_BOOT_COMPLETED`: to go on after the phone was switched off.
  - `WAKE_LOCK`: the phone stays awake while candles are taken in, three minutes at most.
- **What does not change:** it is off until the owner switches it on. No server, no account of the owner, no order. The switch for live data and its terms in Settings still decide whether prices are requested at all. AI is not used by the desk and costs nothing.
- **Limits:** the special-use type needs a review by Google if the app is ever published in Google Play. Not tried on a real phone, and the use of battery is not measured.

### V5-DEC-19 — What FOT may call a result, and when it says "I don't know"

- **Status:** **DECIDED** — 2026-12-25, by the owner, who approved step O2 of the plan "V7 OMEGA".
- **Why:** who tries many rules finds a good one by luck. A number without its luck misleads the owner.
- **Effect:** all rules together share one budget of errors of 5 %. A slot of the desk is judged as one of all that were tried. A chance is shown only when such chances came as often as they said, within 5 points in at least 100 cases. Otherwise the answer is "I don't know", without a signal. `fot-qx/integration/PHASE16_PRECISION.md` holds the rules and what they cost.
- **Effect, desk:** the candles of one minute decide whether the stop or the target came first, and the measured spread is paid. This is version 2 of the engine.
- **Effect, AI:** a model can take an exam on made markets. It starts only after the owner saw its price. The model never sees the key.
- **What does not change:** no rule is approved without the owner. AI costs nothing until the owner sets a key and a limit.
- **Limits:** a rule with a weak effect is found later or not at all. No real model took the exam yet.

### V5-DEC-20 — FOT researches by itself at night

- **Status:** **DECIDED** — 2026-12-25, by the owner, who approved step O3 of the plan "V7 OMEGA".
- **Why:** the owner wants to set the goal and the limits only. FOT chooses the questions, tests them and learns from the answers.
- **Effect:** when the owner switched it on, FOT asks at most 2 questions in a night and tests at most 100 rules in a month, on BTC, ETH, SOL, XRP and PAXG. Every question is shown with its reason. A rule that passed becomes a candidate, gets a slot of the paper desk and is asked on the other markets. `fot-qx/integration/PHASE17_RESEARCHER.md` holds the rules.
- **Effect, downloads:** this changes the rule that nothing is fetched on its own. After the owner accepted the terms of the Binance archive once, for the researcher, it downloads the months that its questions need. The download screen for the owner still asks each time.
- **Effect, desk:** FOT may give a slot to a rule that it found, end an observer for it, and end a rule that it placed when it loses more than luck explains. It does not touch what the owner placed as a contender.
- **What does not change:** no strategy is approved, no limit is raised, no AI is asked and no order is sent. Only prices that did not exist when a rule was found can confirm it. "Stop everything" stops the researcher too.
- **Limits:** Android decides when an app that is not open gets time. The seven nights were simulated on real prices and not on a phone.

### V5-DEC-21 — Orders on paper and on a locked demo account; none with real money

- **Status:** **DECIDED** — 2026-12-25, by the owner, who approved the plan "FOT OMEGA: implementation plan", decision 1.
- **Why:** the OMEGA contract asks for demo and real orders by the choice of the owner. V5-DEC-11 says that FOT has no way to send a real order, and no account was ever available to try one.
- **Effect:** the owner can send paper orders from a form. Every order passes the checks of `docs/OMEGA_ORDERS.md`, which stop it when something is not known. There is a stop button, and an order without an answer is looked up and never sent again.
- **Effect, demo:** `JForexDemoBroker` can send orders to a demo account of Dukascopy. It is written, locked, and no screen opens it. It is unlocked only by a change of the code after the trial in `docs/DEMO_ORDER_TRIAL.md`.
- **What does not change:** no code can send an order with real money. The adapter asks the SDK whether the account is a demo and refuses everything else. No AI, no research and no replay can send an order or change a limit.
- **Effect, scans:** the scans of phase 2.1 to 2.4 look for a call with a bracket behind it, so they do not see a call by reflection. `tools/omega/check_orders.py` looks for the names, also in strings, with this one file as its exception.
- **Limits:** the names in the SDK were checked, its behaviour was not. Real orders stay BLOCKED until the owner has a verified account and decides again.

### V5-DEC-22 — The owner can choose another AI provider than OpenRouter

- **Status:** **DECIDED** — 2026-12-25, by the owner, who approved the plan "FOT OMEGA: implementation plan", phase F.
- **Why:** the OMEGA contract asks for one Master AI that works with OpenRouter, Anthropic, OpenAI or Gemini.
- **Effect:** the owner chooses one provider and one exact model in Settings and enters a key and, except for OpenRouter, the price. Everything stays off without them. Rules and formats: `docs/OMEGA_AI_PROVIDERS.md`.
- **Effect, scans:** `tools/phase2/scan_phase2.py` allows five exact addresses in the file `AiWire.kt`, and no other.
- **What does not change:** an AI cannot send an order, change a limit or run code. The question, the results that the AI asked for and facts about the chart leave the phone only after the owner agreed to the price and the receiver.
- **A choice of this work, open to change:** the app speaks the four formats itself and does not use the libraries of the vendors.
- **Limits:** no key was available, so no real provider was asked.

### V5-DEC-23 — Myfxbook as a source for the positions of small traders

- **Status:** **DECIDED** — 2026-12-25, by the owner, who approved the plan "FOT OMEGA: implementation plan", phase C. It was named in `docs/OMEGA_AUDIT.md` and was missing here until 2026-12-26.
- **Why:** the OMEGA contract asks for this source. It changes the row "Not built" of `PHASE04_SOURCE_DECISIONS.md`.
- **Effect:** the app reads the documented interface with the owner's own account, only when the owner signed in.
- **Limits:** no account was available, so the real service was not asked.

### V5-DEC-24 — Engines without proof keep their voice, and every Buy and Sell says so

- **Status:** **DECIDED** — 2026-12-26, by the owner. They asked to start the next level (judge the engines on real prices, then volatility, then trust in a signal), saw its results and chose that all engines keep their voice.
- **Why it was a question:** the plan said that an engine without use loses its voice. On ten markets no engine has proof (`docs/ENGINE_EXAM.md`), so this rule alone would take every Buy and Sell off the chart.
- **Effect:** all engines speak, except one that was proven to point the wrong way on that market. Buy and Sell carry "not tested", "unproven" or "held in the past" on the chart, in alerts and for Master AI.
- **The other choice:** "Only proven engines" in Research, under "Do the engines help?". One tap, and it can be taken back.
- **What does not change:** no order is sent, no limit is changed and no strategy is approved by an exam.

### V5-DEC-25 — Tests and missions download the past bars they lack

- **Status:** **DECIDED** — 2026-12-26, by the owner: "make the download of forex data automatic, with its sources set up before, so that a backtest or walk-forward of any pair downloads its data directly".
- **Sources, set up once:** forex, metals, indices and commodities come from Dukascopy through the owner's own login (V5-DEC-14); crypto comes from the public market data of Binance once its terms are accepted. `AutoHistory` (core/p23) picks the source from the lists the brokers sent, else from the kind of market.
- **Effect:** Backtest Lab and walk-forward test a live chart on the long history of its market, not only on the bars of the chart: 30 days of 1m, 120 of 5m, 365 of 15m, 730 of 30m, 3 years of 1H, 5 of 4H, 10 of 1D. A stored history that covers 90 % of those days and ends at most three days before now is used as it is; otherwise FOT downloads it first and stores it in the catalog. A research mission that stops for want of data downloads it and goes on by itself, once per mission, also right after the login of its source. A replay keeps the bars of the chart, and a dataset that the owner picked is used as it is.
- **Data center** (Research data): every pair by group (Forex, Metals, Indices, Crypto, Other) with what is stored of it, one button per pair and one for the whole list. One switch turns the automatic download off.
- **Rejected again:** the free data feed of Dukascopy (`datafeed.dukascopy.com`). Its terms forbid automated download without a written agreement, so FOT does not use it, as decided in Phase 04.
- **Limits:** at most 250,000 bars at once, so a longer request is shortened and says so. Without the login of the source, the test runs on the bars of the chart and the note says what to do.

### V5-DEC-26 — Pairs and older bars as in FoxTrader, through FOT's own sources

- **Status:** **DECIDED** — 2026-12-27, by the owner: "the foxtrader app is in my own GitHub; look at it and bring data for me like that" (repository `hamahasan441-png/Foxtrader`, read at `ada632b`).
- **Taken from FoxTrader:**
  - **The directory of Dukascopy instruments** (`DukascopyInstrumentCatalog`): 28 crosses, gold, silver and eight indices, with their names and the names traders use (US30, NAS100, SP500, GER40, UK100, JP225, AUS200, HK50). It lives in `Brokers.DUKASCOPY_DIRECTORY`. Any spelling (`NAS100`, `US100`, `USATECH.IDX/USD`, `nas100`) leads to the symbol of the bank (`USATECH.IDXUSD`), so a mission about NAS100 or a test of GER40 downloads the right bars.
  - **Search with a count** (`SymbolPickerDialog`): the data center finds a pair by symbol, name or trader's name and says "N / M pairs". One row per pair: its name, what is stored of it, and a tap to download or update.
  - **Older bars when the chart is scrolled back** (`ChartDataController.loadOlderHistory`): at the first bar a live chart asks its source for the 999 bars before it, keeps the bar in view where it was, takes no bar twice, and stops at the start of the history. At most 50,000 older bars per chart. A failed page says why and has a button to try again.
- **Not taken:** the way FoxTrader reads Dukascopy prices. It asks `jetta.dukascopy.com` with an `aws-waf-token` cookie that a hidden WebView collects by solving the bot check of the bank, and with a browser `Origin`, `Referer` and `User-Agent`. That goes around a block that the bank puts against apps, and its terms forbid automated tools on its pages: the same route that V5-DEC-13 rejected. Its fallback, the `.bi5` files of `datafeed.dukascopy.com`, is the free data feed that Phase 04 and V5-DEC-25 rejected. FoxTrader's own comments say that jetta has answered plain clients with the bot check since October 2026 and that the `.bi5` host now hangs after the handshake.
- **Effect:** FOT's data still comes from the owner's own Dukascopy login (V5-DEC-14) and the public market data of Binance; only the way pairs are named, found and paged follows FoxTrader.

### V5-DEC-27 — An order whose costs take more than a fifth of its risk is stopped

- **Status:** **PROVISIONAL** — 2026-12-27. The owner accepted the plan to build the risk engine and to refuse expensive trades. They named no number.
- **Default:** spread and fees, in and out, at most 20 % of what is risked. The number was fixed before it was measured (`docs/RISK_PLAN.md`).
- **Why:** on eight markets that no measurement had read, signals above it lost 0.33 times their risk after costs, the others 0.10.
- **Effect:** the gate stops such a paper order and says why, and the page of a reading names it before. With the fee of 0.1 % that FOT assumes for Binance a stop has to be about 1 % away or more. The owner changes the number in Settings, Paper trading and risk.
- **What does not change:** Buy and Sell on the chart (V5-DEC-24), every other limit, and no real order exists.

### V5-DEC-28 — Master AI can work with a model on the phone, from a file that the owner imports

- **Status:** **DECIDED** — 2026-12-27, by the owner: the model must not be in the repository, it is imported after the app is installed, and FOT needs its own way to run it, wired to Master AI. The owner also asked to read the repositories that this needs and to work with them.
- **Effect:** "This phone" is the fifth provider. Google's LiteRT-LM 0.19.1 runs the file in a process of its own. It has no key, price or limit, and nothing leaves the phone. Rules: `docs/OMEGA_AI_PROVIDERS.md`.
- **Effect, size:** the app grows by about 23 MB for the library, for 64-bit ARM only. Other phones still install FOT and are told that they cannot run a model.
- **What does not change:** a model cannot send an order, change a limit or run code, and the exam and the check of every answer are the same.
- **Choices of this work, open to change:** the model LFM3-1.7B; LiteRT-LM 0.19.1 and not a newer one, because those are built for Java 25 and this build uses JDK 21; answers to every question are off until the owner switches them on.
- **Limits:** the model has run on no phone yet. On a computer it got 32 of 36 exam questions right and passed one exam of three, so its answers need a look at their reason. LFM3 knows English and Arabic but not Kurdish, and its makers do not recommend it for reasoning in many steps.

### V5-DEC-29 — One permission for many nights of research, and engines that FOT finds

- **Status:** **DECIDED** — 2026-12-30, by the owner: Master AI should do everything by itself and find things automatically when the owner gives it an idea. The owner saw the plan and the drawn screens and then said: "implement the plans and push, make a pull request".
- **Effect, the campaign:** the owner writes an idea, sees how FOT reads it, and allows it once with limits on markets, nights, rules and AI costs. FOT then works on it at night until a limit is reached. Rules: `docs/AUTOPILOT.md`.
- **Effect, the engines:** a rule that passes every test becomes an engine that speaks to nobody. Only prices that did not exist when it was made can speak for it, and only the owner can give it a voice. All found engines together are one voice, so they never make a Buy or Sell alone. New prices can take the voice away without the owner.
- **Effect, the screens:** the three main screens stay (V5-DEC-10). Autopilot is the first section of Research. The Lab has five parts instead of eleven sections in one row. Settings has one button that stops everything.
- **What does not change:** no order is sent, no limit is raised and no strategy is approved by a campaign. Two tests a night and 100 rules a month hold for all research of the phone together, and every test is as strict as before.
- **Choices of this work, open to change:** 14 nights and 40 rules on a new permission card; $3 for the AI when a paid model is set up, otherwise 0; one campaign at a time; BTC, ETH and gold on 1H and 4H.
- **Limits:** no paid model and no phone was tried with it. It may find nothing for months, and it says so.

### V5-DEC-30 — A judge that can see: every window of a fixed rule counts, and every "no" says which kind it is

- **Status:** **DECIDED** — 2026-12-30, by the owner: "yes" to repairing the judge and to keeping the measurement of what it can see as a standing check.
- **Reason:** on made-up prices with a real effect the full test never accepted a rule that trades seldom, up to +0.85 R a trade. It threw most of the trades away before it counted them.
- **Effect:** new plans use design 4. All windows of a rule whose numbers are fixed count, and a window is long enough for 10 of its trades. A rule is rejected only when an edge of 0.10 R a trade is no longer likely; otherwise the result says that the test could not tell.
- **What does not change:** the gates and their limits, the count of all tries, the untouched bars at the end, the watch on new prices. Plans of older designs keep their windows, hash and record.
- **The price:** on prices where an effect only pays its costs, 4 of 180 rules were accepted. Whole campaigns on prices of chance: 0 of 308 rules, in 36 campaigns with 288 hypotheses. Numbers: `fot-qx/integration/PHASE09_VALIDATION_DESIGN.md`.
- **Standing check:** `JudgePowerTest` fails when a planted effect is not found any more, or when something is found where nothing is.

## 2. Phase 1 D13 decisions touched by V5 (all remain UNDECIDED)

| D13 | Title | V5 packages that touch it | How the package stays neutral |
|---|---|---|---|
| D13-04 | Historical data providers and coverage | H01, H02, H03 | Only owner-supplied file import; no network source. The Dukascopy licence gate stays closed. |
| D13-05 | Chart renderer | C01, C02, C03 | Improves the de facto Compose Canvas renderer and records it as de facto. No new renderer or library. |
| D13-12 | Alert and notification channels | W08 | In-app Event Center only; no push, email or other channel. |
| D13-13 | Phone/tablet layout priorities | D05, N02 | Window classes and pane models only; feature priority per device is not decided. |
| D13-17 | Initial supported instrument list | H01, W01 | The catalog accepts any instrument the owner imports; no default list is shipped. |
| D13-18 | Data retention and backup policy | R03, N05, H01 | Keep everything, which is today's behaviour; no deletion policy is introduced (dataset delete = audited quarantine). |
| D13-19 | Initial paper-account model | W07 | The existing paper engine defaults are unchanged. |
| D13-20 | Virtual execution assumptions | W07, R01 | The existing fill and cost assumptions are unchanged; R01 consolidates cost types without changing fills (parity-tested). |

D13 decisions not touched by V5: D13-01, D13-02, D13-03, D13-06, D13-07, D13-08, D13-09, D13-10, D13-11, D13-14, D13-15, D13-16.

## 3. How to record an answer

1. The owner states the decision (in the PR, an issue, or a message to the implementing session).
2. The implementer records it here as **DECIDED** with the date and the exact wording, and, for D13 items, in `fot-p1/registers/decision_register.json` through the existing register tooling.
3. Any package that used a PROVISIONAL default is re-checked; a follow-up change is opened if the decision differs from the default.

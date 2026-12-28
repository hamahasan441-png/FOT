# Strategy tournament

In Research → Discovery, choose a catalog market and dates, select **Strategy tournament**, set the final holdout and full-test limit, then start or schedule the backtest. The Lab → Strategies tab shows the saved ranking, exclusions and individual rule details. Ordinary searches and the automatic researcher keep their existing budgets.

## What gets tested

The opt-in mission compares the [school studies](SCHOOL_STUDIES.md) on one dataset, timeframe and date range. Each of the 50 studies provides two directions with and without a filter. The limit is 200 unique configurations. The development bars determine which inputs are available. For example, tick counts cannot substitute for exchange volume. The frozen baseline includes a versioned digest of the ordered eligible roster, the data fingerprint and the cost assumptions.

Each eligible rule runs once per development split with the existing DNA backtest engine and the mission's execution costs. The first interval uses the standard warm-up and 70% boundary. A gap of the maximum holding period separates it from the later interval. Both intervals are used for selection. The reserved final holdout stays outside the tournament.

## Reading the results

- Each split needs 30 or more trades, positive mean R after costs and a positive t-statistic after removing the strongest of five equal time blocks. R measures results in units of initial trade risk.
- The lower of the two adjusted t-statistics is the score. Ties favor smaller worst split drawdown, then simpler rules, then the original roster order. Matching entry bars and directions across both splits get a single place. All tried configurations still count toward the search history.
- Only the overall table can nominate rules, up to the owner's full-test limit. If no rule qualifies or the run ends early, nobody advances. A paused mission continues from saved trials. No mutation, transfer, AI proposal or revised entry is added.
- Trend and range describe the last closed bar before entry. For bars of one hour or less, London and New York use 08:00 to 17:00 local time and Tokyo uses 09:00 to 17:00 local time, excluding the closing boundary. Session clocks follow local daylight saving rules. These views group fills already made and may overlap. They do not simulate independent session-only strategies.
- The report and Master AI's ReadMission include a development summary. Choosing among many rules can reward chance. A nomination still goes through the usual walk-forward, risk and multiple-testing checks. Only the normal final-test process can produce a holdout decision. No live orders are placed.

## Tournament review v2

New baselines include `tournament-review-2`. A saved v1 baseline keeps its earlier ordering and nomination policy. V2 changes the overall table only. The session and regime tables remain descriptive.

1. For each eligible row, take the less favorable of the original and best-block-removed t-statistics in both splits. Convert the minimum to an approximate one-sided normal tail probability. Missing, invalid and ineligible rows receive 1. Apply Holm over the **entire** tried family, including identical entry paths. Order qualifying rows by ascending adjusted p, with the original score and tie breakers next.
2. Values above 0.05 are explicitly exploratory and can still be nominated. Serial dependence and the choice of time blocks limit this approximation. The screen does not determine acceptance or replace the protocol's multiple-testing checks.
3. In rank order, compare each candidate with the rules already nominated. Pearson correlation of at least 0.90 across the ten aligned block return sums skips a near-copy. A constant series has undefined correlation. This is a diversity heuristic over ten observations. Negative correlation is allowed.
4. The Lab, report and ReadMission show the actual block Monte Carlo, parameter-stability and cost-stress verdicts for full tests. Missing grids and unavailable results remain visible. These checks use the existing research protocol and receive no extra tournament test slots.

## Market memory

The first search checkpoint saves the evidence available before the mission was created. It uses up to eight completed, non-overlapping development windows, newest first. The evidence must match instrument, asset class, timeframe, paired instrument and costs. The baseline, roster digest and search completion are checked. Configuration matching uses the DNA key, even if missing inputs changed trial numbers. Past holdout decisions never enter the ranking.

- Identical dataset, fingerprint, development range, costs and code can reuse completed split results. They still enter the trial registry under the same keys. They supply no additional historical observation. Nomination and the full protocol still use the current mission's limits.
- Each context separately records qualified, weak and insufficient observations. A qualifying window contributes +1 and a weak window contributes −1 to the displayed balance. Insufficient evidence contributes zero. Weight halves every 180 days of market time.
- Only overall nominations use prior full checks. Two or more sufficiently sampled rejections can defer another exploratory nomination when the age-weighted rejections minus acceptances exceed one. The weight uses matching walk-forward timing. Inconclusive or sparse tests cannot cause a deferral. Fresh adjusted evidence at or below 0.05 removes this veto. The rule stays visible with its reason and retest guidance.
- The previous development leader and the highest-ranking other rule are compared on the new development interval. This comparison cannot promote a rule to confirmed status. A prior leader that no longer qualifies is identified as such.

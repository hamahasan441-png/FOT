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

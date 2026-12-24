# Four screens and a Settings panel

**Replaced on 24 December 2026** by [three screens](PHASE11_THREE_SCREENS.md). This page is history.

The app has four main screens: Chart, Master AI, Research and Memory. The settings open as a panel over
the screen that is open, and closing the panel returns to it.

Before, the bottom bar showed Home, Trade, Intelligence, Research and More, and one "Quant OS" screen
held ten destinations. Many of the pages behind More showed example data.

## What stands where

| Screen | Sections |
|---|---|
| Chart | the terminal with its eight workspaces, chart templates |
| Master AI | Command Center, Specialists, Risk |
| Research | Discovery, Backtest Lab, Strategy Lab, Template Studio, Paper Trading, Data, Strategy Builder |
| Memory | Knowledge, Saved Research, History, Learning |
| Settings panel | appearance, chart start, AI provider and key, gateway, paper trading release, stores, integrity |

A screen opens on the section that was open last. Back returns to the chart.

## Old addresses

Every address of the earlier navigation still opens the screen that shows its content now, for example
`backtesting` opens Research, Backtest Lab. A saved session and saved layouts of the earlier groups are
moved. Two layouts with the same name are both kept, the second one gets a number.

## Panels that were shown twice

Learning history, strategy evolution, the risk status and the P2.3 hypothesis queue stood in two places.
Each stands in one place now. The controllers and stores behind them did not change.

## Pages that were deleted

The pages in `feature:dashboard`, `feature:virtual`, `feature:intelligence`, `feature:research`,
`feature:marketwatch` and a part of `feature:settings` showed example data only, and no address opened them
any more. The owner agreed on 23 December 2026 to delete them. `feature:settings` keeps the preferences of the
Settings panel. The old addresses still open the screen of today.

Later that day the owner agreed to delete `WorkspaceScreen` and `ChartScreen` in `feature:workspace` too. They
went together with the components, example data and chart types that only these two pages used, their smoke
test, and `Boards.kt`, a page of examples for the old screenshots that no test opened. A few unused example
components of the earlier pages are still in `core:designsystem`.

## Tests

- `N01DestinationRegistryTest`: every section and workspace is in the catalog, on its own screen.
- `N02AppShellTest`: exactly four destinations; every catalog address opens today's screen; the settings
  panel keeps the screen below; Back returns to the chart; the bars use at most 15 % of a phone's height.
- `N05WorkspaceRestorationTest`, `N05LayoutStoreTest`: sessions and layouts of the earlier version.
- `P22UiTest`, `P23UiTest`, `V4IntelligenceTest`: every panel is reachable from its section.

No screenshots were made, at the wish of the owner. The app was not run on a device.

## Limits

- Some chart panels (order book, watchlist prices) still use example data and say so.
- The conversation with Master AI is described in `PHASE11_MASTER_AI_CONVERSATION.md`.

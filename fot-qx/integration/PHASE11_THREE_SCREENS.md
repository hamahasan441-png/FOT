# Three screens, and research that is seen while it runs

Since 24 December 2026 (V5-DEC-10). It replaces [the four screens](PHASE11_FOUR_SCREENS.md).

## Screens

| Screen | Holds |
|---|---|
| Chart | The terminal. One bar above the chart, all other controls in a toolbox, and a full chart without the bars of the shell |
| Research | The areas Research, Analysis and Memory, with a list of their sections |
| Settings | Eight categories, from Master AI to System status |

Master AI is a sheet over every screen, and the screen behind it stays visible. Every earlier address and saved layout still opens.

On a phone of 412 × 915 dp the chart takes 79 percent of the screen with the bars and 94 percent without them.

## Live research

A backtest, a walk-forward, a replay or a study reports what it does through `ResearchProbe`: the bars that it reads, trades, windows and
findings. The chart shows these events and nothing else, with one cursor for each part that works. No event, no movement.

- Watching changes no result. A test compares both.
- Settings > AI visual intelligence chooses what is shown, how many cursors, their colours and the pace. All of it is stored.
- Nothing loops, and Reduce Motion shows the end of a movement at once.

## Tests

`N01DestinationRegistryTest`, `N02AppShellTest`, `N05WorkspaceRestorationTest`, `LiveResearchTest`, `LiveMissionTest`, `LiveResearchUiTest`,
`AiVisualSettingsTest`. The app was not run on a phone, and no pictures were made, at the wish of the owner.

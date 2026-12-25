# Trial of demo orders

`JForexDemoBroker` was written from the names in version 2.13.99 of the SDK. All names exist there (test `everyNameIsInTheRealSdk`), and the
logic passes against a made bank. **How the real demo server behaves was never seen.** It stays locked until every line below is ticked.

Needed: a free demo account of Dukascopy, a phone with FOT, and a build with `LOCKED = false` that is given to nobody else.

| Step | Expected | Seen |
|---|---|---|
| Log in to the demo account | The account is named as a demo. `IEngine.getType()` says DEMO | |
| Log in to an account with real money | Every order is refused before anything is sent | |
| Buy 1,000 EUR/USD at the market with stop and target | One position of 1,000 units. Stop and target stand at the bank | |
| Look at the same order in the web platform of the bank | Same size, same stop, same target | |
| Send a limit order far away, then cancel it | It waits, then it is gone. No position | |
| Cancel the order of an open position | The position stays | |
| Press the stop button with two waiting orders | Both are gone. The position stays | |
| Cut the network in the moment of sending | No second order after the network is back. The order is found by its ID | |
| End FOT with an open position, start it again | The position is found and counted | |
| Close the position | It is gone in FOT and at the bank | |
| Switch the phone off until the stop is reached | The bank closed the position | |
| An amount below 1,000 units | It is refused before it is sent | |

Not known today and to be checked there: whether `setRequestedAmount(0)` takes back the rest of a partly filled order, how a rejected order
looks, and whether the SDK names an order in the moment after it was sent.

# Orders: who can send one, what stops it, how it is filled

Contract section 10. Code: `core/p23/.../omega/orders`, `feature/autonomous/OrdersController.kt` and `OrdersSection.kt`.

## Where an order can go

| Mode | State | Why |
|---|---|---|
| Paper | On | Fills are made inside FOT. No order leaves the phone. |
| Demo account of Dukascopy | Written and **locked** | `JForexDemoBroker.LOCKED = true`. Nobody has tried it on a demo account. The trial is in `DEMO_ORDER_TRIAL.md`. |
| Real money | **Not there** | `TradeMode` has no such value and no code can send such an order (V5-DEC-11, V5-DEC-21). |

The line at the bottom of every screen says PAPER, how much is open, and whether orders are stopped.

## The way of an order

1. The owner fills the form, or takes the levels of a reading into it. The size is never filled in without a tap.
2. **Check** runs all checks with the prices of now and sends nothing. A change in the form makes the result worthless.
3. **Send this paper order** runs all checks again. After 30 seconds the order must be checked again.
4. The order is saved under its own ID before it is sent. If it cannot be saved it is not sent.
5. Without an answer the order counts as open and is looked up by its ID. It is never sent a second time.

## The checks

An order passes only when every check is known and passes. What is not known stops it.

| Check | Stops when |
|---|---|
| Stop button | The owner stopped orders, or the saved orders were damaged |
| Limits | A limit has a value that makes no sense |
| Compared with the broker | The orders at the broker were not compared, or one has no answer |
| Account | It is not known, its state is older than the allowed time, or it is no demo account in demo mode |
| Numbers, contract | A number is missing; size or price does not fit the steps, the smallest or the largest amount; the contract ended |
| Trading hours | The market is closed |
| Fresh price | There is no price, or it is older than the limit (5 s) |
| Side of the price | A waiting order would be filled at once |
| Spread | It is more than 10 % of the way to the stop |
| Costs against the risk | Spread and fees, in and out, are more than 20 % of what is risked (`RISK_PLAN.md`) |
| Currency | The rate to the currency of the account is not known |
| Risk engine | Loss of the day (2 %), of the week (5 %), from the highest value (10 %), everything open (2 times the account), reward to risk (1) |
| Loss at the stop with fees | More than 0.5 % of the account |
| One market | More than the account |
| Number of orders | More than 2 in a minute, 20 in 24 hours, or 5 waiting |
| Not twice | The same order was sent a moment ago |
| After a loss | It adds to a losing position, or is larger than the last order, which lost. Off only by the owner |

The numbers are the defaults. The owner changes them in Settings, Paper trading and risk. Nobody else can.

## Stop, cancel, close

- **Stop all orders** works at once, also while a send waits. It cancels every waiting order and repeats that until each is confirmed.
  Positions stay open. Only the owner allows orders again, also after a restart.
- **Cancel** takes back an order that is not filled. It never closes a position.
- **Close** ends a position at the price of now and asks first.

## How paper orders are filled

- A market order is filled at the price of the other side, 0.01 % worse. A limit order is filled at its own price, never better.
- A stop is filled at the price that was seen when it was reached, 0.01 % worse. A jump costs more.
- The assumed fee of the source counts for both fills. The size of the market is not looked at, so a large order is filled too easily.
- **The phone watches stops only while FOT is open.** For the time while it was closed the bars of one minute decide, or of one hour after
  more than a week. When one bar reached the stop and the target, the stop counts.
- The time comes from the source of the prices, not from the clock of the phone. Without an answer from the source nothing is filled,
  nothing is sent, and the page says that the stops are not watched.

## Who can call it

`tools/omega/check_orders.py` runs in CI and fails when

- a file other than the adapter names an order call of a broker, also in a string, because reflection uses strings;
- any part other than the page of orders and its controller uses the order desk, so no AI tool, no research and no replay;
- the adapter is not locked, or something opens it;
- a mode other than Paper and Demo exists.

## Not done

- The background paper desk (`PaperDesk`, strategies on paper) keeps its own fixed limits and does not go through this gate. It has no way
  to a broker.
- Interest for holding a position over night is not counted.
- How a trade at the demo account ended is not read, so after a trade there a larger order in the same market is stopped.

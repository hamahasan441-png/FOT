# Phase 03/09 repair — trading costs

Status: fixed in the backtest kernel and in the paper trading engine. Engine version
`fot-shared-execution-2.3.0` (2.3.1 since phase 13, see `PHASE13_VERIFICATION.md`; 2.3.2 names the market
state of a trade from its signal bar, see DEF-024 in `FOT_DEFECT_REGISTER.json`).

## What was wrong

1. A fill price already contains half of the spread and the slippage. Both engines then subtracted the
   spread and the slippage from the result again, so each of them was paid twice.
2. The equity curve ignored the closed part of a position after a partial exit, until the rest closed.
3. A fee could only be a fixed amount per unit or per trade. Crypto exchanges charge a percentage of the
   traded value.

Both errors made results look worse or uneven. They did not make a strategy look better than it was.

## The rule now

- `netPnl = grossPnl - commission - spread - slippage - swap`, each counted once.
- `grossPnl` is the result at the prices of the bars, before any cost.
- The equity curve contains the closed part, the open part and the costs paid so far.
- `ExecutionCosts.commissionPct` is a percentage of the traded value of each fill.

## What changes for stored results

- A run stores its engine version. Results of version 2.2.0 and older contain the double cost, so do not
  compare them with new ones. Run them again.
- Hashes of configurations without a percentage fee did not change.
- The example dossier `fot-v5/delivery/examples/R04_example_dossier` was written again. The same trades now
  give -0.90 % instead of -3.64 %, and the experiment verdict stays INCONCLUSIVE. Its PBO gate changed
  from PASS to FAIL (0.2156, limit 0.2).

## Which costs a run uses

| Data | Spread | Slippage | Fee |
|---|---|---|---|
| Demo instruments | 1 step of 0.0001 | 0.01 % | none |
| Live crypto | 1 price step | 0.02 % | 0.1 % per fill |
| Imported crypto dataset | none | 0.02 % | 0.1 % per fill |
| Imported dataset with quotes (BI5 ticks, or a CSV with `bid` and `ask`) | its average spread | 0.02 % | 0.1 % per fill for crypto, else none |
| Other imported datasets | none | 0.02 % | none |
| Tools `RunBacktest`, `RunWalkForward`, `RunReplay` | none | given by the caller | given by the caller, or 0.1 % on live crypto |

These are assumptions, not observed fills. 0.1 % is the regular spot fee of the exchange without a discount.

## Not done

- Imported datasets other than crypto have no fee, and no spread unless the source quotes one.
- There is no market impact model. A large order on a small market would cost more than assumed here.

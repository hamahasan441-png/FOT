# Phase 05: which algorithm families FOT needs

The instruction names many families and one condition: add a capability only when it gives measurable
value beyond what exists. This file holds the measurement and the decision for each family.

## The measurement

`RealDataCheck` runs the import, the level study, the formula search and a whole mission of the app on
public Binance candles. `LevelModelFamilies` compares other families with the logistic model that the app
uses for the outcome of a visit to a price level. All settings were fixed before the first run on market
data, every model learns from the past only (five walk-forward steps), and outcomes that were not known
yet are left out of the training.

```
./gradlew :core:p23:realDataCheck --args="--dir=/tmp/real --accept-terms \
  --symbols=BTCUSDT,ETHUSDT,BNBUSDT,SOLUSDT,XRPUSDT --from=2022-01 --to=2024-12 --steps=study,models,formulas"
```

`LevelModelFamiliesTest` shows that the comparison can say yes: trees find a planted curved effect that the
logistic model cannot see, the logistic model finds a planted linear one, and nothing is found where
nothing was planted.

## Result on five coins, five-minute bars, 2022 to 2024

28,332 later visits. Gain is the mean improvement of the log loss, p05 the lower end of a block bootstrap.

| Model | Gain over chance | p05 | Better in | Gain over the logistic model | p05 |
|---|---|---|---|---|---|
| Logistic model (in the app) | -0.0005 | -0.0010 | 1 of 5 | | |
| Boosted trees, two splits deep | -0.0002 | -0.0008 | 1 of 5 | +0.0002 | -0.0003 |
| Average of both | +0.0001 | -0.0004 | 2 of 5 | +0.0005 | +0.0003 |
| Logistic + hidden Markov volatility state | -0.0005 | -0.0010 | 1 of 5 | -0.0000 | -0.0001 |
| Logistic + Kalman trend | -0.0006 | -0.0011 | 1 of 5 | -0.0001 | -0.0002 |
| Logistic + permutation entropy | -0.0005 | -0.0010 | 1 of 5 | +0.0000 | -0.0001 |
| Logistic + clusters of visits | -0.0005 | -0.0011 | 1 of 5 | -0.0001 | -0.0003 |

On hourly BTC and ETH bars from 2018 to 2025 (2,312 later visits) every model is worse than chance.

The average of both is a little better than the logistic model alone, because it is closer to chance. It
does not beat chance, so it predicts nothing. **No family beat the known chance, so none was added.** The app
says the same to the owner: "A small model does not predict the outcome of a visit reliably better than chance."

## Decisions

| Family | State | Reason |
|---|---|---|
| Logistic regression | In the app (`LevelModel`) | Starts from the known chance; used only where its improvement holds |
| Linear and rank correlation | In the app (`RankCorrelation`, `TimingStudy`, `CrossSectionalStudy`) | |
| Genetic programming, symbolic search | In the app (`FormulaSearch`) | Finds real effects, see below |
| Change-point detection | In the app (`RegimeTransitions`, `DegradationMonitor`, `MarketChange`) | |
| Uncertainty | In the app (block bootstrap, deflated Sharpe, probability of overfitting, abstaining) | |
| Feature selection, ablation | In the app (score test with correction, ablation of rule parts) | |
| Anomaly detection | In the app (data quality states, unusual spread, volume and move in the evidence tools) | |
| Clustering | In the app for failures and order flow | No gain as a feature of level visits |
| Decision trees, boosting | Not added | No gain over chance on market data |
| Hidden Markov model | Not added | No gain over the features of volatility that exist |
| Kalman filter | Not added | Worse than the logistic model alone in all five markets |
| Entropy | Not added | No gain |
| Bayesian optimization | Not added | A mission tests at most 12 rules, and the grid of stops and targets has 9 points. Each point is one backtest, so there is nothing to save. A stronger search for the best parameter also raises the risk of overfitting. |
| Online learning | Not added | The model is fitted again on every study in less than a second. Versions change only through the champion and challenger test. |
| Bayesian estimation | Partly | The penalty of `LevelModel` is a normal prior with a standard deviation of 0.3 |

The comparison stays in the test sources. A family that gains on other markets, such as gold from an
imported file, can be found with the same command and then added.

## What the formula search finds

On all five coins the search found formulas that held on later bars after its corrections: high values of
the price relative to its last hour came before lower prices one hour later (rank correlation about -0.05
in both parts). FOT reports that the last move alone explains it. This is the known short-term
reversal. The costs of a trade are 1.4 times the average range of a five-minute bar, so the rules that
follow from it lost money and were rejected in the missions.

## Limits

- Crypto only. Gold and currencies need a file of the owner.
- The comparison reads the whole period, also the part that a mission would reserve. No rule was chosen with it.
- Times were measured on the build machine, not on a phone.

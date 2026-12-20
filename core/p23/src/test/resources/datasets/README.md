# Test datasets

`SYNTHETIC_eurusd_h1_sample.csv` is generated synthetic data (a smooth sine walk), not market data. It exists only to test the V5 H01 importer and is always imported with `isSynthetic = true`.

`SYNTHETIC_eurusd_h1_protocol.csv` is 1,200 generated H1 bars (a Gaussian random walk with a drift that changes every 150 bars, seed 20261220), not market data. It exists only for the V5 R04 research-protocol end-to-end test and is always imported with `isSynthetic = true`.

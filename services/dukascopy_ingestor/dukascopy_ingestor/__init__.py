"""Dukascopy stage-A offline BI5 ingestion package."""
from .bi5 import Bi5Error, Candle, Tick, decode_candles, decode_ticks  # noqa: F401

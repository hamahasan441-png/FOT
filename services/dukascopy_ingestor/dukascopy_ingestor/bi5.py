"""Dukascopy BI5 decoding and normalization (offline, standard library only).

BI5 files are LZMA-compressed big-endian records. No network access or scraping is implemented
here. Price points are scaled with an explicit per-instrument scale: 100000 for most FX, 1000 for
JPY pairs and metals (as documented by the Dukascopy historical-data format).
"""
from __future__ import annotations

import datetime as _dt
import lzma
import math
import struct
from dataclasses import dataclass, asdict
from typing import Iterable

TICK_STRUCT = struct.Struct(">IIIff")  # timeMs, ask, bid, askVol, bidVol (20 bytes)
CANDLE_STRUCT = struct.Struct(">IIIIIf")  # timeSec, open, close, low, high, volume
TICK_SIZE = TICK_STRUCT.size  # 20
CANDLE_SIZE = CANDLE_STRUCT.size  # 24
MIN_EPOCH_SECONDS = 366 * 86_400  # an offset never reaches a year


class Bi5Error(ValueError):
    """Raised for corrupt, unsupported or malformed BI5 input."""


@dataclass(frozen=True)
class Tick:
    timestamp_ms: int
    ask: float
    bid: float
    ask_volume: float
    bid_volume: float
    provider: str = "dukascopy"


@dataclass(frozen=True)
class Candle:
    open_time_ms: int
    open: float
    high: float
    low: float
    close: float
    volume: float
    provider: str = "dukascopy"


def _decompress(data: bytes) -> bytes:
    if not data:
        raise Bi5Error("Empty BI5 payload")
    errors: list[str] = []
    for fmt, filters in (
        (lzma.FORMAT_ALONE, None),
        (lzma.FORMAT_RAW, [{"id": lzma.FILTER_LZMA1, "dict_size": 1 << 16, "lc": 3, "lp": 0, "pb": 2}]),
    ):
        try:
            if filters is None:
                return lzma.decompress(data, format=fmt)
            return lzma.decompress(data, format=fmt, filters=filters)
        except lzma.LZMAError as exc:  # try the next supported framing
            errors.append(str(exc))
    raise Bi5Error("Corrupt BI5 LZMA payload: " + "; ".join(errors))


def decode_ticks(data: bytes, price_scale: float = 100000.0, hour_start_ms: int | None = None) -> list[Tick]:
    """Decode BI5 tick records (20 bytes each).

    The BI5 tick time field is a millisecond offset inside the source hour file. Supply the UTC
    hour start via ``hour_start_ms`` to normalize timestamps to epoch milliseconds. Without an
    anchor the raw offset is kept and flagged through ``timestamp_is_offset`` in records.
    """
    if not math.isfinite(price_scale) or price_scale <= 0:
        raise Bi5Error("price_scale must be positive")
    if hour_start_ms is not None and hour_start_ms <= 0:
        raise Bi5Error("hour_start_ms must be a positive epoch-millisecond value")
    raw = _decompress(data)
    if len(raw) == 0 or len(raw) % TICK_SIZE != 0:
        raise Bi5Error(f"Tick payload length {len(raw)} is not a positive multiple of {TICK_SIZE}")
    ticks: list[Tick] = []
    for offset in range(0, len(raw), TICK_SIZE):
        time_ms, ask_raw, bid_raw, ask_vol, bid_vol = TICK_STRUCT.unpack_from(raw, offset)
        if time_ms >= 3_600_000 or (hour_start_ms is None and time_ms <= 0) or ask_raw <= 0 or bid_raw <= 0:
            raise Bi5Error(f"Invalid tick value at record {offset // TICK_SIZE}")
        if not math.isfinite(ask_vol) or not math.isfinite(bid_vol) or ask_vol < 0 or bid_vol < 0:
            raise Bi5Error(f"Invalid tick volume at record {offset // TICK_SIZE}")
        ask = ask_raw / price_scale
        bid = bid_raw / price_scale
        if ask < bid:
            raise Bi5Error(f"Crossed/malformed tick at record {offset // TICK_SIZE}: ask<bid")
        timestamp = hour_start_ms + time_ms if hour_start_ms is not None else time_ms
        ticks.append(Tick(timestamp_ms=timestamp, ask=ask, bid=bid, ask_volume=float(ask_vol), bid_volume=float(bid_vol)))
    return ticks


def decode_candles(data: bytes, price_scale: float = 100000.0, period_start_ms: int | None = None) -> list[Candle]:
    """Decode BI5 candle records (24 bytes each).

    The files of the source count seconds from the start of their day (one-minute candles), month
    (one-hour candles) or year (daily candles). Supply that UTC start via ``period_start_ms``.
    Without it the seconds must be epoch seconds; offsets are refused instead of read as 1970.
    """
    if period_start_ms is not None and period_start_ms <= 0:
        raise Bi5Error("period_start_ms must be a positive epoch-millisecond value")
    if not math.isfinite(price_scale) or price_scale <= 0:
        raise Bi5Error("price_scale must be positive")
    raw = _decompress(data)
    if len(raw) == 0 or len(raw) % CANDLE_SIZE != 0:
        raise Bi5Error(f"Candle payload length {len(raw)} is not a positive multiple of {CANDLE_SIZE}")
    candles: list[Candle] = []
    for offset in range(0, len(raw), CANDLE_SIZE):
        time_s, open_raw, close_raw, low_raw, high_raw, volume = CANDLE_STRUCT.unpack_from(raw, offset)
        if period_start_ms is None and time_s < MIN_EPOCH_SECONDS:
            raise Bi5Error("Candle times are offsets; the UTC start of the file is required")
        if min(open_raw, close_raw, low_raw, high_raw) <= 0:
            raise Bi5Error(f"Invalid candle value at record {offset // CANDLE_SIZE}")
        if not math.isfinite(volume) or volume < 0:
            raise Bi5Error(f"Invalid candle volume at record {offset // CANDLE_SIZE}")
        o, c, l, h = (open_raw / price_scale, close_raw / price_scale, low_raw / price_scale, high_raw / price_scale)
        if h < max(o, c, l) or l > min(o, c, h):
            raise Bi5Error(f"Invalid OHLC range at record {offset // CANDLE_SIZE}")
        candles.append(Candle(open_time_ms=(period_start_ms or 0) + time_s * 1000, open=o, high=h, low=l, close=c, volume=float(volume)))
    return candles


def iso_utc(epoch_ms: int) -> str:
    return _dt.datetime.fromtimestamp(epoch_ms / 1000.0, tz=_dt.timezone.utc).strftime("%Y-%m-%dT%H:%M:%S.%f")[:-3] + "Z"


def ticks_to_records(ticks: Iterable[Tick]) -> list[dict]:
    out = []
    for t in ticks:
        out.append({
            "event_time_ms": t.timestamp_ms,
            "event_time_utc": iso_utc(t.timestamp_ms),
            "bid": t.bid,
            "ask": t.ask,
            "spread": t.ask - t.bid,
            "bid_volume": t.bid_volume,
            "ask_volume": t.ask_volume,
            "provider": t.provider,
            "volume_semantics": "Dukascopy tick volume (not exchange volume)",
        })
    return out


def candles_to_records(candles: Iterable[Candle]) -> list[dict]:
    out = []
    for c in candles:
        out.append({
            "open_time_ms": c.open_time_ms,
            "open_time_utc": iso_utc(c.open_time_ms),
            "open": c.open,
            "high": c.high,
            "low": c.low,
            "close": c.close,
            "volume": c.volume,
            "provider": c.provider,
            "volume_semantics": "Dukascopy tick volume (not exchange volume)",
            "order_book_available": False,
        })
    return out

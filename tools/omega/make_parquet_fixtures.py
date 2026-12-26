#!/usr/bin/env python3
"""Writes the Parquet files that ParquetFileTest reads, and the CSV that pyarrow itself reads from each of them.

The prices are made up: they test the reader, not a market. Run from the repository root:

    pip install pyarrow==27.0.0
    python3 tools/omega/make_parquet_fixtures.py

The files land in core/p23/src/test/resources/parquet/. Each NAME.parquet has NAME.expected.csv beside it, written
by pyarrow: timestamps as epoch milliseconds, numbers with Python's repr, an empty field for a missing value.
"""
import datetime as dt
import math
import os
import random

import pyarrow as pa
import pyarrow.parquet as pq

OUT = os.path.join("core", "p23", "src", "test", "resources", "parquet")


def bars(n, seed, step_minutes=5):
    r = random.Random(seed)
    start = dt.datetime(2024, 3, 1, tzinfo=dt.timezone.utc)
    t, o, h, l, c, v = [], [], [], [], [], []
    price = 2000.0
    for i in range(n):
        op = price
        cl = round(op + r.gauss(0, 1.5), 3)
        t.append(start + dt.timedelta(minutes=step_minutes * i))
        o.append(op)
        h.append(round(max(op, cl) + abs(r.gauss(0, 0.5)), 3))
        l.append(round(min(op, cl) - abs(r.gauss(0, 0.5)), 3))
        c.append(cl)
        v.append(float(r.randint(10, 500)))
        price = cl
    return t, o, h, l, c, v


def ms(x):
    return int(x.timestamp() * 1000)


def write_expected(name, header, rows):
    with open(os.path.join(OUT, name + ".expected.csv"), "w", newline="\n") as f:
        f.write(",".join(header) + "\n")
        for row in rows:
            f.write(",".join("" if x is None else (repr(x) if isinstance(x, float) else str(x)) for x in row) + "\n")


def expected_from(table):
    """What pyarrow reads back, in the form of the CSV that FOT makes."""
    cols = [table.column(i).to_pylist() for i in range(table.num_columns)]
    rows = []
    for i in range(table.num_rows):
        row = []
        for col in cols:
            x = col[i]
            if isinstance(x, dt.datetime):
                x = ms(x if x.tzinfo else x.replace(tzinfo=dt.timezone.utc))
            elif isinstance(x, float) and math.isnan(x):
                x = None
            row.append(x)
        rows.append(row)
    return table.column_names, rows


def main():
    os.makedirs(OUT, exist_ok=True)

    # 1. OHLCV as pandas writes it: nanosecond timestamps, Snappy, dictionary pages.
    t, o, h, l, c, v = bars(300, 1)
    table = pa.table({"timestamp": pa.array(t, pa.timestamp("ns", tz="UTC")), "open": o, "high": h, "low": l, "close": c, "volume": v})
    pq.write_table(table, os.path.join(OUT, "ohlcv_snappy.parquet"), compression="snappy", use_dictionary=True, row_group_size=128)
    write_expected("ohlcv_snappy", *expected_from(pq.read_table(os.path.join(OUT, "ohlcv_snappy.parquet"))))

    # 2. Gzip, no dictionary, data pages of version 2, millisecond timestamps and a column with missing values.
    t, o, h, l, c, v = bars(200, 2)
    vol = [None if i % 7 == 3 else x for i, x in enumerate(v)]
    table = pa.table({"time": pa.array(t, pa.timestamp("ms", tz="UTC")), "open": o, "high": h, "low": l, "close": c, "volume": pa.array(vol, pa.float64())})
    pq.write_table(table, os.path.join(OUT, "ohlcv_gzip_v2.parquet"), compression="gzip", use_dictionary=False, data_page_version="2.0")
    write_expected("ohlcv_gzip_v2", *expected_from(pq.read_table(os.path.join(OUT, "ohlcv_gzip_v2.parquet"))))

    # 3. Old INT96 timestamps without compression, as older Spark and pandas wrote them.
    t, o, h, l, c, v = bars(120, 3)
    table = pa.table({"datetime": pa.array(t, pa.timestamp("ns", tz="UTC")), "open": o, "high": h, "low": l, "close": c, "volume": v})
    pq.write_table(table, os.path.join(OUT, "ohlcv_int96.parquet"), compression="none", use_deprecated_int96_timestamps=True)
    write_expected("ohlcv_int96", *expected_from(pq.read_table(os.path.join(OUT, "ohlcv_int96.parquet"))))

    # 4. Bid and ask ticks with a text column that repeats (dictionary of strings) and a float32 column.
    r = random.Random(4)
    start = dt.datetime(2024, 3, 4, 8, tzinfo=dt.timezone.utc)
    times, bids, asks, sym, depth = [], [], [], [], []
    mid = 2050.0
    for i in range(250):
        mid += r.gauss(0, 0.05)
        times.append(start + dt.timedelta(milliseconds=137 * i))
        bids.append(round(mid - 0.1, 3))
        asks.append(round(mid + 0.1, 3))
        sym.append("XAUUSD")
        depth.append(round(r.uniform(0.1, 9.9), 2))
    table = pa.table({"symbol": sym, "timestamp": pa.array(times, pa.timestamp("us", tz="UTC")), "bid": bids, "ask": asks,
                      "bid_depth": pa.array(depth, pa.float32())})
    pq.write_table(table, os.path.join(OUT, "ticks_snappy.parquet"), compression="snappy")
    write_expected("ticks_snappy", *expected_from(pq.read_table(os.path.join(OUT, "ticks_snappy.parquet"))))

    # 5. Zstandard, which FOT does not read: the importer must say so.
    t, o, h, l, c, v = bars(50, 5)
    table = pa.table({"timestamp": pa.array(t, pa.timestamp("ms", tz="UTC")), "open": o, "high": h, "low": l, "close": c})
    pq.write_table(table, os.path.join(OUT, "ohlcv_zstd.parquet"), compression="zstd")

    print("pyarrow", pa.__version__, "wrote", sorted(os.listdir(OUT)))


if __name__ == "__main__":
    main()

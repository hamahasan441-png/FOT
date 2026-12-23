import lzma
import struct
import unittest

from dukascopy_ingestor import bi5
from dukascopy_ingestor.bi5 import CANDLE_STRUCT, TICK_STRUCT, Bi5Error, decode_candles, decode_ticks, iso_utc, ticks_to_records


def compress(raw: bytes) -> bytes:
    return lzma.compress(raw, format=lzma.FORMAT_ALONE)


class Bi5DecodeTest(unittest.TestCase):
    def test_tick_struct_size_and_decode_with_fx_scale(self):
        self.assertEqual(20, TICK_STRUCT.size)
        raw = struct.pack(">IIIff", 0, 110002, 110000, 1.0, 2.0) + struct.pack(">IIIff", 500, 110010, 110005, 0.5, 0.25)
        ticks = decode_ticks(compress(raw), price_scale=100000.0, hour_start_ms=1700000000000)
        self.assertEqual(2, len(ticks))
        self.assertAlmostEqual(1.10002, ticks[0].ask)
        self.assertAlmostEqual(1.10000, ticks[0].bid)
        self.assertEqual(1700000000000, ticks[0].timestamp_ms)
        self.assertEqual("dukascopy", ticks[0].provider)
        self.assertAlmostEqual(0.00002, ticks[0].ask - ticks[0].bid, places=10)
        recs = ticks_to_records(ticks)
        self.assertEqual(1.0, recs[0]["ask_volume"])
        self.assertIn("not exchange volume", recs[0]["volume_semantics"])
        self.assertEqual("2023-11-14T22:13:20.000Z", recs[0]["event_time_utc"])

    def test_jpy_and_metal_scale_1000(self):
        raw = struct.pack(">IIIIIf", 1700000000, 150000, 150050, 149990, 150100, 12.5)
        candles = decode_candles(compress(raw), price_scale=1000.0)
        self.assertEqual(1, len(candles))
        c = candles[0]
        self.assertAlmostEqual(150.0, c.open)
        self.assertAlmostEqual(150.05, c.close)
        self.assertAlmostEqual(149.99, c.low)
        self.assertAlmostEqual(150.1, c.high)
        self.assertEqual(1700000000000, c.open_time_ms)

    def test_candle_offsets_need_the_start_of_their_file(self):
        raw = struct.pack(">IIIIIf", 0, 110000, 110050, 109990, 110100, 7.5) + struct.pack(">IIIIIf", 60, 110000, 110050, 109990, 110100, 7.5)
        day = 1_706_659_200_000
        self.assertEqual([day, day + 60_000], [c.open_time_ms for c in decode_candles(compress(raw), period_start_ms=day)])
        with self.assertRaises(Bi5Error):
            decode_candles(compress(raw))

    def test_candle_decode_accepts_standard_fx_bytes(self):
        self.assertEqual(24, CANDLE_STRUCT.size)
        raw = struct.pack(">IIIIIf", 1700000000, 110000, 110050, 109990, 110100, 7.5)
        c = decode_candles(compress(raw))[0]
        self.assertAlmostEqual(1.1005, c.close)
        self.assertAlmostEqual(7.5, c.volume)
        self.assertEqual("dukascopy", c.provider)

    def test_corrupt_empty_truncated_and_crossed_inputs_raise(self):
        with self.assertRaises(Bi5Error):
            decode_ticks(b"")
        with self.assertRaises(Bi5Error):
            decode_ticks(b"not lzma at all")
        with self.assertRaises(Bi5Error):
            decode_ticks(compress(b"short"))
        crossed = struct.pack(">IIIff", 1000, 110000, 110010, 1.0, 1.0)
        with self.assertRaises(Bi5Error):
            decode_ticks(compress(crossed))
        bad_ohlc = struct.pack(">IIIIIf", 1700000000, 110000, 110500, 109000, 110100, 1.0)
        with self.assertRaises(Bi5Error):
            decode_candles(compress(bad_ohlc))
        negative_vol = struct.pack(">IIIIIf", 1700000000, 110000, 110000, 109000, 110100, -1.0)
        with self.assertRaises(Bi5Error):
            decode_candles(compress(negative_vol))
        with self.assertRaises(Bi5Error):
            decode_candles(compress(b"x" * 24), price_scale=0)
        # Zero timestamp must be rejected, never treated as valid data.
        with self.assertRaises(Bi5Error):
            decode_ticks(compress(struct.pack(">IIIff", 0, 1, 1, 0, 0)))
        with self.assertRaises(Bi5Error):
            decode_ticks(compress(struct.pack(">IIIff", 5, 110000, 110000, 1.0, 1.0)), hour_start_ms=-1)
        # Raw offset without anchor stays offset (documented limitation), never silently shifted.
        unanchored = decode_ticks(compress(struct.pack(">IIIff", 5, 110000, 110000, 1.0, 1.0)))
        self.assertEqual(5, unanchored[0].timestamp_ms)

    def test_nonfinite_inputs_and_ticks_outside_the_source_hour_are_rejected(self):
        for offset, volume, scale in [(3_600_000, 1, 1000), (1, float("inf"), 1000), (1, 1, float("nan"))]:
            with self.subTest(offset=offset, volume=volume, scale=scale), self.assertRaises(Bi5Error):
                decode_ticks(compress(TICK_STRUCT.pack(offset, 10, 9, volume, 1)), scale)
        with self.assertRaises(Bi5Error):
            decode_candles(compress(CANDLE_STRUCT.pack(10, 10, 10, 9, 11, float("inf"))))

    def test_iso_utc_normalization(self):
        self.assertEqual("1970-01-01T00:00:01.000Z", iso_utc(1000))


if __name__ == "__main__":
    unittest.main()

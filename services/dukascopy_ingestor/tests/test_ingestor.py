import csv
import hashlib
import json
import lzma
import struct
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

from dukascopy_ingestor import ingestor
from dukascopy_ingestor.ingestor import ChunkSpec, analyze_quality, run_ingest


def candle_bi5(rows):
    raw = b"".join(struct.pack(">IIIIIf", t, o, c, l, h, v) for t, o, c, l, h, v in rows)
    return lzma.compress(raw, format=lzma.FORMAT_ALONE)


def hour_rows(start_hour=0, count=3):
    rows = []
    for i in range(count):
        ts = 1700000000 + (start_hour + i) * 3600 - (1700000000 % 3600)
        base = 110000 + i * 10
        rows.append((ts, base, base + 5, base - 5, base + 10, 1.5))
    return rows


class IngestTest(unittest.TestCase):
    def test_offline_chunked_ingest_checksums_manifest_and_normalized_output(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            (root / "h1.bi5").write_bytes(candle_bi5(hour_rows(0, 3)))
            manifest_path = root / "out" / "manifest.json"
            output_path = root / "out" / "normalized.json"
            m = run_ingest(
                instrument="EURUSD", timeframe="1H",
                specs=[ChunkSpec("c1", "local://h1.bi5", kind="candle")],
                price_scale=100000.0, manifest_path=manifest_path, source_dir=root,
                normalized_output_path=output_path, clock_ms=1700000000000,
            )
            self.assertEqual("COMPLETED", m.status)
            self.assertEqual("OFFLINE_NO_NETWORK", m.license_status)
            self.assertEqual("VALID", m.quality.status)
            self.assertEqual(3, m.rows)
            self.assertEqual(1, len(m.chunks))
            self.assertEqual("COMPLETED", m.chunks[0].status)
            self.assertEqual(64, len(m.chunks[0].sha256))
            self.assertTrue(manifest_path.exists())
            self.assertTrue(output_path.exists())
            saved = json.loads(manifest_path.read_text())
            self.assertEqual(m.checksum_sha256, saved["checksum_sha256"])
            norm = json.loads(output_path.read_text())
            self.assertEqual(3, norm["rows"].__len__())
            self.assertEqual("dukascopy", norm["rows"][0]["provider"])
            self.assertAlmostEqual(1.5, norm["rows"][0]["volume"])
            self.assertIn("open_time_utc", json.loads(json.dumps(norm["rows"][0])))
            self.assertEqual(1699999200000, norm["rows"][0]["open_time_ms"])
            # Deterministic normalization checksum.
            m2_path = root / "out" / "manifest2.json"
            m2 = run_ingest("EURUSD", "1H", [ChunkSpec("c1", "local://h1.bi5")], 100000.0, m2_path, source_dir=root, clock_ms=1700000000000)
            self.assertEqual(m.checksum_sha256, m2.checksum_sha256)

    def test_csv_and_optional_parquet_normalization(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            (root / "h1.bi5").write_bytes(candle_bi5(hour_rows(0, 2)))
            manifest_path = root / "out" / "manifest.json"
            json_path = root / "out" / "normalized.json"
            csv_path = root / "out" / "normalized.csv"
            parquet_path = root / "out" / "normalized.parquet"
            m = run_ingest(
                instrument="EURUSD", timeframe="1H",
                specs=[ChunkSpec("c1", "local://h1.bi5", kind="candle")],
                price_scale=100000.0, manifest_path=manifest_path, source_dir=root,
                normalized_output_path=json_path, normalized_csv_path=csv_path,
                normalized_parquet_path=parquet_path, clock_ms=1700000000000,
            )
            self.assertEqual("COMPLETED", m.status)
            self.assertTrue(csv_path.exists())
            lines = csv_path.read_text(encoding="utf-8").strip().splitlines()
            self.assertEqual(3, len(lines))
            self.assertIn("open_time_ms", lines[0])
            self.assertIn("provider", lines[0])
            self.assertIn("dukascopy", lines[1])
            self.assertIn("Normalized CSV output written atomically.", m.notes)
            self.assertEqual("WRITTEN", m.outputs["csv"])
            self.assertEqual(m.outputs, json.loads(manifest_path.read_text())["outputs"])
            rows = json.loads(json_path.read_text())["rows"]
            with csv_path.open(encoding="utf-8", newline="") as stream:
                csv_rows = list(csv.DictReader(stream))
            self.assertEqual([1699999200000, 1700002800000], [int(row["open_time_ms"]) for row in csv_rows])
            self.assertEqual([1.1, 1.1001], [float(row["open"]) for row in csv_rows])
            self.assertEqual([{k: str(v) if v is not None else "" for k, v in row.items()} for row in rows], csv_rows)
            try:
                import pyarrow.parquet as pq
            except ImportError:
                self.assertEqual("NOT_CONFIGURED", m.outputs["parquet"])
                self.assertFalse(parquet_path.exists())
                self.assertTrue(any("Parquet normalization NOT_CONFIGURED" in n for n in m.notes))
            else:
                self.assertEqual("WRITTEN", m.outputs["parquet"])
                self.assertTrue(parquet_path.exists())
                self.assertTrue(any("Parquet output written" in n for n in m.notes))
                self.assertEqual(rows, pq.read_table(parquet_path).to_pylist())

    def test_missing_parquet_adapter_cannot_claim_a_csv_write(self):
        with tempfile.TemporaryDirectory() as tmp, patch.dict("sys.modules", {"pyarrow": None, "pyarrow.parquet": None}):
            root = Path(tmp)
            (root / "h1.bi5").write_bytes(candle_bi5(hour_rows(0, 2)))
            for csv_requested in (False, True):
                with self.subTest(csv=csv_requested):
                    csv_path = root / "bars.csv"
                    parquet_path = root / "bars.parquet"
                    manifest = run_ingest(
                        "EURUSD", "1H", [ChunkSpec("h1", "local://h1.bi5")], 100000.0,
                        root / "manifest.json", source_dir=root, normalized_parquet_path=parquet_path,
                        normalized_csv_path=csv_path if csv_requested else None,
                    )
                    self.assertEqual("COMPLETED", manifest.status)
                    self.assertEqual("NOT_CONFIGURED", manifest.outputs["parquet"])
                    self.assertTrue(any(n.startswith("Parquet normalization NOT_CONFIGURED") for n in manifest.notes))
                    self.assertFalse(parquet_path.exists())
                    self.assertEqual(csv_requested, csv_path.exists())
                    self.assertEqual(csv_requested, "Normalized CSV output written atomically." in manifest.notes)
                    self.assertEqual("WRITTEN" if csv_requested else None, manifest.outputs.get("csv"))

    def test_resume_skips_completed_chunks_keeps_failed_chunks_for_retry(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            good = candle_bi5(hour_rows(0, 2))
            (root / "c1.bi5").write_bytes(good)
            (root / "c2.bi5").write_bytes(b"corrupt chunk")
            manifest_path = root / "manifest.json"
            first = run_ingest("EURUSD", "1H", [ChunkSpec("c1", "local://c1.bi5"), ChunkSpec("c2", "local://c2.bi5")], 100000.0, manifest_path, source_dir=root, clock_ms=1, max_attempts=1)
            self.assertEqual("FAILED", first.status)
            self.assertEqual("COMPLETED", first.chunks[0].status)
            self.assertEqual("FAILED", first.chunks[1].status)
            self.assertIn("c1", first.resume["completed_chunk_ids"])
            (root / "c2.bi5").write_bytes(candle_bi5(hour_rows(2, 2)))
            specs = [ChunkSpec("c1", "local://c1.bi5"), ChunkSpec("c2", "local://c2.bi5")]
            clean = run_ingest("EURUSD", "1H", specs, 100000.0, root / "clean.json", source_dir=root,
                               normalized_output_path=root / "clean-rows.json", normalized_csv_path=root / "clean.csv")
            # Remove c1; resume must reuse the completed chunk from manifest, not fail on missing file.
            (root / "c1.bi5").unlink()
            second = run_ingest("EURUSD", "1H", specs, 100000.0, manifest_path, source_dir=root, clock_ms=2,
                                normalized_output_path=root / "rows.json", normalized_csv_path=root / "rows.csv")
            self.assertEqual("COMPLETED", second.status)
            self.assertEqual("COMPLETED", second.chunks[0].status)
            self.assertEqual(first.chunks[0].sha256, second.chunks[0].sha256)
            self.assertEqual("COMPLETED", second.chunks[1].status)
            self.assertEqual(clean.quality, second.quality)
            self.assertEqual(clean.checksum_sha256, second.checksum_sha256)
            self.assertEqual((root / "clean-rows.json").read_bytes(), (root / "rows.json").read_bytes())
            self.assertEqual((root / "clean.csv").read_bytes(), (root / "rows.csv").read_bytes())
            (root / "c2.bi5").unlink()
            repeated = run_ingest("EURUSD", "1H", specs, 100000.0, manifest_path, source_dir=root)
            self.assertEqual(clean.checksum_sha256, repeated.checksum_sha256)
            self.assertEqual("VALID", second.quality.status)
            self.assertEqual(4, second.rows)

    def test_missing_or_corrupt_resume_payload_requires_matching_source_bytes(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            source = root / "bars.bi5"
            source.write_bytes(candle_bi5(hour_rows()))
            args = ("EURUSD", "1H", [ChunkSpec("c1", "local://bars.bi5")], 100000, root / "m.json")
            first = run_ingest(*args, source_dir=root)
            cached = root / "m.json.chunks" / first.chunks[0].sha256
            cached.unlink()  # A manifest written before chunk caching also has no payload.
            restored = run_ingest(*args, source_dir=root)
            self.assertEqual(first.checksum_sha256, restored.checksum_sha256)
            cached.write_bytes(b"damaged")
            source.write_bytes(candle_bi5(hour_rows(3)))
            failed = run_ingest(*args, source_dir=root)
            self.assertEqual("FAILED", failed.status)
            self.assertEqual("checksum mismatch", failed.chunks[0].error)
            self.assertEqual("FAILED", run_ingest(*args, source_dir=root).status)

    def test_input_order_is_checked_before_normalized_output_is_sorted(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            (root / "bars.bi5").write_bytes(candle_bi5(list(reversed(hour_rows()))))
            result = run_ingest("EURUSD", "1H", [ChunkSpec("c1", "local://bars.bi5")], 100000,
                                root / "m.json", source_dir=root)
            self.assertEqual("FAILED", result.status)
            self.assertEqual(2, result.quality.out_of_order_count)

    def test_tick_cli_requires_utc_hour_for_normalization(self):
        from dukascopy_ingestor.__main__ import main
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            payload = struct.pack(">IIIff", 500, 110002, 110000, 1, 2)
            (root / "ticks.bi5").write_bytes(lzma.compress(payload, format=lzma.FORMAT_ALONE))
            args = ["--instrument", "EURUSD", "--timeframe", "tick", "--price-scale", "100000",
                    "--source-dir", str(root), "--manifest", str(root / "m.json"), "--output", str(root / "rows.json")]
            spec = "t|local://ticks.bi5|tick"
            self.assertEqual(1, main(args + ["--spec", spec]))
            self.assertFalse((root / "rows.json").exists())
            self.assertEqual(0, main(args + ["--spec", spec + "||1699999200000"]))
            self.assertEqual(1699999200500, json.loads((root / "rows.json").read_text())["rows"][0]["event_time_ms"])

    def test_corrupt_bi5_and_checksum_mismatch_fail_without_partial_manifest_claim(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            (root / "bad.bi5").write_bytes(b"not-bi5")
            m = run_ingest("EURUSD", "1H", [ChunkSpec("c1", "local://bad.bi5")], 100000.0, root / "m.json", source_dir=root, clock_ms=1)
            self.assertEqual("FAILED", m.status)
            self.assertEqual("FAILED", m.chunks[0].status)
            self.assertIn("corrupt BI5", m.chunks[0].error)
            good = candle_bi5(hour_rows(0, 1))
            (root / "good.bi5").write_bytes(good)
            m2 = run_ingest("EURUSD", "1H", [ChunkSpec("c1", "local://good.bi5", expected_sha256="0" * 64)], 100000.0, root / "m2.json", source_dir=root, clock_ms=1)
            self.assertEqual("FAILED", m2.status)
            self.assertIn("checksum mismatch", m2.chunks[0].error)

    def test_network_source_is_blocked_without_license_confirmation_and_no_request_is_made(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            m = run_ingest("EURUSD", "1H", [ChunkSpec("net", "https://example.invalid/data.bi5")], 100000.0, root / "m.json", license_env={}, clock_ms=1)
            self.assertEqual("BLOCKED", m.status)
            self.assertEqual("BLOCKED", m.license_status)
            self.assertIn("No request was made", m.notes[0])
            self.assertEqual(0, len(m.chunks))
            self.assertFalse(ingestor.network_license_confirmed({}))
            self.assertFalse(ingestor.network_license_confirmed({ingestor.LICENSE_ENV: "no"}))
            self.assertTrue(ingestor.network_license_confirmed({ingestor.LICENSE_ENV: "YES"}))

    def test_quality_analysis_detects_gap_duplicate_out_of_order_and_invalid_rows(self):
        base = 3600000
        rows = [
            {"open_time_ms": base, "open": 1.0, "high": 1.1, "low": 0.9, "close": 1.05, "volume": 1.0},
            {"open_time_ms": base + 3600000 * 2, "open": 1.0, "high": 1.1, "low": 0.9, "close": 1.05, "volume": 1.0},
        ]
        q = analyze_quality(rows, 3600000)
        self.assertEqual("GAP_DETECTED", q.status)
        self.assertEqual(1, q.gaps[0]["missing_bars"])
        contiguous = [
            rows[0],
            dict(rows[0], open_time_ms=base + 3600000),
            dict(rows[0], open_time_ms=base + 3600000),
            dict(rows[0], open_time_ms=base + 3600000 * 2),
        ]
        dup = analyze_quality(contiguous, 3600000)
        self.assertEqual("DUPLICATE", dup.status)
        self.assertEqual(1, dup.duplicate_count)
        ooo = analyze_quality([rows[1], rows[0]], 3600000)
        self.assertEqual("INVALID", ooo.status)
        self.assertEqual(1, ooo.out_of_order_count)
        invalid = analyze_quality([{"open_time_ms": base, "open": 1.0, "high": 0.5, "low": 0.9, "close": 1.0, "volume": 1.0}], 3600000)
        self.assertEqual("INVALID", invalid.status)
        self.assertEqual(1, invalid.invalid_rows)
        tick = analyze_quality([
            {"event_time_ms": 1000, "bid": 1.0, "ask": 1.01},
            {"event_time_ms": 1000, "bid": 1.0, "ask": 1.01},
            {"event_time_ms": 2000, "bid": 1.02, "ask": 1.01},
        ], None)
        self.assertEqual("INVALID", tick.status)
        self.assertEqual(1, tick.duplicate_count)
        self.assertEqual(1, tick.invalid_rows)


if __name__ == "__main__":
    unittest.main()

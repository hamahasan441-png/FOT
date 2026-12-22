"""CLI for offline Dukascopy BI5 ingestion. Network access remains blocked until license confirmation.

Usage:
  python -m dukascopy_ingestor --instrument EURUSD --timeframe 1H --price-scale 100000 \
      --spec 'chunkId|local://path/to/file.bi5|candle' [--spec ...] --manifest out/manifest.json \
      [--output out/normalized.json] [--csv-output out/normalized.csv] [--parquet-output out/normalized.parquet] [--source-dir dir]
"""
from __future__ import annotations

import argparse
import json
import sys
from pathlib import Path

from .ingestor import ChunkSpec, run_ingest


def _parse_spec(text: str) -> ChunkSpec:
    parts = text.split("|")
    if not 2 <= len(parts) <= 5:
        raise argparse.ArgumentTypeError("spec must be chunk_id|source[|kind[|expected_sha256[|hour_start_ms]]]")
    chunk_id, source = parts[0], parts[1]
    kind = parts[2] if len(parts) > 2 and parts[2] else "candle"
    expected = parts[3] if len(parts) > 3 and parts[3] else None
    if kind not in ("candle", "tick"):
        raise argparse.ArgumentTypeError("kind must be 'candle' or 'tick'")
    try:
        anchor = int(parts[4]) if len(parts) == 5 else None
    except ValueError as exc:
        raise argparse.ArgumentTypeError("hour_start_ms must be an integer") from exc
    return ChunkSpec(chunk_id=chunk_id, source=source, kind=kind, expected_sha256=expected, hour_start_ms=anchor)


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="FOT Dukascopy BI5 offline ingestor (network license-gated)")
    parser.add_argument("--instrument", required=True)
    parser.add_argument("--timeframe", required=True)
    parser.add_argument("--price-scale", type=float, required=True)
    parser.add_argument("--spec", action="append", type=_parse_spec, required=True)
    parser.add_argument("--manifest", required=True)
    parser.add_argument("--output")
    parser.add_argument("--csv-output")
    parser.add_argument("--parquet-output")
    parser.add_argument("--source-dir")
    args = parser.parse_args(argv)
    manifest = run_ingest(
        instrument=args.instrument,
        timeframe=args.timeframe,
        specs=args.spec,
        price_scale=args.price_scale,
        manifest_path=Path(args.manifest),
        source_dir=Path(args.source_dir) if args.source_dir else None,
        normalized_output_path=Path(args.output) if args.output else None,
        normalized_csv_path=Path(args.csv_output) if args.csv_output else None,
        normalized_parquet_path=Path(args.parquet_output) if args.parquet_output else None,
    )
    print(json.dumps({"status": manifest.status, "rows": manifest.rows, "licenseStatus": manifest.license_status, "checksum": manifest.checksum_sha256}))
    return 0 if manifest.status == "COMPLETED" else 1


if __name__ == "__main__":
    raise SystemExit(main())

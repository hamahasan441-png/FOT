"""Dukascopy historical ingestion pipeline: chunking, resume, checksums, quality manifests.

Stage A only. Network access is hard-gated by DUKASCOPY_LICENSE_CONFIRMED=YES; nothing scrapes
undocumented endpoints. Offline local BI5 ingestion works without the gate.
"""
from __future__ import annotations

import csv
import hashlib
import io
import json
import os
import re
import tempfile
from dataclasses import dataclass, field, asdict
from pathlib import Path
from typing import Callable, Iterable

from .bi5 import Bi5Error, decode_candles, decode_ticks, iso_utc, candles_to_records, ticks_to_records

PROVIDER = "dukascopy"
LICENSE_ENV = "FOT_DUKASCOPY_LICENSE_CONFIRMED"
MAX_CHUNK_BYTES = 16 * 1024 * 1024
MAX_CHUNKS = 10_000
MAX_ATTEMPTS = 3


class LicenseGateError(PermissionError):
    """Raised when network access is requested without written license confirmation."""


def network_license_confirmed(env: dict[str, str] | None = None) -> bool:
    source = os.environ if env is None else env
    return source.get(LICENSE_ENV, "").strip().upper() == "YES"


def require_network_license(env: dict[str, str] | None = None) -> None:
    if not network_license_confirmed(env):
        raise LicenseGateError(
            "Dukascopy network access is BLOCKED until the license/EULA position is confirmed in writing. "
            f"Set {LICENSE_ENV}=YES only after written confirmation; no scraping endpoint exists in this module."
        )


@dataclass
class ChunkSpec:
    chunk_id: str
    source: str  # local path or documented https/s3 object reference
    kind: str = "candle"  # "candle" or "tick"
    event_start_ms: int | None = None
    event_end_ms: int | None = None
    expected_sha256: str | None = None
    hour_start_ms: int | None = None  # UTC start of the file: hour (ticks), day, month or year (candles)


@dataclass
class ChunkResult:
    chunk_id: str
    source: str
    sha256: str
    bytes: int
    rows: int
    status: str  # COMPLETED or FAILED
    attempts: int
    error: str | None = None
    first_event_ms: int | None = None
    last_event_ms: int | None = None
    expected_sha256: str | None = None  # Preserve the pin across failed source reloads.


@dataclass
class QualitySummary:
    status: str  # VALID, GAP_DETECTED, DUPLICATE, INVALID, NOT_CONFIGURED
    rows: int
    first_event_ms: int | None
    last_event_ms: int | None
    gaps: list[dict] = field(default_factory=list)
    duplicate_count: int = 0
    out_of_order_count: int = 0
    invalid_rows: int = 0
    issues: list[str] = field(default_factory=list)


@dataclass
class IngestManifest:
    provider: str
    instrument: str
    timeframe: str
    price_scale: float
    source_mode: str  # offline-local, documented-network, blocked
    license_status: str  # OFFLINE_NO_NETWORK, CONFIRMED, BLOCKED
    generated_at_ms: int
    status: str  # COMPLETED, FAILED, BLOCKED, PARTIAL
    chunks: list[ChunkResult] = field(default_factory=list)
    quality: QualitySummary | None = None
    rows: int = 0
    checksum_sha256: str | None = None
    notes: list[str] = field(default_factory=list)
    resume: dict = field(default_factory=dict)
    # Optional since older manifests only recorded human-readable notes.
    outputs: dict[str, str] = field(default_factory=dict)

    def to_dict(self) -> dict:
        return asdict(self)


def atomic_write_bytes(path: Path, data: bytes) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    fd, tmp_name = tempfile.mkstemp(dir=str(path.parent), prefix=path.name + ".tmp-")
    try:
        with os.fdopen(fd, "wb") as fh:
            fh.write(data)
            fh.flush()
            os.fsync(fh.fileno())
        os.replace(tmp_name, path)
    finally:
        if os.path.exists(tmp_name):
            os.unlink(tmp_name)


def atomic_write_text(path: Path, text: str) -> None:
    atomic_write_bytes(path, text.encode("utf-8"))


def atomic_write_json(path: Path, payload: dict) -> None:
    atomic_write_text(path, json.dumps(payload, indent=2, sort_keys=True))


def _record_fieldnames(records: list[dict]) -> list[str]:
    fields: list[str] = []
    seen: set[str] = set()
    for rec in records:
        for key in rec:
            if key not in seen:
                seen.add(key)
                fields.append(key)
    return fields


def atomic_write_csv(path: Path, records: list[dict]) -> None:
    fields = _record_fieldnames(records)
    buffer = io.StringIO()
    writer = csv.DictWriter(buffer, fieldnames=fields, lineterminator="\n")
    writer.writeheader()
    for rec in records:
        writer.writerow({key: rec.get(key, "") for key in fields})
    atomic_write_text(path, buffer.getvalue())


def write_parquet_if_available(path: Path, records: list[dict]) -> tuple[str, str]:
    """Writes Parquet when pyarrow is installed. Otherwise reports NOT_CONFIGURED clearly."""
    if not records:
        return "NOT_CONFIGURED", "Parquet normalization skipped: no rows decoded."
    try:
        import pyarrow as pa  # type: ignore
        import pyarrow.parquet as pq  # type: ignore
    except ImportError:
        return "NOT_CONFIGURED", (
            "Parquet normalization NOT_CONFIGURED: pyarrow is not installed. "
            "JSON/CSV normalized outputs remain available; no Parquet file was written."
        )
    try:
        path.parent.mkdir(parents=True, exist_ok=True)
        columns = {name: [rec.get(name) for rec in records] for name in _record_fieldnames(records)}
        table = pa.table(columns)
        fd, tmp_name = tempfile.mkstemp(dir=str(path.parent), prefix=path.name + ".tmp-")
        os.close(fd)
        try:
            pq.write_table(table, tmp_name)
            os.replace(tmp_name, path)
        finally:
            if os.path.exists(tmp_name):
                os.unlink(tmp_name)
        return "WRITTEN", "Normalized Parquet output written atomically (pyarrow available)."
    except Exception as exc:  # optional dependency/path failure must be visible, not hidden
        return "FAILED", f"Parquet normalization FAILED: {type(exc).__name__}: {exc}. JSON/CSV normalized outputs remain available."


def _stable_checksum(records: list[dict]) -> str:
    canonical = json.dumps(records, sort_keys=True, separators=(",", ":"))
    return hashlib.sha256(canonical.encode("utf-8")).hexdigest()


def analyze_quality(records: list[dict], timeframe_ms: int | None, expected_start_ms: int | None = None, expected_end_ms: int | None = None) -> QualitySummary:
    key = "open_time_ms" if records and "open_time_ms" in records[0] else "event_time_ms"
    issues: list[str] = []
    gaps: list[dict] = []
    duplicates = 0
    invalid = 0
    timestamps: list[int] = []
    for rec in records:
        ts = rec.get(key)
        if not isinstance(ts, int) or ts <= 0:
            invalid += 1
            continue
        if key == "open_time_ms":
            o, h, l, c = rec.get("open"), rec.get("high"), rec.get("low"), rec.get("close")
            if None in (o, h, l, c) or min(o, h, l, c) <= 0 or h < max(o, c, l) or l > min(o, c, h) or (rec.get("volume") or 0) < 0:
                invalid += 1
                continue
        else:
            bid, ask = rec.get("bid"), rec.get("ask")
            if bid is None or ask is None or bid <= 0 or ask <= 0 or ask < bid:
                invalid += 1
                continue
        timestamps.append(ts)
    prev: int | None = None
    out_of_order = sum(ts < timestamps[i - 1] for i, ts in enumerate(timestamps) if i)
    if out_of_order:
        timestamps.sort()  # Count actual gaps and duplicates even in a rejected input stream.
    for ts in timestamps:
        if prev is not None:
            if ts == prev:
                duplicates += 1
            elif timeframe_ms and key == "open_time_ms":
                delta = ts - prev
                if delta > timeframe_ms and delta % timeframe_ms == 0 and prev % timeframe_ms == 0 and ts % timeframe_ms == 0:
                    gaps.append({"from_ms": prev + timeframe_ms, "to_ms": ts, "missing_bars": delta // timeframe_ms - 1})
        prev = ts
    if expected_start_ms is not None and timestamps and timestamps[0] > expected_start_ms and timeframe_ms:
        missing = (timestamps[0] - expected_start_ms) // timeframe_ms
        if missing > 0:
            gaps.append({"from_ms": expected_start_ms, "to_ms": timestamps[0], "missing_bars": missing})
    if expected_end_ms is not None and timestamps and timestamps[-1] < expected_end_ms and timeframe_ms:
        missing = (expected_end_ms - timestamps[-1]) // timeframe_ms
        if missing > 0:
            gaps.append({"from_ms": timestamps[-1] + timeframe_ms, "to_ms": expected_end_ms, "missing_bars": missing})
    if invalid:
        issues.append(f"{invalid} invalid row(s)")
    if duplicates:
        issues.append(f"{duplicates} duplicate timestamp(s)")
    if out_of_order:
        issues.append(f"{out_of_order} out-of-order timestamp(s)")
    if gaps:
        issues.append(f"{len(gaps)} gap segment(s)")
    status = "VALID"
    if invalid > 0:
        status = "INVALID"
    elif out_of_order > 0:
        status = "INVALID"
    elif gaps:
        status = "GAP_DETECTED"
    elif duplicates > 0:
        status = "DUPLICATE"
    return QualitySummary(
        status=status,
        rows=len(records),
        first_event_ms=timestamps[0] if timestamps else None,
        last_event_ms=timestamps[-1] if timestamps else None,
        gaps=gaps,
        duplicate_count=duplicates,
        out_of_order_count=out_of_order,
        invalid_rows=invalid,
        issues=issues,
    )


def _source_loader(spec: ChunkSpec, source_dir: Path | None, license_env: dict[str, str] | None) -> Callable[[], bytes]:
    if spec.source.startswith("local://") or not spec.source.startswith(("https://", "s3://")):
        rel = spec.source.replace("local://", "")
        path = (source_dir / rel) if source_dir is not None else Path(rel)
        return lambda: path.read_bytes()
    # Documented network sources only; hard license gate is evaluated before any call.
    require_network_license(license_env)

    def _fetch() -> bytes:
        if spec.source.startswith("https://"):
            import urllib.request

            with urllib.request.urlopen(spec.source, timeout=30) as response:  # noqa: S310 (documented https only)
                return response.read(MAX_CHUNK_BYTES + 1)
        if spec.source.startswith("s3://"):
            try:
                import boto3  # type: ignore
            except ImportError as exc:
                raise RuntimeError("boto3 is required for S3 requester-pays transfer; not installed.") from exc
            bucket_key = spec.source[len("s3://"):]
            bucket, _, key = bucket_key.partition("/")
            client = boto3.client("s3", region_name="eu-west-1")
            obj = client.get_object(Bucket=bucket, Key=key, RequestPayer="requester")
            return obj["Body"].read(MAX_CHUNK_BYTES + 1)
        raise RuntimeError("Unsupported source")

    return _fetch


def run_ingest(
    instrument: str,
    timeframe: str,
    specs: list[ChunkSpec],
    price_scale: float,
    manifest_path: Path,
    source_dir: Path | None = None,
    normalized_output_path: Path | None = None,
    normalized_csv_path: Path | None = None,
    normalized_parquet_path: Path | None = None,
    license_env: dict[str, str] | None = None,
    clock_ms: int | None = None,
    max_attempts: int = MAX_ATTEMPTS,
) -> IngestManifest:
    import time

    now_ms = clock_ms if clock_ms is not None else int(time.time() * 1000)
    if not specs or len({spec.chunk_id for spec in specs}) != len(specs):
        raise ValueError("Provide at least one chunk and use distinct chunk IDs")
    if len(specs) > MAX_CHUNKS:
        raise ValueError(f"Too many chunks ({len(specs)} > {MAX_CHUNKS})")
    # Resume from an existing manifest without overwriting completed work.
    previous_chunks: dict[str, ChunkResult] = {}
    if manifest_path.exists():
        try:
            previous = json.loads(manifest_path.read_text(encoding="utf-8"))
            same_series = (previous.get("instrument"), previous.get("timeframe"), previous.get("price_scale")) == (
                instrument, timeframe, price_scale
            )
            if same_series:
                previous_chunks = {c["chunk_id"]: ChunkResult(**c) for c in previous.get("chunks", [])}
        except (ValueError, KeyError, TypeError):
            previous_chunks = {}

    has_network = any(s.source.startswith(("https://", "s3://")) for s in specs)
    license_status = "OFFLINE_NO_NETWORK"
    notes: list[str] = []
    if has_network:
        if not network_license_confirmed(license_env):
            manifest = IngestManifest(
                provider=PROVIDER, instrument=instrument, timeframe=timeframe, price_scale=price_scale,
                source_mode="blocked", license_status="BLOCKED", generated_at_ms=now_ms, status="BLOCKED",
                notes=[f"Network ingestion blocked: {LICENSE_ENV}=YES requires written license confirmation. No request was made."],
            )
            atomic_write_json(manifest_path, manifest.to_dict())
            return manifest
        license_status = "CONFIRMED"

    records: list[dict] = []
    results: list[ChunkResult] = []
    cache_dir = manifest_path.with_name(manifest_path.name + ".chunks")
    kind_timeframe_ms: int | None = None
    for spec in specs:
        previous_chunk = previous_chunks.get(spec.chunk_id)
        expected = spec.expected_sha256
        if previous_chunk and previous_chunk.source == spec.source:
            previous_pin = previous_chunk.sha256 if previous_chunk.status == "COMPLETED" else previous_chunk.expected_sha256
            expected = expected or previous_pin
        attempts = 0
        last_error: str | None = None
        data: bytes | None = None
        from_cache = False
        if expected and re.fullmatch(r"[a-f0-9]{64}", expected):
            cached = cache_dir / expected
            try:
                with cached.open("rb") as stream:
                    payload = stream.read(MAX_CHUNK_BYTES + 1)
                if len(payload) <= MAX_CHUNK_BYTES and hashlib.sha256(payload).hexdigest() == expected:
                    data = payload
                    from_cache = True
            except FileNotFoundError:
                pass  # Legacy manifests and evicted cache entries reload from the source.
        loader = _source_loader(spec, source_dir, license_env)
        while attempts < max_attempts and data is None:
            attempts += 1
            try:
                raw = loader()
                if len(raw) > MAX_CHUNK_BYTES:
                    raise ValueError(f"Chunk exceeds max size {MAX_CHUNK_BYTES}")
                data = raw
            except LicenseGateError as exc:
                last_error = str(exc)
                break
            except Exception as exc:  # bounded retries for transient errors
                last_error = f"{type(exc).__name__}: {exc}"
        if data is None:
            results.append(ChunkResult(chunk_id=spec.chunk_id, source=spec.source, sha256="", bytes=0, rows=0, status="FAILED", attempts=attempts, error=last_error, expected_sha256=expected))
            break
        sha = hashlib.sha256(data).hexdigest()
        if expected and sha != expected:
            results.append(ChunkResult(chunk_id=spec.chunk_id, source=spec.source, sha256=sha, bytes=len(data), rows=0, status="FAILED", attempts=attempts, error="checksum mismatch", expected_sha256=expected))
            break
        try:
            if spec.kind == "tick":
                if spec.hour_start_ms is None or spec.hour_start_ms % 3_600_000 != 0:
                    raise Bi5Error("Tick normalization requires a UTC hour-start epoch in milliseconds")
                parsed = ticks_to_records(decode_ticks(data, price_scale, hour_start_ms=spec.hour_start_ms))
            else:
                candles = decode_candles(data, price_scale, period_start_ms=spec.hour_start_ms)
                parsed = candles_to_records(candles)
        except Bi5Error as exc:
            results.append(ChunkResult(chunk_id=spec.chunk_id, source=spec.source, sha256=sha, bytes=len(data), rows=0, status="FAILED", attempts=attempts, error=f"corrupt BI5: {exc}", expected_sha256=expected))
            break
        first_ms = parsed[0]["event_time_ms"] if spec.kind == "tick" and parsed else parsed[0]["open_time_ms"] if parsed else None
        last_ms = parsed[-1]["event_time_ms"] if spec.kind == "tick" and parsed else parsed[-1]["open_time_ms"] if parsed else None
        res = ChunkResult(chunk_id=spec.chunk_id, source=spec.source, sha256=sha, bytes=len(data), rows=len(parsed), status="COMPLETED", attempts=attempts, first_event_ms=first_ms, last_event_ms=last_ms)
        results.append(res)
        if not from_cache:
            atomic_write_bytes(cache_dir / sha, data)
        records.extend(parsed)

    if timeframe.endswith("m"):
        try:
            kind_timeframe_ms = int(timeframe[:-1]) * 60_000
        except ValueError:
            kind_timeframe_ms = None
    elif timeframe.endswith("H"):
        try:
            kind_timeframe_ms = int(timeframe[:-1]) * 3_600_000
        except ValueError:
            kind_timeframe_ms = None
    elif timeframe == "1D":
        kind_timeframe_ms = 86_400_000

    failed = [r for r in results if r.status != "COMPLETED"]
    if failed:
        manifest = IngestManifest(
            provider=PROVIDER, instrument=instrument, timeframe=timeframe, price_scale=price_scale,
            source_mode="documented-network" if has_network else "offline-local", license_status=license_status,
            generated_at_ms=now_ms, status="FAILED", chunks=results,
            notes=notes + [f"Chunk {failed[0].chunk_id} failed: {failed[0].error}. Completed chunks are kept in the manifest for resume."],
            resume={"completed_chunk_ids": [r.chunk_id for r in results if r.status == "COMPLETED"]},
        )
        atomic_write_json(manifest_path, manifest.to_dict())
        return manifest

    # Duplicate and ordering diagnostics on the merged stream (no silent removal).
    sorted_records = sorted(records, key=lambda r: r.get("open_time_ms", r.get("event_time_ms", 0)))
    quality = analyze_quality(records, kind_timeframe_ms if any("open_time_ms" in r for r in records) else None)
    rows_checksum = _stable_checksum(sorted_records)
    output_notes: list[str] = []
    outputs: dict[str, str] = {}
    if normalized_output_path is not None:
        atomic_write_json(normalized_output_path, {"instrument": instrument, "timeframe": timeframe, "provider": PROVIDER, "rows": sorted_records, "checksum_sha256": rows_checksum})
        outputs["json"] = "WRITTEN"
        output_notes.append("Normalized JSON output written atomically with deterministic checksum.")
    if normalized_csv_path is not None:
        atomic_write_csv(normalized_csv_path, sorted_records)
        outputs["csv"] = "WRITTEN"
        output_notes.append("Normalized CSV output written atomically.")
    if normalized_parquet_path is not None:
        parquet_status, parquet_note = write_parquet_if_available(normalized_parquet_path, sorted_records)
        outputs["parquet"] = parquet_status
        output_notes.append(parquet_note)
    manifest = IngestManifest(
        provider=PROVIDER, instrument=instrument, timeframe=timeframe, price_scale=price_scale,
        source_mode="documented-network" if has_network else "offline-local", license_status=license_status,
        generated_at_ms=now_ms, status="COMPLETED" if quality.status in ("VALID", "GAP_DETECTED", "DUPLICATE") else "FAILED",
        chunks=results, quality=quality, rows=len(sorted_records), checksum_sha256=rows_checksum,
        outputs=outputs,
        notes=notes + [
            "UTC timestamps normalized from epoch values.",
            "Dukascopy tick volume is broker tick volume, not exchange volume.",
            "Forex has no centralized order book; no Level 2 depth is produced.",
        ] + output_notes,
        resume={"completed_chunk_ids": [r.chunk_id for r in results if r.status == "COMPLETED"]},
    )
    atomic_write_json(manifest_path, manifest.to_dict())
    return manifest

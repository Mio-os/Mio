#!/usr/bin/env python3
"""G7 Per-Worktree Queryable Structured Observability CLI (OpenAI Harness Engineering telemetry SLOs)."""

from __future__ import annotations

import argparse
import json
import sqlite3
import sys
from pathlib import Path
from typing import Any


def _percentile(values: list[float], pct: float) -> float:
    if not values:
        return 0.0
    s = sorted(values)
    idx = min(len(s) - 1, max(0, int(round((pct / 100.0) * (len(s) - 1)))))
    return round(s[idx], 2)


def inspect_telemetry_dir(telemetry_dir: Path) -> dict[str, Any]:
    """Query JSONL timings, error spans, stderr panics, and SQLite DB/WAL sizes inside a run/worktree dir."""
    latencies_ms: list[float] = []
    error_spans: list[dict[str, Any]] = []
    startup_ms: float | None = None
    stderr_panics = 0
    jsonl_files = sorted(telemetry_dir.rglob("*.jsonl"))

    for jf in jsonl_files:
        for line in jf.read_text(encoding="utf-8", errors="replace").splitlines():
            if not line.strip():
                continue
            try:
                rec = json.loads(line)
            except json.JSONDecodeError:
                continue
            if not isinstance(rec, dict):
                continue
            for key in ("latency_ms", "duration_ms", "elapsed_ms"):
                if isinstance(rec.get(key), (int, float)):
                    latencies_ms.append(float(rec[key]))
                    break
            if isinstance(rec.get("startup_ms"), (int, float)):
                startup_ms = max(startup_ms or 0.0, float(rec["startup_ms"]))
            status = rec.get("status_code") or rec.get("status")
            level = str(rec.get("level") or "").lower()
            if (isinstance(status, int) and status >= 500) or level in {"error", "fatal", "panic"} or rec.get("error"):
                error_spans.append({"file": jf.name, "summary": str(rec.get("error") or rec.get("path") or status)[:120]})

    for logf in sorted(telemetry_dir.rglob("*stderr*.log")):
        text = logf.read_text(encoding="utf-8", errors="replace")
        for line in text.splitlines():
            if "panicked at" in line or "FATAL" in line or "OutOfMemoryError" in line:
                stderr_panics += 1

    db_stats: dict[str, dict[str, Any]] = {}
    max_wal_mb = 0.0
    for dbf in sorted(telemetry_dir.rglob("*.db")):
        wal = Path(str(dbf) + "-wal")
        wal_mb = round(wal.stat().st_size / (1024 * 1024), 3) if wal.is_file() else 0.0
        max_wal_mb = max(max_wal_mb, wal_mb)
        tables = 0
        try:
            conn = sqlite3.connect(f"file:{dbf}?mode=ro", uri=True)
            tables = conn.execute("SELECT count(*) FROM sqlite_master WHERE type='table'").fetchone()[0]
            conn.close()
        except Exception:
            tables = -1
        db_stats[dbf.name] = {"size_kb": round(dbf.stat().st_size / 1024.0, 2), "wal_mb": wal_mb, "tables": tables}

    return {
        "dir": str(telemetry_dir),
        "jsonl_files": len(jsonl_files),
        "timing_samples": len(latencies_ms),
        "p50_ms": _percentile(latencies_ms, 50),
        "p95_ms": _percentile(latencies_ms, 95),
        "p99_ms": _percentile(latencies_ms, 99),
        "startup_ms": startup_ms,
        "error_span_count": len(error_spans),
        "error_spans_sample": error_spans[:5],
        "stderr_panics": stderr_panics,
        "max_wal_mb": max_wal_mb,
        "databases": db_stats,
    }


def evaluate_slos(
    summary: dict[str, Any],
    *,
    max_startup_ms: float | None = None,
    max_p95_ms: float | None = None,
    max_error_spans: int | None = None,
    max_stderr_panics: int = 0,
    max_wal_mb: float | None = None,
) -> list[str]:
    breaches: list[str] = []
    if max_startup_ms is not None and summary["startup_ms"] is not None and summary["startup_ms"] > max_startup_ms:
        breaches.append(f"SLO_BREACH startup_ms={summary['startup_ms']} > {max_startup_ms}")
    if max_p95_ms is not None and summary["timing_samples"] > 0 and summary["p95_ms"] > max_p95_ms:
        breaches.append(f"SLO_BREACH p95_ms={summary['p95_ms']} > {max_p95_ms}")
    if max_error_spans is not None and summary["error_span_count"] > max_error_spans:
        breaches.append(f"SLO_BREACH error_span_count={summary['error_span_count']} > {max_error_spans}")
    if summary["stderr_panics"] > max_stderr_panics:
        breaches.append(f"SLO_BREACH stderr_panics={summary['stderr_panics']} > {max_stderr_panics}")
    if max_wal_mb is not None and summary["max_wal_mb"] > max_wal_mb:
        breaches.append(f"SLO_BREACH max_wal_mb={summary['max_wal_mb']} > {max_wal_mb}")
    return breaches


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="G7 Queryable Per-Worktree Structured Telemetry SLO Checker")
    parser.add_argument("--dir", required=True, help="Telemetry/worktree run directory to query")
    parser.add_argument("--max-startup-ms", type=float, default=None)
    parser.add_argument("--max-p95-ms", type=float, default=None)
    parser.add_argument("--max-error-spans", type=int, default=None)
    parser.add_argument("--max-stderr-panics", type=int, default=0)
    parser.add_argument("--max-wal-mb", type=float, default=None)
    args = parser.parse_args(argv)

    summary = inspect_telemetry_dir(Path(args.dir))
    breaches = evaluate_slos(
        summary,
        max_startup_ms=args.max_startup_ms,
        max_p95_ms=args.max_p95_ms,
        max_error_spans=args.max_error_spans,
        max_stderr_panics=args.max_stderr_panics,
        max_wal_mb=args.max_wal_mb,
    )
    print(json.dumps({"summary": summary, "slo_breaches": breaches}, indent=2, ensure_ascii=False))
    return 2 if breaches else 0


if __name__ == "__main__":
    raise SystemExit(main())

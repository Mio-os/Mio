#!/usr/bin/env python3
"""Track 12: Soak & Resource Leak Monitor (RSS MB, Windows Handles, SQLite WAL bytes linear slope)."""

from __future__ import annotations

import json
import time
from pathlib import Path
from typing import Any

import psutil

from tools.qa_runners.common import (
    Anomaly,
    ManagedServer,
    RunnerResult,
    append_jsonl,
    http_json,
    wait_for_quiet_host,
    write_json_atomic,
)


def _linear_slope(xs: list[float], ys: list[float]) -> float:
    n = len(xs)
    if n < 2:
        return 0.0
    mx = sum(xs) / n
    my = sum(ys) / n
    denom = sum((x - mx) ** 2 for x in xs)
    if denom == 0:
        return 0.0
    return sum((x - mx) * (y - my) for x, y in zip(xs, ys)) / denom


def run(
    *,
    scope: str = "diff",
    tier: str = "T2",
    fast_mode: bool = False,
    out_dir: Path,
    seed: int | None = None,
) -> tuple[RunnerResult, str]:
    t0 = time.perf_counter()
    _, infra_noise_tainted = wait_for_quiet_host(max_wait_s=12.0)
    total_rounds = 120 if fast_mode else 300
    sample_every = 10 if fast_mode else 20

    samples_path = out_dir / "soak_samples.jsonl"
    if samples_path.exists():
        samples_path.unlink()

    anomalies: list[Anomaly] = []
    samples: list[dict[str, Any]] = []
    errors = 0

    with ManagedServer("rust", token="qa-soak-tok") as srv:
        assert srv.proc is not None
        p = psutil.Process(srv.proc.pid)

        for r in range(1, total_rounds + 1):
            # Mixed realistic session create -> config read -> snapshot -> delete cycle
            c1, s_body = http_json(
                f"{srv.base_url}/api/v1/sessions/new",
                method="POST",
                body={"title": f"soak-round-{r}"},
                token=srv.token,
                timeout_s=5.0,
            )
            sid = str(s_body.get("id") or "") if isinstance(s_body, dict) else ""
            c2, _ = http_json(f"{srv.base_url}/api/v1/config", token=srv.token, timeout_s=5.0)
            c3 = 200
            c4 = 200
            if sid:
                c3, _ = http_json(f"{srv.base_url}/api/v1/sessions/{sid}/snapshot", token=srv.token, timeout_s=5.0)
                c4, _ = http_json(f"{srv.base_url}/api/v1/sessions/{sid}", method="DELETE", token=srv.token, timeout_s=5.0)
            if any(c >= 500 or c == 0 for c in (c1, c2, c3, c4)):
                errors += 1

            if r % sample_every == 0:
                mem = p.memory_info()
                rss_mb = round(mem.rss / (1024 * 1024), 3)
                handles = p.num_handles() if hasattr(p, "num_handles") else p.num_fds()
                children = len(p.children(recursive=True))
                wal_bytes = sum(
                    f.stat().st_size for f in srv.data_dir.rglob("*-wal") if f.is_file()
                )
                rec = {
                    "round": r,
                    "elapsed_s": round(time.perf_counter() - t0, 2),
                    "rss_mb": rss_mb,
                    "handles": handles,
                    "children": children,
                    "wal_bytes": wal_bytes,
                }
                samples.append(rec)
                append_jsonl(samples_path, rec)

        stderr_text = srv.read_stderr()
        panics = stderr_text.count("panicked at")

    # Skip first warm-up sample when computing steady-state leak slope
    steady = samples[1:] if len(samples) > 3 else samples
    xs = [s["round"] / 100.0 for s in steady]
    rss_slope = round(_linear_slope(xs, [s["rss_mb"] for s in steady]), 3)
    handle_slope = round(_linear_slope(xs, [float(s["handles"]) for s in steady]), 3)
    wal_end = samples[-1]["wal_bytes"] if samples else 0
    rss_start = samples[0]["rss_mb"] if samples else 0.0
    rss_end = samples[-1]["rss_mb"] if samples else 0.0

    # Tighter steady-state leak thresholds (10 MB / 15 handles per 100 rounds)
    if rss_slope > 10.0:
        anomalies.append(
            Anomaly(
                id="T12_RSS_MEMORY_LEAK",
                severity="high",
                summary=f"Steady-state RSS growth slope {rss_slope} MB/100 rounds exceeds 10 MB threshold ({rss_start} -> {rss_end} MB)",
                repro_command="python tools/qa_runners/run_track.py --track 12 --force",
                remediation_hint="Inspect unbounded HashMap/actor/session caches in mio-kernel and mio-server.",
                file_hint="core-rs/crates/mio-kernel/src/actor.rs",
            )
        )
    if handle_slope > 15.0:
        anomalies.append(
            Anomaly(
                id="T12_HANDLE_LEAK",
                severity="high",
                summary=f"Steady-state handle growth slope {handle_slope} handles/100 rounds exceeds 15 threshold",
                repro_command="python tools/qa_runners/run_track.py --track 12 --force",
                remediation_hint="Ensure SQLite connections, files, and tokio tasks are dropped cleanly after session delete.",
            )
        )
    if errors > 0 or panics > 0:
        anomalies.append(
            Anomaly(
                id="T12_SOAK_ERRORS",
                severity="fatal",
                summary=f"Soak test encountered errors={errors}, panics={panics} across {total_rounds} rounds",
                repro_command="python tools/qa_runners/run_track.py --track 12 --force",
                remediation_hint="Inspect rust_stderr tail in full.log.",
            )
        )

    summary = {
        "total_rounds": total_rounds,
        "samples_collected": len(samples),
        "rss_start_mb": rss_start,
        "rss_end_mb": rss_end,
        "rss_slope_mb_per_100": rss_slope,
        "handle_slope_per_100": handle_slope,
        "wal_bytes_end": wal_end,
        "errors": errors,
        "rust_panics": panics,
        "infra_noise_tainted": infra_noise_tainted,
    }
    sum_path = out_dir / "soak_summary.json"
    write_json_atomic(sum_path, summary)
    dur = round(time.perf_counter() - t0, 2)
    res = RunnerResult(
        track_id=12,
        track_slug="soak_leak",
        scope=scope,
        tier=tier,
        fast_mode=fast_mode,
        status="PASS" if not anomalies else "FAIL",
        exit_code=0 if not anomalies else 2,
        duration_s=dur,
        cases_executed=total_rounds,
        passed=total_rounds - errors,
        failed=len(anomalies),
        repro_command="python tools/qa_runners/run_track.py --track 12 --force",
        metrics=summary,
        anomalies=anomalies,
        evidence_files=[str(samples_path.resolve()), str(sum_path.resolve())],
    )
    return res, json.dumps(summary, indent=2) + "\n\n=== RUST STDERR TAIL ===\n" + stderr_text[-1200:]

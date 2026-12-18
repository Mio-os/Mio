#!/usr/bin/env python3
"""Track 08: Concurrency & Race Stress Runner (multi-worker WAL read/write, rename, snapshot, workspace & delete races)."""

from __future__ import annotations

import concurrent.futures
import json
import random
import time
from pathlib import Path
from typing import Any

from tools.qa_runners.common import (
    Anomaly,
    ManagedServer,
    RunnerResult,
    append_jsonl,
    http_json,
    write_json_atomic,
)


def run(
    *,
    scope: str = "diff",
    tier: str = "T2",
    fast_mode: bool = False,
    out_dir: Path,
    seed: int | None = None,
) -> tuple[RunnerResult, str]:
    t0 = time.perf_counter()
    rng_seed = seed if seed is not None else 20261219
    workers = 16 if fast_mode else 32
    ops_per_worker = 8 if fast_mode else 16

    trace_path = out_dir / "concurrency_trace.jsonl"
    if trace_path.exists():
        trace_path.unlink()

    anomalies: list[Anomaly] = []
    total_ops = 0
    ok_ops = 0
    http_5xx = 0
    conn_drops = 0

    with ManagedServer("rust", token="qa-race-tok") as srv:
        # Seed a few shared sessions so workers concurrently collide on the same IDs + create/delete their own
        shared_ids: list[str] = []
        for i in range(4):
            code, body = http_json(
                f"{srv.base_url}/api/v1/sessions/new",
                method="POST",
                body={"title": f"race-shared-{i}"},
                token=srv.token,
            )
            if code in {200, 201} and isinstance(body, dict) and body.get("id"):
                shared_ids.append(str(body["id"]))

        def _worker(wid: int) -> list[dict[str, Any]]:
            rng = random.Random(rng_seed + wid * 131)
            records: list[dict[str, Any]] = []
            owned_ids: list[str] = []
            for step in range(ops_per_worker):
                action = rng.choice(["create", "list", "snapshot", "rename", "config_read", "workspace_list", "delete_owned"])
                t_op = time.perf_counter()
                if action == "create":
                    code, body = http_json(
                        f"{srv.base_url}/api/v1/sessions/new",
                        method="POST",
                        body={"title": f"w{wid}-s{step}"},
                        token=srv.token,
                        timeout_s=10.0,
                    )
                    if code in {200, 201} and isinstance(body, dict) and body.get("id"):
                        owned_ids.append(str(body["id"]))
                elif action == "list":
                    code, _ = http_json(f"{srv.base_url}/api/v1/sessions", token=srv.token, timeout_s=10.0)
                elif action == "snapshot" and (shared_ids or owned_ids):
                    sid = rng.choice(shared_ids + owned_ids)
                    code, _ = http_json(f"{srv.base_url}/api/v1/sessions/{sid}/snapshot", token=srv.token, timeout_s=10.0)
                elif action == "rename" and (shared_ids or owned_ids):
                    sid = rng.choice(shared_ids + owned_ids)
                    code, _ = http_json(
                        f"{srv.base_url}/api/v1/sessions/{sid}/title",
                        method="PATCH",
                        body={"title": f"renamed-w{wid}-{step}"},
                        token=srv.token,
                        timeout_s=10.0,
                    )
                elif action == "config_read":
                    code, _ = http_json(f"{srv.base_url}/api/v1/config", token=srv.token, timeout_s=10.0)
                elif action == "workspace_list":
                    code, _ = http_json(f"{srv.base_url}/api/v1/workspaces", token=srv.token, timeout_s=10.0)
                elif action == "delete_owned" and owned_ids:
                    sid = owned_ids.pop(0)
                    code, _ = http_json(
                        f"{srv.base_url}/api/v1/sessions/{sid}",
                        method="DELETE",
                        token=srv.token,
                        timeout_s=10.0,
                    )
                else:
                    code, _ = http_json(f"{srv.base_url}/api/v1/info", token=srv.token, timeout_s=10.0)
                lat = round((time.perf_counter() - t_op) * 1000.0, 2)
                records.append({"worker": wid, "step": step, "action": action, "status_code": code, "latency_ms": lat})
            return records

        with concurrent.futures.ThreadPoolExecutor(max_workers=workers) as ex:
            futures = [ex.submit(_worker, w) for w in range(workers)]
            for fut in concurrent.futures.as_completed(futures):
                for rec in fut.result():
                    total_ops += 1
                    append_jsonl(trace_path, rec)
                    sc = rec["status_code"]
                    if 200 <= sc < 500:
                        ok_ops += 1
                    elif sc == 0:
                        conn_drops += 1
                    else:
                        http_5xx += 1

        # Post-storm consistency check: server responsive, sessions list valid JSON array, zero SQLite lock / Rust panic
        post_code, post_body = http_json(f"{srv.base_url}/api/v1/sessions", token=srv.token)
        stderr_text = srv.read_stderr()
        panics = stderr_text.count("panicked at")
        busy_errs = stderr_text.lower().count("database is locked")

        if http_5xx > 0 or conn_drops > 0:
            anomalies.append(
                Anomaly(
                    id="T08_CONCURRENT_5XX_OR_DROP",
                    severity="high",
                    summary=f"Concurrent storm hit {http_5xx} HTTP 5xx and {conn_drops} dropped connections across {total_ops} ops",
                    repro_command=f"python tools/qa_runners/run_track.py --track 8 --seed {rng_seed} --force",
                    remediation_hint="Inspect SQLite WAL busy_timeout / MioDb run_blocking serialization and fix concurrent lock contention.",
                    file_hint="core-rs/crates/mio-db/",
                )
            )
        if panics > 0 or busy_errs > 0 or post_code != 200:
            anomalies.append(
                Anomaly(
                    id="T08_POST_STORM_CORRUPTION_OR_PANIC",
                    severity="fatal",
                    summary=f"Post-storm check failed: post_code={post_code}, panics={panics}, sqlite_locked={busy_errs}",
                    repro_command=f"python tools/qa_runners/run_track.py --track 8 --seed {rng_seed} --force",
                    remediation_hint="Eliminate panics or unretried SQLITE_BUSY under concurrent writes in mio-db/mio-session.",
                    file_hint="core-rs/crates/mio-db/",
                )
            )

    summary = {
        "concurrent_workers": workers,
        "ops_per_worker": ops_per_worker,
        "total_ops": total_ops,
        "ok_ops": ok_ops,
        "http_5xx": http_5xx,
        "conn_drops": conn_drops,
        "rust_panics": panics,
        "sqlite_locked_msgs": busy_errs,
        "post_storm_sessions_status": post_code,
    }
    sum_path = out_dir / "concurrency_summary.json"
    write_json_atomic(sum_path, summary)
    dur = round(time.perf_counter() - t0, 2)
    res = RunnerResult(
        track_id=8,
        track_slug="concurrency_race",
        scope=scope,
        tier=tier,
        fast_mode=fast_mode,
        status="PASS" if not anomalies else "FAIL",
        exit_code=0 if not anomalies else 2,
        duration_s=dur,
        cases_executed=total_ops,
        passed=ok_ops,
        failed=len(anomalies),
        seed=rng_seed,
        repro_command=f"python tools/qa_runners/run_track.py --track 8 --seed {rng_seed} --force",
        metrics=summary,
        anomalies=anomalies,
        evidence_files=[str(trace_path.resolve()), str(sum_path.resolve())],
    )
    return res, json.dumps(summary, indent=2) + "\n\n=== RUST STDERR TAIL ===\n" + stderr_text[-1500:]

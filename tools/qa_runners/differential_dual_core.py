#!/usr/bin/env python3
"""Track 06: Rust vs JVM Dual-Core Differential Oracle (261 shared routes + schema-declared nondeterminism mask)."""

from __future__ import annotations

import json
import random
import re
import time
from pathlib import Path
from typing import Any

from tools.qa_runners.common import (
    REPO_ROOT,
    Anomaly,
    ManagedServer,
    RunnerResult,
    append_jsonl,
    http_json,
    write_json_atomic,
)

# Schema-declared volatile fields normalized before structural/value diff (never broad regex ignores)
NONDETERMINISTIC_KEYS = {
    "id",
    "nodeId",
    "node_id",
    "dataDir",
    "data_dir",
    "workspaceDir",
    "workspace_dir",
    "createdAt",
    "created_at",
    "updatedAt",
    "updated_at",
    "timestamp",
    "startedAt",
    "started_at",
    "uptimeMs",
    "uptime_ms",
    "serverTime",
    "port",
    "pid",
    "runtimeId",
    "host",
    "baseUrl",
    "sessionId",
    "workspaceId",
    "defaultWorkspaceId",
}

# Versioned allowlist of documented platform/core differences (e.g. JVM vs Rust capability tags or optional routes)
DUAL_CORE_DIFF_ALLOWLIST: dict[str, str] = {
    "/api/v1/info": "nodeCapabilities and engine metadata intentionally differ between Rust and JVM cores; protocolVersion & status must match.",
}


def normalize_payload(obj: Any) -> Any:
    """Recursively mask schema-declared volatile fields while preserving exact JSON types and structure."""
    if isinstance(obj, dict):
        out: dict[str, Any] = {}
        for k in sorted(obj.keys()):
            if k in NONDETERMINISTIC_KEYS:
                out[k] = f"<{type(obj[k]).__name__}>"
            else:
                out[k] = normalize_payload(obj[k])
        return out
    if isinstance(obj, list):
        return [normalize_payload(item) for item in obj]
    return obj


def compare_dual_core_response(
    route: str,
    method: str,
    rust_status: int,
    rust_body: Any,
    jvm_status: int,
    jvm_body: Any,
    *,
    strict_body: bool = False,
) -> tuple[bool, str]:
    """Compare Rust vs JVM HTTP response for a shared route.

    Returns (is_parity_ok, diff_reason). Used both live and in negative counterexample unit tests.
    """
    if rust_status != jvm_status:
        # Both cores returning 400 vs 422 or 200 vs 404 is a real contract drift!
        return False, f"HTTP status drift on {method} {route}: rust={rust_status} vs jvm={jvm_status}"

    if route in DUAL_CORE_DIFF_ALLOWLIST:
        if isinstance(rust_body, dict) and isinstance(jvm_body, dict):
            rp = rust_body.get("protocolVersion")
            jp = jvm_body.get("protocolVersion")
            if rp != jp:
                return False, f"protocolVersion drift on {route}: rust={rp} vs jvm={jp}"
        return True, "allowlisted_capability_diff"

    if strict_body:
        nr = normalize_payload(rust_body)
        nj = normalize_payload(jvm_body)
        if nr != nj:
            return False, f"Body drift on {method} {route}: rust={str(nr)[:120]} vs jvm={str(nj)[:120]}"
    else:
        # Verify identical top-level JSON shape (dict vs list vs primitive) & matching top-level keys on 2xx
        if 200 <= rust_status < 300:
            if type(rust_body) is not type(jvm_body):
                return False, f"JSON type drift on {method} {route}: rust={type(rust_body).__name__} vs jvm={type(jvm_body).__name__}"
            if isinstance(rust_body, dict) and isinstance(jvm_body, dict):
                rk, jk = set(rust_body.keys()), set(jvm_body.keys())
                if rk != jk:
                    return False, f"Top-level keys drift on {method} {route}: only_rust={sorted(rk - jk)} only_jvm={sorted(jk - rk)}"
    return True, "ok"


def _sub_path(raw_path: str) -> str:
    p = raw_path if raw_path.startswith("/") else "/" + raw_path
    if not p.startswith("/api/v1"):
        p = "/api/v1" + p
    p = re.sub(r"\{[^}]+\}", "qa-diff-nonexistent", p)
    p = re.sub(r":([A-Za-z0-9_]+)", "qa-diff-nonexistent", p)
    return p


def run(
    *,
    scope: str = "diff",
    tier: str = "T1",
    fast_mode: bool = False,
    out_dir: Path,
    seed: int | None = None,
) -> tuple[RunnerResult, str]:
    t0 = time.perf_counter()
    rng_seed = seed if seed is not None else 20261219
    rng = random.Random(rng_seed)

    reg_path = REPO_ROOT / "docs" / "specs" / "full_surface_registry.json"
    registry = json.loads(reg_path.read_text(encoding="utf-8"))
    shared_routes = [
        (p, m)
        for p, m in sorted(registry.get("httpRoutes", {}).items())
        if m.get("scope") == "shared-dual-core"
    ]
    # Focus surface sweep on safe GET routes + explicit stateful CRUD parity flows
    get_shared = [(p, m) for p, m in shared_routes if "get" in [x.lower() for x in m.get("methods", [])]]
    if fast_mode:
        selected_gets = rng.sample(get_shared, min(max(15, len(get_shared) // 8), len(get_shared)))
        selected_gets.sort(key=lambda kv: kv[0])
    else:
        selected_gets = get_shared

    diff_log = out_dir / "dual_core_diff.jsonl"
    if diff_log.exists():
        diff_log.unlink()

    anomalies: list[Anomaly] = []
    cases_executed = 0
    cases_passed = 0
    rust_port = 0
    jvm_port = 0
    logs: list[str] = []

    with ManagedServer("rust", token="qa-diff-tok") as rust_srv, ManagedServer("jvm", token="qa-diff-tok") as jvm_srv:
        rust_port = rust_srv.port
        jvm_port = jvm_srv.port

        # Phase 1: Lockstep Stateful Parity Flows against REAL shared Mio routes (expected-valid routes MUST NOT 404/405!)
        flows: list[tuple[str, str, Any, bool, bool]] = [
            ("/api/v1/info", "GET", None, False, True),
            ("/api/v1/providers", "GET", None, True, True),
            ("/api/v1/sessions", "GET", None, True, True),
            ("/api/v1/workspaces", "GET", None, False, True),
            ("/api/v1/config", "GET", None, False, True),
            ("/api/v1/presets", "GET", None, True, True),
            ("/api/v1/regex", "GET", None, True, True),
            ("/api/v1/knowledge/bases", "GET", None, True, True),
            ("/api/v1/skills", "GET", None, False, True),
            ("/api/v1/tools/catalog", "GET", None, False, True),
            ("/api/v1/sessions/nonexistent-qa-id", "GET", None, False, False),
            ("/api/v1/sessions/new", "POST", {"title": "QA Dual Core Parity"}, False, True),
        ]

        created_ids: dict[str, str] = {}
        for route, method, body, strict, must_be_2xx in flows:
            t_req = time.perf_counter()
            r_code, r_body = http_json(rust_srv.base_url + route, method=method, body=body, token=rust_srv.token)
            j_code, j_body = http_json(jvm_srv.base_url + route, method=method, body=body, token=jvm_srv.token)
            lat = round((time.perf_counter() - t_req) * 1000.0, 2)
            if must_be_2xx and (r_code in {404, 405} or j_code in {404, 405}):
                ok, reason = False, f"Expected-valid shared route {method} {route} returned 404/405 (rust={r_code}, jvm={j_code})"
            else:
                ok, reason = compare_dual_core_response(route, method, r_code, r_body, j_code, j_body, strict_body=strict)
            cases_executed += 1
            append_jsonl(
                diff_log,
                {
                    "phase": "stateful_flow",
                    "route": route,
                    "method": method,
                    "rust_port": rust_port,
                    "jvm_port": jvm_port,
                    "rust_status": r_code,
                    "jvm_status": j_code,
                    "match": ok,
                    "reason": reason,
                    "latency_ms": lat,
                },
            )
            if ok:
                cases_passed += 1
                if route == "/api/v1/sessions/new" and method == "POST" and isinstance(r_body, dict) and isinstance(j_body, dict):
                    created_ids["rust"] = str(r_body.get("id") or "")
                    created_ids["jvm"] = str(j_body.get("id") or "")
            else:
                anomalies.append(
                    Anomaly(
                        id=f"T06_DRIFT_{method}_{route.strip('/').replace('/', '_')[:36]}",
                        severity="high",
                        summary=reason,
                        repro_command=f"python tools/qa_runners/run_track.py --track 6 --seed {rng_seed} --force",
                        remediation_hint="Align Rust mio-server and JVM core:server route status/schema per docs/specs/api-and-protocol.md.",
                        file_hint="core-rs/crates/mio-server/src/routes/",
                    )
                )

        # Clean up created sessions in lockstep
        if created_ids.get("rust") and created_ids.get("jvm"):
            r_code, r_body = http_json(
                f"{rust_srv.base_url}/api/v1/sessions/{created_ids['rust']}", method="DELETE", token=rust_srv.token
            )
            j_code, j_body = http_json(
                f"{jvm_srv.base_url}/api/v1/sessions/{created_ids['jvm']}", method="DELETE", token=jvm_srv.token
            )
            ok, reason = compare_dual_core_response("/api/v1/sessions/{id}", "DELETE", r_code, r_body, j_code, j_body)
            cases_executed += 1
            append_jsonl(
                diff_log,
                {
                    "phase": "stateful_cleanup",
                    "route": "/api/v1/sessions/{id}",
                    "method": "DELETE",
                    "rust_port": rust_port,
                    "jvm_port": jvm_port,
                    "rust_status": r_code,
                    "jvm_status": j_code,
                    "match": ok,
                    "reason": reason,
                },
            )
            if ok:
                cases_passed += 1
            else:
                anomalies.append(
                    Anomaly(
                        id="T06_DRIFT_DELETE_SESSION",
                        severity="high",
                        summary=reason,
                        repro_command="python tools/qa_runners/run_track.py --track 6 --force",
                        remediation_hint="Align DELETE /api/v1/sessions/{id} status code between Rust and JVM servers.",
                    )
                )

        # Phase 2: Shared GET route matrix sweep
        for raw_path, meta in selected_gets:
            sub = _sub_path(raw_path)
            if "/stream" in sub or "/events" in sub or "/sse" in sub or "/ws" in sub:
                continue
            t_req = time.perf_counter()
            r_code, r_body = http_json(rust_srv.base_url + sub, method="GET", token=rust_srv.token, timeout_s=5.0)
            j_code, j_body = http_json(jvm_srv.base_url + sub, method="GET", token=jvm_srv.token, timeout_s=5.0)
            lat = round((time.perf_counter() - t_req) * 1000.0, 2)
            # For placeholder-ID GET routes, allow both returning 4xx (e.g. 404 vs 400) unless one succeeds (2xx) or crashes (5xx)
            if "qa-diff-nonexistent" in sub and (400 <= r_code < 500) and (400 <= j_code < 500):
                ok, reason = True, "both_4xx_on_nonexistent_id"
            else:
                ok, reason = compare_dual_core_response(sub, "GET", r_code, r_body, j_code, j_body, strict_body=False)
            cases_executed += 1
            append_jsonl(
                diff_log,
                {
                    "phase": "shared_surface",
                    "route": raw_path,
                    "method": "GET",
                    "rust_port": rust_port,
                    "jvm_port": jvm_port,
                    "rust_status": r_code,
                    "jvm_status": j_code,
                    "match": ok,
                    "reason": reason,
                    "latency_ms": lat,
                },
            )
            if ok:
                cases_passed += 1
            else:
                anomalies.append(
                    Anomaly(
                        id=f"T06_SURFACE_{raw_path.strip('/').replace('/', '_')[:36]}",
                        severity="medium" if (r_code < 500 and j_code < 500) else "high",
                        summary=reason,
                        repro_command=f"python tools/qa_runners/run_track.py --track 6 --seed {rng_seed} --force",
                        remediation_hint=f"Compare Rust ({meta.get('rustFile')}) vs JVM ({meta.get('kotlinFile')}) handler responses.",
                        file_hint=str(meta.get("rustFile") or ""),
                    )
                )

        logs.append("=== RUST STDERR TAIL ===\n" + rust_srv.read_stderr()[-1500:])
        logs.append("=== JVM STDERR TAIL ===\n" + jvm_srv.read_stderr()[-1500:])

    summary_path = out_dir / "dual_core_summary.json"
    summary = {
        "shared_routes_total": len(shared_routes),
        "cases_executed": cases_executed,
        "cases_passed": cases_passed,
        "drift_count": len(anomalies),
        "rust_port": rust_port,
        "jvm_port": jvm_port,
        "seed": rng_seed,
    }
    write_json_atomic(summary_path, summary)
    dur = round(time.perf_counter() - t0, 2)
    res = RunnerResult(
        track_id=6,
        track_slug="differential_dual_core",
        scope=scope,
        tier=tier,
        fast_mode=fast_mode,
        status="PASS" if not anomalies else "FAIL",
        exit_code=0 if not anomalies else 2,
        duration_s=dur,
        cases_executed=cases_executed,
        passed=cases_passed,
        failed=len(anomalies),
        seed=rng_seed,
        repro_command=f"python tools/qa_runners/run_track.py --track 6 --seed {rng_seed} --force",
        metrics=summary,
        anomalies=anomalies[:30],
        evidence_files=[str(diff_log.resolve()), str(summary_path.resolve())],
    )
    return res, json.dumps(summary, indent=2) + "\n" + "\n".join(logs)

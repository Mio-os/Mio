#!/usr/bin/env python3
"""Track 04: Contract & 4-State Dirty-Input Dynamic Route Prober across all 277 routes in full_surface_registry.json."""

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

# Public routes intentionally reachable without a Bearer token
PUBLIC_ROUTE_PREFIXES = (
    "/info",
    "/health",
    "/auth/",
    "/web-auth/",
    "/ping",
    "/pairing/",
)

# Destructive/host-mutating routes that must not be mutated with raw empty/random calls against host env
SKIP_MUTATION_SUBSTRINGS = (
    "/shutdown",
    "/restart",
    "/update/",
    "/backup/import",
    "/backup/restore",
    "/device/",
    "/mobile/",
    "/proot/",
    "/r2/",
)

DIRTY_PAYLOADS: list[tuple[str, dict[str, Any]]] = [
    ("case1_omitted_empty", {}),
    ("case2_explicit_nulls", {"id": None, "name": None, "limit": None, "maxSteps": None, "workspaceId": None}),
    ("case3_zero_and_empty_str", {"limit": 0, "maxTokens": 0, "timeoutMs": 0, "name": "", "workspaceId": "", "path": ""}),
    ("case4_hallucinated_unknown", {"__qa_hallucinated_field__": "boom", "unknownPositiveInt": 0}),
]


def _normalize_route_path(raw_path: str) -> str:
    p = raw_path if raw_path.startswith("/") else "/" + raw_path
    if not p.startswith("/api/v1"):
        p = "/api/v1" + p
    # Substitute axum `{param}` or `:param` placeholders with safe sentinel IDs
    p = re.sub(r"\{[^}]+\}", "qa-nonexistent-id", p)
    p = re.sub(r":([A-Za-z0-9_]+)", "qa-nonexistent-id", p)
    return p


def _is_public_route(raw_path: str) -> bool:
    norm = raw_path.removeprefix("/api/v1")
    return any(norm.startswith(pref) for pref in PUBLIC_ROUTE_PREFIXES)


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
    all_routes = sorted(registry.get("httpRoutes", {}).items())
    if fast_mode:
        target_count = max(28, len(all_routes) // 10)
        selected = rng.sample(all_routes, min(target_count, len(all_routes)))
        selected.sort(key=lambda kv: kv[0])
    else:
        selected = all_routes

    probe_log = out_dir / "dirty_probe_log.jsonl"
    if probe_log.exists():
        probe_log.unlink()

    anomalies: list[Anomaly] = []
    probes_executed = 0
    probes_passed = 0
    auth_bypass_hits = 0
    server_5xx_hits = 0
    stderr_panics = 0

    with ManagedServer("rust", token="qa-dirty-probe-secret") as srv:
        for raw_path, meta in selected:
            url = srv.base_url + _normalize_route_path(raw_path)
            methods = [m.upper() for m in (meta.get("methods") or ["GET"])]

            # 1. Auth fence check (unauthenticated request on first method)
            first_method = methods[0]
            if not _is_public_route(raw_path) and not any(s in raw_path for s in SKIP_MUTATION_SUBSTRINGS):
                t_req = time.perf_counter()
                code, body = http_json(url, method=first_method, body={} if first_method in {"POST", "PUT", "PATCH"} else None, token=None, timeout_s=5.0)
                lat = round((time.perf_counter() - t_req) * 1000.0, 2)
                probes_executed += 1
                ok = code in {401, 403, 404, 405}
                append_jsonl(
                    probe_log,
                    {"route": raw_path, "method": first_method, "case": "unauth_fence", "status_code": code, "ok": ok, "latency_ms": lat},
                )
                if ok:
                    probes_passed += 1
                else:
                    auth_bypass_hits += 1
                    anomalies.append(
                        Anomaly(
                            id=f"T04_UNAUTH_{raw_path.strip('/').replace('/', '_')[:40]}",
                            severity="fatal",
                            summary=f"Unauthenticated {first_method} {raw_path} returned HTTP {code} (expected 401/403)",
                            repro_command=f"python tools/qa_runners/run_track.py --track 4 --force",
                            remediation_hint="Ensure route is mounted behind mio-server Bearer auth middleware (`ServerAuth`).",
                            file_hint=str(meta.get("rustFile") or "core-rs/crates/mio-server/src/lib.rs"),
                        )
                    )

            # 2. Authenticated 4-state dirty-input probe
            for method in methods:
                if any(s in raw_path for s in SKIP_MUTATION_SUBSTRINGS):
                    # Still record safe GET check or skip destructive mutation
                    if method != "GET":
                        continue
                cases = DIRTY_PAYLOADS if method in {"POST", "PUT", "PATCH"} else [("get_probe", None)]
                if fast_mode and len(cases) > 2:
                    cases = [cases[0], cases[2], cases[3]]
                for case_name, payload in cases:
                    t_req = time.perf_counter()
                    code, body = http_json(url, method=method, body=payload, token=srv.token, timeout_s=5.0)
                    lat = round((time.perf_counter() - t_req) * 1000.0, 2)
                    probes_executed += 1
                    # Acceptable: clean 2xx/4xx OR explicit capability-gated 501 NOT_IMPLEMENTED; NEVER 500/502/503/0
                    is_expected_501 = code == 501 and isinstance(body, dict) and body.get("code") == "NOT_IMPLEMENTED"
                    ok = (200 <= code < 500) or is_expected_501
                    append_jsonl(
                        probe_log,
                        {"route": raw_path, "method": method, "case": case_name, "status_code": code, "ok": ok, "latency_ms": lat},
                    )
                    if ok:
                        probes_passed += 1
                    else:
                        server_5xx_hits += 1
                        anomalies.append(
                            Anomaly(
                                id=f"T04_5XX_{method}_{raw_path.strip('/').replace('/', '_')[:36]}",
                                severity="high",
                                summary=f"{method} {raw_path} [{case_name}] returned HTTP {code}: {str(body)[:120]}",
                                repro_command=f"python tools/qa_runners/run_track.py --track 4 --seed {rng_seed} --force",
                                remediation_hint="Handle omitted/null/0/unknown JSON fields cleanly at boundary and return 400/422 instead of 5xx.",
                                file_hint=str(meta.get("rustFile") or "core-rs/crates/mio-server/"),
                            )
                        )

        stderr_text = srv.read_stderr()
        stderr_panics = stderr_text.count("panicked at")
        if stderr_panics > 0:
            anomalies.append(
                Anomaly(
                    id="T04_RUST_PANIC",
                    severity="fatal",
                    summary=f"mio-server-rs logged {stderr_panics} panic(s) during dirty-input route sweep",
                    repro_command=f"python tools/qa_runners/run_track.py --track 4 --seed {rng_seed} --force",
                    remediation_hint="Inspect rust_stderr in full.log and eliminate unwrap()/expect() on untrusted request payloads.",
                    file_hint="core-rs/crates/mio-server/",
                )
            )

    summary_path = out_dir / "dirty_probe_summary.json"
    summary = {
        "routes_total_in_registry": len(all_routes),
        "routes_probed": len(selected),
        "probes_executed": probes_executed,
        "probes_passed": probes_passed,
        "auth_bypass_hits": auth_bypass_hits,
        "server_5xx_hits": server_5xx_hits,
        "stderr_panics": stderr_panics,
        "seed": rng_seed,
    }
    write_json_atomic(summary_path, summary)
    dur = round(time.perf_counter() - t0, 2)
    failed = len(anomalies)
    res = RunnerResult(
        track_id=4,
        track_slug="contract_dirty",
        scope=scope,
        tier=tier,
        fast_mode=fast_mode,
        status="PASS" if failed == 0 else "FAIL",
        exit_code=0 if failed == 0 else 2,
        duration_s=dur,
        cases_executed=probes_executed,
        passed=probes_passed,
        failed=failed,
        seed=rng_seed,
        repro_command=f"python tools/qa_runners/run_track.py --track 4 --seed {rng_seed} --force",
        metrics=summary,
        anomalies=anomalies[:30],
        evidence_files=[str(probe_log.resolve()), str(summary_path.resolve())],
    )
    return res, json.dumps(summary, indent=2) + "\n\n=== RUST STDERR TAIL ===\n" + stderr_text[-2000:]

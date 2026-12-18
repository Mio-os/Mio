#!/usr/bin/env python3
"""Track 01: White-Box Static Analysis, AST, Hygiene, Contract Coverage, Entropy GC & Doc Gardening."""

from __future__ import annotations

import json
import subprocess
import sys
import time
from pathlib import Path
from typing import Any

from tools.qa_runners.common import (
    REPO_ROOT,
    Anomaly,
    RunnerResult,
    write_json_atomic,
)


def _run_py(script: str, args: list[str], timeout_s: int = 180) -> tuple[int, str, float]:
    t0 = time.perf_counter()
    proc = subprocess.run(
        [sys.executable, str(REPO_ROOT / script), *args],
        cwd=str(REPO_ROOT),
        capture_output=True,
        text=True,
        encoding="utf-8",
        errors="replace",
        timeout=timeout_s,
        check=False,
    )
    dur = round(time.perf_counter() - t0, 2)
    out = (proc.stdout or "") + ("\n" + proc.stderr if proc.stderr else "")
    return proc.returncode, out, dur


def run(
    *,
    scope: str = "diff",
    tier: str = "T1",
    fast_mode: bool = False,
    out_dir: Path,
    seed: int | None = None,
) -> tuple[RunnerResult, str]:
    t0 = time.perf_counter()
    checks: list[tuple[str, str, list[str], str]] = [
        (
            "check_docs_and_contracts",
            "tools/check_docs_and_contracts.py",
            [],
            "Run `python tools/check_docs_and_contracts.py` and fix the failing doc/contract/full-surface/AST/hygiene gate.",
        ),
        (
            "entropy_gc_audit",
            "tools/entropy_gc_audit.py",
            ["--json"],
            "Run `python tools/entropy_gc_audit.py` and clean up reported drift, orphan symbols, or doc staleness.",
        ),
        (
            "doc_and_harness_gardener",
            "tools/doc_and_harness_gardener.py",
            ["--json"],
            "Run `python tools/doc_and_harness_gardener.py` and repair broken backticked paths, line caps, or harness rules.",
        ),
    ]
    if not fast_mode:
        checks.append(
            (
                "test_gates",
                "tools/test_gates.py",
                [],
                "Run `python tools/test_gates.py` and fix broken gate or negative counterexample tests.",
            )
        )

    logs: list[str] = []
    report: dict[str, Any] = {"checks": {}}
    anomalies: list[Anomaly] = []
    passed = 0
    failed = 0

    for name, script, cli_args, hint in checks:
        rc, out, dur = _run_py(script, cli_args)
        logs.append(f"=== {name} (rc={rc}, {dur}s) ===\n{out}\n")
        parsed_json = None
        if "--json" in cli_args and "{" in out:
            try:
                parsed_json = json.loads(out[out.index("{") :])
            except Exception:
                parsed_json = None
        report["checks"][name] = {"rc": rc, "duration_s": dur, "json": parsed_json}
        if rc == 0:
            passed += 1
        else:
            failed += 1
            tail = " | ".join(line.strip() for line in out.strip().splitlines()[-3:])[:220]
            anomalies.append(
                Anomaly(
                    id=f"T01_{name.upper()}",
                    severity="high",
                    summary=f"{name} exited {rc}: {tail}",
                    repro_command=f"python {script} {' '.join(cli_args)}".strip(),
                    remediation_hint=hint,
                    file_hint=script,
                )
            )

    rep_path = out_dir / "static_gc_report.json"
    write_json_atomic(rep_path, report)
    dur_total = round(time.perf_counter() - t0, 2)
    status = "PASS" if failed == 0 else "FAIL"
    res = RunnerResult(
        track_id=1,
        track_slug="static_gc",
        scope=scope,
        tier=tier,
        fast_mode=fast_mode,
        status=status,
        exit_code=0 if failed == 0 else 2,
        duration_s=dur_total,
        cases_executed=len(checks),
        passed=passed,
        failed=failed,
        repro_command="python tools/qa_runners/run_track.py --track 1 --force",
        metrics={"checks_total": len(checks), "checks_passed": passed, "checks_failed": failed},
        anomalies=anomalies,
        evidence_files=[str(rep_path.resolve())],
    )
    return res, "\n".join(logs)

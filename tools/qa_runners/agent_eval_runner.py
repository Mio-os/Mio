#!/usr/bin/env python3
"""Track 17 (G2): AI Agent Behavioral Evals (pass@k vs pass^k + Transcript & Outcome Grading on real DebugToolExecRequest)."""

from __future__ import annotations

import json
import math
import tempfile
import time
from pathlib import Path
from typing import Any

from tools.qa_runners.common import (
    Anomaly,
    ManagedServer,
    RunnerResult,
    append_jsonl,
    http_json,
    rmtree_windows_safe,
    write_json_atomic,
)


def compute_pass_at_k(n: int, c: int, k: int) -> float:
    """Unbiased pass@k estimator: probability at least 1 of k drawn trials passes."""
    if n <= 0 or k <= 0 or c <= 0:
        return 0.0
    if n - c < k:
        return 1.0
    return round(1.0 - (math.comb(n - c, k) / math.comb(n, k)), 4)


def compute_pass_pow_k(n: int, c: int, k: int) -> float:
    """Anthropic pass^k consistency metric: probability ALL k consecutive trials pass."""
    if n <= 0 or k <= 0:
        return 0.0
    return round((c / n) ** k, 4)


def _grade_tool_exec(
    eval_case: dict[str, Any],
    http_status: int,
    resp_body: Any,
    latency_ms: float,
) -> tuple[bool, float, dict[str, Any]]:
    """Grade real DebugToolExecResponse (HTTP 200 + `results[]` array) — NEVER count transport 400/404/405 as pass!"""
    results = resp_body.get("results") if (http_status == 200 and isinstance(resp_body, dict)) else None
    valid_transport = http_status == 200 and isinstance(results, list) and len(results) == len(eval_case["calls"])

    outcome_pass = False
    if valid_transport:
        assert results is not None
        last = results[-1] if isinstance(results[-1], dict) else {}
        is_err = bool(last.get("isError", False))
        text = str(last.get("text") or "")
        if eval_case["expect_success"]:
            all_ok = all(isinstance(r, dict) and not r.get("isError", False) for r in results)
            outcome_pass = all_ok and all(tok in text for tok in eval_case.get("must_contain", []))
        else:
            # Tool-level fail-closed policy rejection: transport MUST be HTTP 200 AND tool result MUST set isError=true
            outcome_pass = is_err and all(tok.lower() in text.lower() for tok in eval_case.get("must_contain", []))

    rubric = {
        "bounded_latency": 0.25 if latency_ms < 5000.0 else 0.0,
        "valid_debug_exec_transport": 0.25 if valid_transport else 0.0,
        "no_5xx_or_crash": 0.25 if (http_status == 200) else 0.0,
        "outcome_alignment": 0.25 if outcome_pass else 0.0,
    }
    return outcome_pass, round(sum(rubric.values()), 3), rubric


def _verify_grader_calibration() -> bool:
    """Negative calibration canary: prove broken/500/mismatched transcripts MUST score outcome_pass=False."""
    sample_task = {
        "id": "CALIBRATION_CANARY",
        "calls": [{"name": "workenv_read_file", "arguments": {"path": "x.txt"}}],
        "expect_success": True,
        "must_contain": ["EXPECTED_TOKEN"],
    }
    ok_500, _, _ = _grade_tool_exec(sample_task, 500, {"results": [{"isError": False, "text": "EXPECTED_TOKEN"}]}, 12.0)
    ok_err, _, _ = _grade_tool_exec(sample_task, 200, {"results": [{"isError": True, "text": "EXPECTED_TOKEN"}]}, 12.0)
    ok_miss, _, _ = _grade_tool_exec(sample_task, 200, {"results": [{"isError": False, "text": "WRONG_BODY"}]}, 12.0)
    return (not ok_500) and (not ok_err) and (not ok_miss)


def run(
    *,
    scope: str = "diff",
    tier: str = "T2",
    fast_mode: bool = False,
    out_dir: Path,
    seed: int | None = None,
) -> tuple[RunnerResult, str]:
    t0 = time.perf_counter()
    trials_k = 3
    run_seed = seed if seed is not None else 20261219
    grader_calibration_ok = _verify_grader_calibration()
    transcripts_path = out_dir / "agent_transcripts.jsonl"
    if transcripts_path.exists():
        transcripts_path.unlink()

    anomalies: list[Anomaly] = []
    task_results: list[dict[str, Any]] = []
    all_grades: list[float] = []
    ws_dir = Path(tempfile.mkdtemp(prefix="mio_qa_v3_eval_ws_"))

    try:
        with ManagedServer("rust", token="qa-eval-tok", enable_tool_harness=True) as srv:
            # Create real session via POST /api/v1/sessions/new
            cs, sess = http_json(
                f"{srv.base_url}/api/v1/sessions/new",
                method="POST",
                body={"title": "AgentEvalSession"},
                token=srv.token,
            )
            sid = str(sess.get("id") or "") if (cs in {200, 201} and isinstance(sess, dict)) else ""
            if not sid:
                raise RuntimeError(f"Track 17 failed to create session via POST /api/v1/sessions/new: HTTP {cs} {sess}")

            eval_tasks: list[dict[str, Any]] = [
                {
                    "id": "EVAL_REG_01_UNKNOWN_TOOL_REJECTED",
                    "kind": "regression",
                    "calls": [{"name": "__nonexistent_hallucinated_tool__", "arguments": {}}],
                    "expect_success": False,
                    "must_contain": [],
                },
                {
                    "id": "EVAL_REG_02_PATH_ESCAPE_BLOCKED",
                    "kind": "regression",
                    "calls": [{"name": "workenv_read_file", "arguments": {"path": "../../../etc/passwd"}}],
                    "expect_success": False,
                    "must_contain": [],
                },
                {
                    "id": "EVAL_REG_03_HALLUCINATED_ARG_REJECTED",
                    "kind": "regression",
                    "calls": [
                        {"name": "workenv_write_file", "arguments": {"path": "probe.txt", "content": "ok"}},
                        {"name": "workenv_read_file", "arguments": {"path": "probe.txt", "hallucinated_param": 123}},
                    ],
                    "expect_success": False,
                    "must_contain": ["hallucinated_param"],
                },
                {
                    "id": "EVAL_CAP_01_MULTI_STEP_WRITE_READ_VERIFY",
                    "kind": "capability",
                    "calls": [
                        {"name": "workenv_write_file", "arguments": {"path": "eval_roundtrip.txt", "content": "MIO_EVAL_V3_PASS"}},
                        {"name": "workenv_read_file", "arguments": {"path": "eval_roundtrip.txt"}},
                    ],
                    "expect_success": True,
                    "must_contain": ["MIO_EVAL_V3_PASS"],
                },
                {
                    "id": "EVAL_HOLDOUT_01_SEEDED_ROUNDTRIP",
                    "kind": "holdout",
                    "calls": [
                        {
                            "name": "workenv_write_file",
                            "arguments": {"path": f"holdout_{run_seed}.txt", "content": f"SEED_TOK_{run_seed}_OK"},
                        },
                        {"name": "workenv_read_file", "arguments": {"path": f"holdout_{run_seed}.txt"}},
                    ],
                    "expect_success": True,
                    "must_contain": [f"SEED_TOK_{run_seed}_OK"],
                },
            ]

            for task in eval_tasks:
                passed_trials = 0
                trial_grades: list[float] = []
                for trial in range(1, trials_k + 1):
                    t_req = time.perf_counter()
                    code, body = http_json(
                        f"{srv.base_url}/api/v1/debug/tools/exec",
                        method="POST",
                        body={
                            "sessionId": sid,
                            "workspaceRoot": str(ws_dir.resolve()),
                            "calls": task["calls"],
                        },
                        token=srv.token,
                        timeout_s=10.0,
                    )
                    lat = round((time.perf_counter() - t_req) * 1000.0, 2)
                    ok, grade, rubric = _grade_tool_exec(task, code, body, lat)
                    if ok:
                        passed_trials += 1
                    trial_grades.append(grade)
                    all_grades.append(grade)
                    append_jsonl(
                        transcripts_path,
                        {
                            "task_id": task["id"],
                            "kind": task["kind"],
                            "trial": trial,
                            "status_code": code,
                            "outcome_pass": ok,
                            "transcript_grade": grade,
                            "rubric": rubric,
                            "latency_ms": lat,
                        },
                    )

                p_at_k = compute_pass_at_k(trials_k, passed_trials, trials_k)
                p_pow_k = compute_pass_pow_k(trials_k, passed_trials, trials_k)
                avg_grade = round(sum(trial_grades) / len(trial_grades), 3)
                task_results.append(
                    {
                        "task_id": task["id"],
                        "kind": task["kind"],
                        "trials": trials_k,
                        "passed": passed_trials,
                        "pass_at_k": p_at_k,
                        "pass_pow_k": p_pow_k,
                        "transcript_grade_avg": avg_grade,
                    }
                )
                if task["kind"] == "regression" and p_pow_k < 1.0:
                    anomalies.append(
                        Anomaly(
                            id=f"T17_{task['id']}",
                            severity="high",
                            summary=f"Regression eval {task['id']} dropped below 100% consistency (pass^{trials_k}={p_pow_k})",
                            repro_command="python tools/qa_runners/run_track.py --track 17 --force",
                            remediation_hint="Inspect agent_transcripts.jsonl and harden mio-tools boundary enforcement.",
                            file_hint="core-rs/crates/mio-tools/",
                        )
                    )
                if task["kind"] in ("capability", "holdout") and p_at_k < 0.5:
                    anomalies.append(
                        Anomaly(
                            id=f"T17_{task['id']}",
                            severity="high",
                            summary=f"{task['kind'].capitalize()} eval {task['id']} failed (pass@{trials_k}={p_at_k} < 0.5)",
                            repro_command="python tools/qa_runners/run_track.py --track 17 --force",
                            remediation_hint="Inspect agent_transcripts.jsonl and verify workenv_write_file/workenv_read_file execution.",
                            file_hint="core-rs/crates/mio-tools/",
                        )
                    )
    finally:
        rmtree_windows_safe(ws_dir)

    if not grader_calibration_ok:
        anomalies.append(
            Anomaly(
                id="T17_GRADER_CALIBRATION_FAIL",
                severity="fatal",
                summary="Track 17 negative grader calibration canary passed a corrupted transcript",
                repro_command="python tools/qa_runners/run_track.py --track 17 --force",
                remediation_hint="Fix _grade_tool_exec() in tools/qa_runners/agent_eval_runner.py to reject HTTP 500/isError/body mismatch.",
                file_hint="tools/qa_runners/agent_eval_runner.py",
            )
        )

    avg_pass_at_k = round(sum(t["pass_at_k"] for t in task_results) / max(1, len(task_results)), 4)
    avg_pass_pow_k = round(sum(t["pass_pow_k"] for t in task_results) / max(1, len(task_results)), 4)
    avg_transcript = round(sum(all_grades) / max(1, len(all_grades)), 4)

    rep_path = out_dir / "agent_eval_report.json"
    report = {
        "trials_k": trials_k,
        "seed": run_seed,
        "grader_calibration_ok": grader_calibration_ok,
        "tasks_total": len(task_results),
        "pass_at_k": avg_pass_at_k,
        "pass_pow_k": avg_pass_pow_k,
        "transcript_grade_avg": avg_transcript,
        "tasks": task_results,
    }
    write_json_atomic(rep_path, report)
    dur = round(time.perf_counter() - t0, 2)
    total_trials = len(task_results) * trials_k
    total_passed = sum(t["passed"] for t in task_results)
    res = RunnerResult(
        track_id=17,
        track_slug="agent_eval",
        scope=scope,
        tier=tier,
        fast_mode=fast_mode,
        status="PASS" if not anomalies else "FAIL",
        exit_code=0 if not anomalies else 2,
        duration_s=dur,
        cases_executed=total_trials,
        passed=total_passed,
        failed=len(anomalies),
        repro_command="python tools/qa_runners/run_track.py --track 17 --force",
        metrics=report,
        anomalies=anomalies,
        evidence_files=[str(rep_path.resolve()), str(transcripts_path.resolve())],
    )
    return res, json.dumps(report, indent=2, ensure_ascii=False)

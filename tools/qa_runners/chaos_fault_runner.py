#!/usr/bin/env python3
"""Track 10: Chaos & Fault Injection Runner with RAII Zero-Leak Verification (429/500/mid-stream drop/malformed SSE/hard kill)."""

from __future__ import annotations

import http.server
import json
import socket
import socketserver
import threading
import time
from pathlib import Path
from typing import Any

import psutil

from tools.qa_runners.common import (
    Anomaly,
    ManagedServer,
    RunnerResult,
    http_json,
    write_json_atomic,
)


class _FaultState:
    mode: str = "ok"
    hits: int = 0


def _start_fault_llm_server(state: _FaultState) -> tuple[socketserver.ThreadingTCPServer, int]:
    class Handler(http.server.BaseHTTPRequestHandler):
        def log_message(self, format: str, *args: Any) -> None:
            return

        def do_POST(self) -> None:
            length = int(self.headers.get("Content-Length") or "0")
            if length > 0:
                self.rfile.read(length)
            state.hits += 1
            mode = state.mode
            if mode == "http_500":
                self.send_response(500)
                self.send_header("Content-Type", "application/json")
                self.end_headers()
                self.wfile.write(b'{"error":{"message":"chaos injected 500"}}')
            elif mode == "http_429":
                self.send_response(429)
                self.send_header("Retry-After", "0")
                self.send_header("Content-Type", "application/json")
                self.end_headers()
                self.wfile.write(b'{"error":{"message":"chaos injected rate limit"}}')
            elif mode == "drop_mid_stream":
                self.send_response(200)
                self.send_header("Content-Type", "text/event-stream")
                self.end_headers()
                self.wfile.write(b'data: {"choices":[{"delta":{"content":"partial-"}}]}\n\n')
                self.wfile.flush()
                # Abruptly close TCP socket mid-stream!
                try:
                    self.connection.shutdown(socket.SHUT_RDWR)
                except OSError:
                    pass
            elif mode == "malformed_json":
                self.send_response(200)
                self.send_header("Content-Type", "text/event-stream")
                self.end_headers()
                self.wfile.write(b'data: {"choices":[{"delta":BROKEN_JSON\n\ndata: [DONE]\n\n')
            else:
                self.send_response(200)
                self.send_header("Content-Type", "text/event-stream")
                self.end_headers()
                self.wfile.write(b'data: {"choices":[{"delta":{"content":"recovered ok"}}]}\n\ndata: [DONE]\n\n')

    srv = socketserver.ThreadingTCPServer(("127.0.0.1", 0), Handler)
    port = srv.server_address[1]
    t = threading.Thread(target=srv.serve_forever, daemon=True)
    t.start()
    return srv, port


def run(
    *,
    scope: str = "diff",
    tier: str = "T2",
    fast_mode: bool = False,
    out_dir: Path,
    seed: int | None = None,
) -> tuple[RunnerResult, str]:
    t0 = time.perf_counter()
    fault_state = _FaultState()
    mock_srv, mock_port = _start_fault_llm_server(fault_state)
    anomalies: list[Anomaly] = []
    scenarios: list[dict[str, Any]] = []
    server_pid = 0
    temp_dir_ref: Path | None = None
    stderr_text = ""

    try:
        with ManagedServer("rust", token="qa-chaos-tok") as srv:
            assert srv.proc is not None
            server_pid = srv.proc.pid
            temp_dir_ref = srv.data_dir

            # Seed provider + model + global chatModelId via real Mio REST routes
            http_json(
                f"{srv.base_url}/api/v1/providers/p-chaos",
                method="PUT",
                body={
                    "id": "p-chaos",
                    "name": "ChaosProvider",
                    "type": "OpenAI",
                    "baseUrl": f"http://127.0.0.1:{mock_port}/v1",
                    "apiKey": "sk-dummy-chaos",
                    "path": "/chat/completions",
                    "enabled": True,
                },
                token=srv.token,
            )
            http_json(
                f"{srv.base_url}/api/v1/models/m-chaos",
                method="PUT",
                body={
                    "id": "m-chaos",
                    "wireId": "chaos-model",
                    "name": "chaos-model",
                    "providerId": "p-chaos",
                    "type": "CHAT",
                    "inputModalities": ["TEXT"],
                    "outputModalities": ["TEXT"],
                    "contextTokens": 162000,
                },
                token=srv.token,
            )
            _, gcfg = http_json(f"{srv.base_url}/api/v1/config", token=srv.token)
            if isinstance(gcfg, dict):
                gcfg["chatModelId"] = "m-chaos"
                http_json(f"{srv.base_url}/api/v1/config", method="PUT", body=gcfg, token=srv.token)

            fault_modes = ["http_500", "http_429", "drop_mid_stream", "malformed_json", "ok"]
            for mode in fault_modes:
                fault_state.mode = mode
                hits_before = fault_state.hits
                _, sess = http_json(
                    f"{srv.base_url}/api/v1/sessions/new",
                    method="POST",
                    body={"modelId": "m-chaos"},
                    token=srv.token,
                )
                sid = str(sess.get("id") or "") if isinstance(sess, dict) else ""
                sc_send, send_body = http_json(
                    f"{srv.base_url}/api/v1/sessions/send",
                    method="POST",
                    body={"sessionId": sid, "parts": [{"type": "text", "content": f"Trigger fault {mode}"}]},
                    token=srv.token,
                    timeout_s=10.0,
                )
                # Poll real SessionSnapshotDto.running field until full exponential retry backoff settles (up to 45s)
                generating_settled = False
                saw_running_field = False
                deadline = time.perf_counter() + (38.0 if fast_mode else 45.0)
                while time.perf_counter() < deadline:
                    sc_snap, snap = http_json(f"{srv.base_url}/api/v1/sessions/{sid}/snapshot", token=srv.token, timeout_s=5.0)
                    if sc_snap == 200 and isinstance(snap, dict) and "running" in snap:
                        saw_running_field = True
                        # Wait until mock LLM was actually hit AND running returned to False
                        if fault_state.hits > hits_before and snap["running"] is False:
                            generating_settled = True
                            break
                    time.sleep(0.25)

                hits_delta = fault_state.hits - hits_before
                recovered_persisted = True
                if mode == "ok":
                    mc, msgs = http_json(f"{srv.base_url}/api/v1/sessions/{sid}/messages", token=srv.token, timeout_s=5.0)
                    recovered_persisted = mc == 200 and "recovered ok" in json.dumps(msgs, ensure_ascii=False)

                hc, _ = http_json(f"{srv.base_url}/api/v1/info", token=srv.token)
                ok = hc == 200 and sc_send == 200 and saw_running_field and hits_delta > 0 and generating_settled and recovered_persisted
                scenarios.append(
                    {
                        "mode": mode,
                        "send_status": sc_send,
                        "health_status": hc,
                        "saw_running_field": saw_running_field,
                        "mock_hits_delta": hits_delta,
                        "generating_settled": generating_settled,
                        "recovered_persisted": recovered_persisted,
                        "passed": ok,
                    }
                )
                if not ok:
                    anomalies.append(
                        Anomaly(
                            id=f"T10_CHAOS_{mode.upper()}",
                            severity="high",
                            summary=(
                                f"Chaos fault '{mode}' failed: send={sc_send}, health={hc}, "
                                f"saw_running={saw_running_field}, hits_delta={hits_delta}, settled={generating_settled}, recovered={recovered_persisted}"
                            ),
                            repro_command="python tools/qa_runners/run_track.py --track 10 --force",
                            remediation_hint="Ensure mio-llm/mio-kernel drops SessionSnapshotDto.running via RAII Drop guard on HTTP 429/500/stream drop.",
                            file_hint="core-rs/crates/mio-kernel/src/runner/mod.rs",
                        )
                    )

            stderr_text = srv.read_stderr()
            if "panicked at" in stderr_text:
                anomalies.append(
                    Anomaly(
                        id="T10_RUST_PANIC_UNDER_CHAOS",
                        severity="fatal",
                        summary="mio-server-rs panicked under chaos fault injection",
                        repro_command="python tools/qa_runners/run_track.py --track 10 --force",
                        remediation_hint="Inspect panic trace in full.log and replace unwrap with Result error propagation.",
                    )
                )
    finally:
        mock_srv.shutdown()
        mock_srv.server_close()

    # RAII Zero-Leak Assertions AFTER ManagedServer __exit__
    orphan_processes_after = 1 if (server_pid and psutil.pid_exists(server_pid)) else 0
    leaked_temp_files = 1 if (temp_dir_ref and temp_dir_ref.exists()) else 0
    if orphan_processes_after > 0 or leaked_temp_files > 0:
        anomalies.append(
            Anomaly(
                id="T10_RAII_LEAK",
                severity="high",
                summary=f"RAII teardown leaked orphan_processes={orphan_processes_after}, temp_dir_exists={leaked_temp_files}",
                repro_command="python tools/qa_runners/run_track.py --track 10 --force",
                remediation_hint="Ensure Windows process-tree teardown and SQLite WAL handle release complete before deleting temp dirs.",
            )
        )

    rep_path = out_dir / "chaos_report.json"
    report = {
        "faults_injected": len(scenarios),
        "faults_passed": sum(1 for s in scenarios if s["passed"]),
        "mock_llm_hits": fault_state.hits,
        "orphan_processes_after": orphan_processes_after,
        "leaked_temp_files": leaked_temp_files,
        "scenarios": scenarios,
    }
    write_json_atomic(rep_path, report)
    dur = round(time.perf_counter() - t0, 2)
    res = RunnerResult(
        track_id=10,
        track_slug="chaos_fault",
        scope=scope,
        tier=tier,
        fast_mode=fast_mode,
        status="PASS" if not anomalies else "FAIL",
        exit_code=0 if not anomalies else 2,
        duration_s=dur,
        cases_executed=len(scenarios) + 2,
        passed=report["faults_passed"] + (2 - orphan_processes_after - leaked_temp_files),
        failed=len(anomalies),
        repro_command="python tools/qa_runners/run_track.py --track 10 --force",
        metrics=report,
        anomalies=anomalies,
        evidence_files=[str(rep_path.resolve())],
    )
    return res, json.dumps(report, indent=2) + "\n\n=== RUST STDERR TAIL ===\n" + stderr_text[-1500:]

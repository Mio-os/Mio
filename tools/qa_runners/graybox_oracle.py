#!/usr/bin/env python3
"""Track 03: Gray-Box 3-Way Oracle (Real Outbound HTTP RequestBody x SQLite 5-DB Persistence x Rust stderr Zero-Panic)."""

from __future__ import annotations

import http.server
import json
import socketserver
import sqlite3
import threading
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


def _start_capture_llm(capture_path: Path) -> tuple[socketserver.ThreadingTCPServer, int, list[dict[str, Any]]]:
    captured: list[dict[str, Any]] = []

    class Handler(http.server.BaseHTTPRequestHandler):
        def log_message(self, format: str, *args: Any) -> None:
            return

        def do_POST(self) -> None:
            length = int(self.headers.get("Content-Length") or "0")
            raw = self.rfile.read(length).decode("utf-8", errors="replace") if length > 0 else "{}"
            try:
                parsed = json.loads(raw)
            except json.JSONDecodeError:
                parsed = {"raw": raw}
            rec = {"path": self.path, "body": parsed, "ts": time.time()}
            captured.append(rec)
            append_jsonl(capture_path, rec)
            self.send_response(200)
            self.send_header("Content-Type", "text/event-stream")
            self.end_headers()
            reply = 'data: {"choices":[{"delta":{"content":"GRAYBOX_ECHO_OK"}}]}\n\ndata: [DONE]\n\n'
            self.wfile.write(reply.encode("utf-8"))

    srv = socketserver.ThreadingTCPServer(("127.0.0.1", 0), Handler)
    port = srv.server_address[1]
    threading.Thread(target=srv.serve_forever, daemon=True).start()
    return srv, port, captured


def _seed_chat_stack(srv: ManagedServer, mock_port: int, model_wire_id: str) -> str:
    """Seed provider, model, global selection, and a fresh session via real Mio REST routes."""
    http_json(
        f"{srv.base_url}/api/v1/providers/p-qa-mock",
        method="PUT",
        body={
            "id": "p-qa-mock",
            "name": "QA-Mock-OpenAI",
            "type": "OpenAI",
            "baseUrl": f"http://127.0.0.1:{mock_port}/v1",
            "apiKey": "sk-dummy-qa-mock",
            "path": "/chat/completions",
            "enabled": True,
        },
        token=srv.token,
    )
    http_json(
        f"{srv.base_url}/api/v1/models/m-qa-chat",
        method="PUT",
        body={
            "id": "m-qa-chat",
            "wireId": model_wire_id,
            "name": model_wire_id,
            "providerId": "p-qa-mock",
            "type": "CHAT",
            "inputModalities": ["TEXT"],
            "outputModalities": ["TEXT"],
            "contextTokens": 162000,
        },
        token=srv.token,
    )
    _, gcfg = http_json(f"{srv.base_url}/api/v1/config", token=srv.token)
    if isinstance(gcfg, dict):
        gcfg["chatModelId"] = "m-qa-chat"
        http_json(f"{srv.base_url}/api/v1/config", method="PUT", body=gcfg, token=srv.token)
    _, sess = http_json(
        f"{srv.base_url}/api/v1/sessions/new",
        method="POST",
        body={"modelId": "m-qa-chat"},
        token=srv.token,
    )
    sid = str(sess.get("id") or "") if isinstance(sess, dict) else ""
    http_json(
        f"{srv.base_url}/api/v1/selection",
        method="PUT",
        body={"modelId": "m-qa-chat", "sessionId": sid},
        token=srv.token,
    )
    return sid


def run(
    *,
    scope: str = "diff",
    tier: str = "T2",
    fast_mode: bool = False,
    out_dir: Path,
    seed: int | None = None,
) -> tuple[RunnerResult, str]:
    t0 = time.perf_counter()
    capture_path = out_dir / "mock_requests.jsonl"
    if capture_path.exists():
        capture_path.unlink()
    mock_srv, mock_port, captured = _start_capture_llm(capture_path)

    anomalies: list[Anomaly] = []
    sentinel_prompt = "GRAYBOX_SENTINEL_7194"
    model_wire_id = "graybox-model-v1"
    sqlite_rows_verified = 0
    request_bodies_checked = 0
    stderr_panic_count = 0
    body_has_sentinel = False
    body_has_model = False
    found_session_in_db = False
    found_message_in_db = False
    stderr_text = ""

    try:
        with ManagedServer("rust", token="qa-graybox-tok") as srv:
            sid = _seed_chat_stack(srv, mock_port, model_wire_id)
            sc_send, send_body = http_json(
                f"{srv.base_url}/api/v1/sessions/send",
                method="POST",
                body={
                    "sessionId": sid,
                    "parts": [{"type": "text", "content": sentinel_prompt}],
                },
                token=srv.token,
                timeout_s=10.0,
            )

            deadline = time.perf_counter() + 12.0
            while time.perf_counter() < deadline:
                if captured:
                    sc_snap, snap = http_json(f"{srv.base_url}/api/v1/sessions/{sid}/snapshot", token=srv.token)
                    if sc_snap == 200 and isinstance(snap, dict) and snap.get("running") is False:
                        break
                time.sleep(0.2)

            # Oracle Check 1: Real Outbound HTTP Request Body
            request_bodies_checked = len(captured)
            body_has_sentinel = any(sentinel_prompt in json.dumps(r["body"], ensure_ascii=False) for r in captured)
            body_has_model = any(
                (isinstance(r["body"], dict) and r["body"].get("model") == model_wire_id) for r in captured
            )
            if request_bodies_checked == 0 or not body_has_sentinel or not body_has_model:
                anomalies.append(
                    Anomaly(
                        id="T03_OUTBOUND_REQUEST_MISMATCH",
                        severity="fatal",
                        summary=f"Outbound LLM request check failed: captured={request_bodies_checked}, has_sentinel={body_has_sentinel}, has_model={body_has_model}, send_rc={sc_send}, body={str(send_body)[:120]}",
                        repro_command="python tools/qa_runners/run_track.py --track 3 --force",
                        remediation_hint="Verify /api/v1/sessions/send payload serialization and provider routing in mio-kernel/mio-llm.",
                        file_hint="core-rs/crates/mio-kernel/src/runner/mod.rs",
                    )
                )

            # Oracle Check 2: Direct SQLite DB Row Persistence Check (including WAL checkpoint visibility)
            for dbf in sorted(srv.data_dir.rglob("*.db")):
                try:
                    conn = sqlite3.connect(f"file:{dbf}?mode=ro", uri=True)
                    tables = [r[0] for r in conn.execute("SELECT name FROM sqlite_master WHERE type='table'").fetchall()]
                    if "session" in tables:
                        cnt = conn.execute("SELECT count(*) FROM session WHERE id = ?", (sid,)).fetchone()[0]
                        if cnt > 0:
                            found_session_in_db = True
                            sqlite_rows_verified += int(cnt)
                    if "message" in tables:
                        cnt_m = conn.execute("SELECT count(*) FROM message WHERE session_id = ?", (sid,)).fetchone()[0]
                        if cnt_m > 0:
                            found_message_in_db = True
                            sqlite_rows_verified += int(cnt_m)
                    conn.close()
                except Exception:
                    continue
            if not found_session_in_db or not found_message_in_db or sqlite_rows_verified < 2:
                anomalies.append(
                    Anomaly(
                        id="T03_SQLITE_PERSISTENCE_MISSING",
                        severity="fatal",
                        summary=f"SQLite persistence check failed: session_in_db={found_session_in_db}, message_in_db={found_message_in_db}, rows={sqlite_rows_verified}",
                        repro_command="python tools/qa_runners/run_track.py --track 3 --force",
                        remediation_hint="Inspect mio-db session/message commit path and WAL visibility in core-rs/crates/mio-db/.",
                        file_hint="core-rs/crates/mio-db/",
                    )
                )

            # Oracle Check 3: Rust stderr zero panics
            stderr_text = srv.read_stderr()
            stderr_panic_count = stderr_text.count("panicked at")
            if stderr_panic_count > 0:
                anomalies.append(
                    Anomaly(
                        id="T03_RUST_STDERR_PANIC",
                        severity="fatal",
                        summary=f"Rust stderr logged {stderr_panic_count} panic(s) during gray-box send flow",
                        repro_command="python tools/qa_runners/run_track.py --track 3 --force",
                        remediation_hint="Inspect rust_stderr tail in full.log and eliminate unwrap panic.",
                    )
                )
    finally:
        mock_srv.shutdown()
        mock_srv.server_close()

    rep_path = out_dir / "graybox_report.json"
    report = {
        "request_bodies_checked": request_bodies_checked,
        "body_has_sentinel": body_has_sentinel,
        "body_has_model": body_has_model,
        "sqlite_rows_verified": sqlite_rows_verified,
        "found_session_in_db": found_session_in_db,
        "found_message_in_db": found_message_in_db,
        "stderr_panic_count": stderr_panic_count,
    }
    write_json_atomic(rep_path, report)
    ev_files = [str(rep_path.resolve())]
    if capture_path.is_file() and capture_path.stat().st_size > 0:
        ev_files.append(str(capture_path.resolve()))
    dur = round(time.perf_counter() - t0, 2)
    res = RunnerResult(
        track_id=3,
        track_slug="graybox_oracle",
        scope=scope,
        tier=tier,
        fast_mode=fast_mode,
        status="PASS" if not anomalies else "FAIL",
        exit_code=0 if not anomalies else 2,
        duration_s=dur,
        cases_executed=3,
        passed=3 - len(anomalies),
        failed=len(anomalies),
        repro_command="python tools/qa_runners/run_track.py --track 3 --force",
        metrics=report,
        anomalies=anomalies,
        evidence_files=ev_files,
    )
    return res, json.dumps(report, indent=2) + "\n\n=== RUST STDERR TAIL ===\n" + stderr_text[-1200:]

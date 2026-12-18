#!/usr/bin/env python3
"""Track 21: All-5 SQLite DB Migration Idempotency, Rust<->JVM Shared-Dir Ping-Pong & Hard-Kill WAL Crash Recovery."""

from __future__ import annotations

import sqlite3
import tempfile
import threading
import time
from pathlib import Path
from typing import Any

from tools.qa_runners.common import (
    Anomaly,
    ManagedServer,
    RunnerResult,
    http_json,
    kill_process_tree,
    rmtree_windows_safe,
    write_json_atomic,
)

EXPECTED_DBS = ("mio.db", "usage.db", "knowledge.db", "memory.db", "runtime.db")


def _audit_all_sqlite_dbs(data_dir: Path) -> dict[str, Any]:
    db_files = sorted(data_dir.rglob("*.db"))
    results: dict[str, Any] = {}
    fk_total = 0
    all_ok = True
    for dbp in db_files:
        rel = dbp.relative_to(data_dir).as_posix()
        try:
            conn = sqlite3.connect(f"file:{dbp}?mode=ro", uri=True, timeout=5.0)
            try:
                ic = [r[0] for r in conn.execute("PRAGMA integrity_check").fetchall()]
                qc = [r[0] for r in conn.execute("PRAGMA quick_check").fetchall()]
                fk = conn.execute("PRAGMA foreign_key_check").fetchall()
                tables = [r[0] for r in conn.execute("SELECT name FROM sqlite_master WHERE type='table'").fetchall()]
                ok = (ic == ["ok"]) and (qc == ["ok"]) and (len(fk) == 0)
                if not ok:
                    all_ok = False
                fk_total += len(fk)
                results[rel] = {
                    "size_bytes": dbp.stat().st_size,
                    "tables_count": len(tables),
                    "integrity_check": ic,
                    "quick_check": qc,
                    "fk_violations": len(fk),
                    "ok": ok,
                }
            finally:
                conn.close()
        except Exception as exc:
            all_ok = False
            results[rel] = {"ok": False, "error": str(exc)}
    return {"dbs": results, "dbs_checked": len(results), "fk_violations": fk_total, "integrity_all_ok": all_ok}


def run(
    *,
    scope: str = "full",
    tier: str = "T2",
    fast_mode: bool = False,
    out_dir: Path,
    seed: int | None = None,
) -> tuple[RunnerResult, str]:
    t0 = time.perf_counter()
    anomalies: list[Anomaly] = []
    logs: list[str] = []
    data_dir = Path(tempfile.mkdtemp(prefix="mio_qa_v3_dbmig_"))
    token = "qa-dbmig-tok"
    seeded_sid = ""
    idempotent_ok = False
    jvm_pingpong_ok = False
    crash_recovery_ok = False
    post_crash_audit: dict[str, Any] = {}

    try:
        # Phase 1: Rust cold boot + seed across all DBs (session, provider, KB, memory, usage/stats)
        with ManagedServer("rust", token=token, data_dir=data_dir) as srv:
            cs, sess = http_json(
                f"{srv.base_url}/api/v1/sessions/new",
                method="POST",
                body={"assistantId": "", "modelId": ""},
                token=token,
            )
            seeded_sid = str(sess.get("id") or "") if (cs in {200, 201} and isinstance(sess, dict)) else ""
            if seeded_sid:
                http_json(
                    f"{srv.base_url}/api/v1/sessions/{seeded_sid}/title",
                    method="PATCH",
                    body={"title": "DB_MIG_SEED_SESSION"},
                    token=token,
                )
            http_json(
                f"{srv.base_url}/api/v1/knowledge/bases/kb_mig_01",
                method="PUT",
                body={"id": "kb_mig_01", "name": "MigKB", "description": "seed"},
                token=token,
            )
            http_json(
                f"{srv.base_url}/api/v1/memory/write",
                method="POST",
                body={"scope": {"type": "GLOBAL", "id": ""}, "category": "COMPREHENSIVE", "name": "mig_seed", "content": "ok"},
                token=token,
            )
            http_json(f"{srv.base_url}/api/v1/stats/usage", token=token)
            http_json(f"{srv.base_url}/api/v1/automations", token=token)
            logs.append(f"Phase 1 Rust cold boot seeded sid={seeded_sid}")

        # Phase 2: Rust idempotent re-boot on SAME data_dir
        with ManagedServer("rust", token=token, data_dir=data_dir) as srv:
            st, body = http_json(f"{srv.base_url}/api/v1/sessions", token=token)
            ids = [str(x.get("id")) for x in (body if isinstance(body, list) else []) if isinstance(x, dict)]
            idempotent_ok = (st == 200) and (seeded_sid in ids)
            logs.append(f"Phase 2 Rust idempotent reboot: ok={idempotent_ok} sessions={len(ids)}")
            if not idempotent_ok:
                anomalies.append(
                    Anomaly(
                        id="T21_RUST_REBOOT_IDEMPOTENCY",
                        severity="fatal",
                        summary=f"Rust idempotent reboot lost seeded session {seeded_sid} (HTTP {st})",
                        repro_command="python tools/qa_runners/run_track.py --track 21 --force",
                        remediation_hint="Inspect mio-db/src/schema.rs migrations and WAL checkpoint on clean shutdown.",
                        file_hint="core-rs/crates/mio-db/src/schema.rs",
                    )
                )

        # Phase 3: Dual-core shared data_dir ping-pong (JVM reads Rust-seeded DB!)
        with ManagedServer("jvm", token=token, data_dir=data_dir, timeout_s=45.0) as jvm_srv:
            st_j, body_j = http_json(f"{jvm_srv.base_url}/api/v1/sessions", token=token)
            ids_j = [str(x.get("id")) for x in (body_j if isinstance(body_j, list) else []) if isinstance(x, dict)]
            jvm_pingpong_ok = (st_j == 200) and (seeded_sid in ids_j)
            logs.append(f"Phase 3 JVM shared-dir ping-pong: ok={jvm_pingpong_ok} status={st_j} sessions={len(ids_j)}")
            if not jvm_pingpong_ok:
                anomalies.append(
                    Anomaly(
                        id="T21_DUAL_CORE_SHARED_DB_PINGPONG",
                        severity="high",
                        summary=f"JVM failed to read Rust-seeded session {seeded_sid} from shared data_dir (HTTP {st_j})",
                        repro_command="python tools/qa_runners/run_track.py --track 21 --force",
                        remediation_hint="Verify Room v1 schema identity_hash & WAL interoperability between mio-db and core:database.",
                        file_hint="core-rs/crates/mio-db/src/schema.rs",
                    )
                )

        # Phase 4: Hard-Kill (TerminateProcess) during active concurrent writes -> WAL crash recovery!
        srv_kill = ManagedServer("rust", token=token, data_dir=data_dir)
        srv_kill.__enter__()
        stop_flag = threading.Event()
        writes_attempted = 0

        def _write_storm() -> None:
            nonlocal writes_attempted
            for i in range(40):
                if stop_flag.is_set():
                    break
                http_json(
                    f"{srv_kill.base_url}/api/v1/sessions/new",
                    method="POST",
                    body={"assistantId": "", "modelId": ""},
                    token=token,
                    timeout_s=2.0,
                )
                writes_attempted += 1

        writer = threading.Thread(target=_write_storm, daemon=True)
        writer.start()
        time.sleep(0.25)
        # Simulate sudden power loss / SIGKILL while WAL writes are in-flight
        if srv_kill.proc is not None:
            kill_process_tree(srv_kill.proc.pid)
        stop_flag.set()
        writer.join(timeout=3.0)
        if srv_kill.proc is not None:
            try:
                srv_kill.proc.wait(timeout=5)
            except Exception:
                pass
        if srv_kill._stderr_fh is not None:
            try:
                srv_kill._stderr_fh.close()
            except Exception:
                pass
        time.sleep(0.4)  # Let Windows kernel release SQLite WAL/SHM file handles

        # Phase 5: Restart Rust on crashed data_dir & verify recovery + PRAGMA integrity_check across all DBs
        with ManagedServer("rust", token=token, data_dir=data_dir) as srv_rec:
            h_st, _ = http_json(f"{srv_rec.base_url}/api/v1/health", token=token)
            s_st, s_body = http_json(f"{srv_rec.base_url}/api/v1/sessions", token=token)
            rec_ids = [str(x.get("id")) for x in (s_body if isinstance(s_body, list) else []) if isinstance(x, dict)]
            crash_recovery_ok = (h_st == 200) and (s_st == 200) and (seeded_sid in rec_ids)
            logs.append(
                f"Phase 4/5 Hard-kill WAL recovery: writes_attempted={writes_attempted} ok={crash_recovery_ok} recovered_sessions={len(rec_ids)}"
            )
            if not crash_recovery_ok:
                anomalies.append(
                    Anomaly(
                        id="T21_WAL_CRASH_RECOVERY_FAIL",
                        severity="fatal",
                        summary=f"Server failed to recover seeded session after hard-kill (health={h_st}, sessions={s_st})",
                        repro_command="python tools/qa_runners/run_track.py --track 21 --force",
                        remediation_hint="Inspect SQLite WAL synchronous/journal_mode settings and startup recovery in mio-db.",
                        file_hint="core-rs/crates/mio-db/src/lib.rs",
                    )
                )

        post_crash_audit = _audit_all_sqlite_dbs(data_dir)
        found_names = {Path(k).name for k in post_crash_audit["dbs"]}
        missing_dbs = [d for d in EXPECTED_DBS if d not in found_names]
        logs.append(f"SQLite audit: checked={post_crash_audit['dbs_checked']} found={sorted(found_names)} missing={missing_dbs}")
        if not post_crash_audit["integrity_all_ok"] or post_crash_audit["fk_violations"] > 0:
            anomalies.append(
                Anomaly(
                    id="T21_SQLITE_INTEGRITY_OR_FK_FAIL",
                    severity="fatal",
                    summary=f"SQLite PRAGMA integrity/FK check failed after ping-pong & hard-kill (fk_violations={post_crash_audit['fk_violations']})",
                    repro_command="python tools/qa_runners/run_track.py --track 21 --force",
                    remediation_hint="Inspect db_migration_report.json for corrupted table or dangling foreign key.",
                    file_hint="core-rs/crates/mio-db/src/schema.rs",
                )
            )
    finally:
        rmtree_windows_safe(data_dir)

    report = {
        "seeded_session_id": seeded_sid,
        "idempotent_reboot_ok": idempotent_ok,
        "jvm_pingpong_ok": jvm_pingpong_ok,
        "crash_recovery_ok": crash_recovery_ok,
        "sqlite_audit": post_crash_audit,
        "expected_dbs": list(EXPECTED_DBS),
    }
    rep_path = out_dir / "db_migration_report.json"
    write_json_atomic(rep_path, report)

    dur = round(time.perf_counter() - t0, 2)
    checks_total = 4 + int(post_crash_audit.get("dbs_checked") or 0)
    status = "PASS" if not anomalies else "FAIL"
    res = RunnerResult(
        track_id=21,
        track_slug="db_migration_integrity",
        scope=scope,
        tier=tier,
        fast_mode=fast_mode,
        status=status,
        exit_code=0 if not anomalies else 2,
        duration_s=dur,
        cases_executed=max(1, checks_total),
        passed=max(0, checks_total - len(anomalies)),
        failed=len(anomalies),
        repro_command="python tools/qa_runners/run_track.py --track 21 --force",
        metrics={
            "dbs_checked": int(post_crash_audit.get("dbs_checked") or 0),
            "integrity_all_ok": bool(post_crash_audit.get("integrity_all_ok")),
            "fk_violations": int(post_crash_audit.get("fk_violations") or 0),
            "idempotent_reboot_ok": idempotent_ok,
            "jvm_pingpong_ok": jvm_pingpong_ok,
            "crash_recovery_ok": crash_recovery_ok,
        },
        anomalies=anomalies,
        evidence_files=[str(rep_path.resolve())],
    )
    return res, "\n".join(logs) + "\n"

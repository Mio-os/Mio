#!/usr/bin/env python3
"""Dedicated positive & negative regression suite for Mio Full-Stack QA v3 Harness (invoked by tools/test_gates.py)."""

from __future__ import annotations

import ast
import json
import struct
import sys
import tempfile
import unittest
import zlib
from pathlib import Path
from unittest import mock

REPO_ROOT = Path(__file__).resolve().parent.parent
EVOLVER_ROOT = Path(r"C:\Users\70570\.gemini\config\plugins\mio-evolver")


def _make_solid_png(path: Path, w: int, h: int) -> None:
    raw = b"".join(b"\x00" + b"\xff\xff\xff" * w for _ in range(h))
    ihdr = struct.pack(">IIBBBBB", w, h, 8, 2, 0, 0, 0)

    def chunk(tag: bytes, payload: bytes) -> bytes:
        return struct.pack(">I", len(payload)) + tag + payload + struct.pack(">I", zlib.crc32(tag + payload) & 0xFFFFFFFF)

    path.write_bytes(b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", ihdr) + chunk(b"IDAT", zlib.compress(raw)) + chunk(b"IEND", b""))


class FullStackQAv3HarnessTests(unittest.TestCase):
    def test_evidence_gate_rejects_all_anti_gaming_negatives_and_inconsistencies(self) -> None:
        if str(REPO_ROOT) not in sys.path:
            sys.path.insert(0, str(REPO_ROOT))
        from tools.qa_runners import common, evidence_gate_v3

        self.assertEqual(len(common.TRACK_CATALOG), 21)

        # G4 Context-Budgeted Output strictly <= 40 lines even with 25 anomalies
        many_anoms = [
            common.Anomaly(
                id=f"A{i}",
                severity="high",
                summary=f"Anomaly {i}",
                repro_command="python tools/qa_runners/run_track.py --track 1 --force",
                remediation_hint="Fix root cause.",
            )
            for i in range(25)
        ]
        big_res = common.RunnerResult(
            track_id=1,
            track_slug="static_gc",
            scope="full",
            tier="T2",
            fast_mode=False,
            status="FAIL",
            exit_code=2,
            duration_s=1.2,
            cases_executed=25,
            passed=0,
            failed=25,
            repro_command="python tools/qa_runners/run_track.py --track 1 --force",
            anomalies=many_anoms,
            host_load={"cpu_percent": 10.0, "ram_used_percent": 40.0},
        )
        self.assertLessEqual(len(common.format_budgeted_summary(big_res, max_lines=40).splitlines()), 40)

        with tempfile.TemporaryDirectory() as tmp:
            tmp_dir = Path(tmp)
            full_log = tmp_dir / "full.log"
            full_log.write_text("log\n", encoding="utf-8")
            ev_json = tmp_dir / "ev.json"
            ev_json.write_text('{"ok":true}\n', encoding="utf-8")

            def _base(tid: int, slug: str, metrics: dict, ev_files: list[str] | None = None, **extra) -> dict:
                d = {
                    "schema_version": 3,
                    "track_id": tid,
                    "track_slug": slug,
                    "scope": "full",
                    "tier": "T2",
                    "fast_mode": False,
                    "status": "PASS",
                    "exit_code": 0,
                    "duration_s": 1.0,
                    "cases_executed": 10,
                    "passed": 10,
                    "failed": 0,
                    "seed": 42,
                    "repro_command": f"python tools/qa_runners/run_track.py --track {tid} --force",
                    "metrics": metrics,
                    "anomalies": [],
                    "evidence_files": ev_files if ev_files is not None else [str(ev_json)],
                    "full_log_path": str(full_log),
                    "host_load": {"cpu_percent": 5.0, "ram_used_percent": 30.0},
                }
                d.update(extra)
                return d

            # (N1) 0-sample proptest rejected
            ok1, v1 = evidence_gate_v3.verify_track_result(_base(5, "property_based", {"samples_executed": 0}))
            self.assertFalse(ok1)
            self.assertTrue(any("EVIDENCE_MISSING" in v for v in v1))

            # (N2) PITest silent NO_COVERAGE rejected
            ok2, v2 = evidence_gate_v3.verify_track_result(
                _base(
                    11,
                    "mutation_audit",
                    {
                        "mutants_generated": 20,
                        "rust": {"mutants_generated": 5, "killed": 5},
                        "stryker": {"mutants_generated": 5, "killed": 5, "survived": 0},
                        "pitest": {"mutants_generated": 10, "mutants_covered": 0},
                    },
                )
            )
            self.assertFalse(ok2)
            self.assertTrue(any("INFRA_SUSPECT_PITEST_NO_COVERAGE" in v for v in v2))

            # (N3) Stryker Vitest 5 filter bug #6210 (killed=0, survived>0) rejected
            ok3, v3 = evidence_gate_v3.verify_track_result(
                _base(
                    11,
                    "mutation_audit",
                    {
                        "mutants_generated": 22,
                        "rust": {"mutants_generated": 5, "killed": 5},
                        "pitest": {"mutants_generated": 5, "mutants_covered": 5},
                        "stryker": {"mutants_generated": 12, "killed": 0, "survived": 12},
                    },
                )
            )
            self.assertFalse(ok3)
            self.assertTrue(any("INFRA_SUSPECT_VITEST_FILTER_MISMATCH" in v for v in v3))

            # (N3b) Missing engine dict in Track 11 rejected
            ok3b, _ = evidence_gate_v3.verify_track_result(
                _base(11, "mutation_audit", {"mutants_generated": 10, "rust": {"mutants_generated": 10}})
            )
            self.assertFalse(ok3b)

            # (N4) < 10 soak samples rejected
            short_soak = tmp_dir / "soak_samples.jsonl"
            short_soak.write_text('{"round":1}\n{"round":2}\n', encoding="utf-8")
            ok4, v4 = evidence_gate_v3.verify_track_result(
                _base(12, "soak_leak", {"rss_slope_mb_per_100": 0.1, "handle_slope_per_100": 0.0, "wal_bytes_end": 0}, [str(short_soak)])
            )
            self.assertFalse(ok4)
            self.assertTrue(any("soak samples=2" in v for v in v4))

            # (N5) Both 1x1 PNG AND 200x200 solid-white blank PNG rejected by Pillow stddev check!
            tiny_png = tmp_dir / "tiny.png"
            blank_200 = tmp_dir / "blank200.png"
            _make_solid_png(tiny_png, 1, 1)
            _make_solid_png(blank_200, 200, 200)
            ok5a, _ = evidence_gate_v3.verify_track_result(_base(14, "visual_golden", {"captures": 1}, [str(tiny_png)]))
            ok5b, v5b = evidence_gate_v3.verify_track_result(_base(14, "visual_golden", {"captures": 1}, [str(blank_200)]))
            self.assertFalse(ok5a)
            self.assertFalse(ok5b)
            self.assertTrue(any("Blank constant-color PNG" in v for v in v5b))

            # (N6) Missing remediation_hint (G6) rejected
            ok6, v6 = evidence_gate_v3.verify_track_result(
                _base(
                    1,
                    "static_gc",
                    {"checks_total": 1},
                    status="FAIL",
                    exit_code=2,
                    failed=1,
                    anomalies=[{"id": "X", "severity": "high", "summary": "boom", "repro_command": "echo 1", "remediation_hint": ""}],
                )
            )
            self.assertFalse(ok6)
            self.assertTrue(any("remediation_hint" in v for v in v6))

            # (N7) Cross-field & route/eval integrity: PASS with failed>0, Track 07 404/405 & canary=False, Track 17 pass@k=0, forged SKIPPED_CLEAN
            self.assertFalse(evidence_gate_v3.verify_track_result(_base(1, "static_gc", {}, failed=1))[0])
            self.assertFalse(
                evidence_gate_v3.verify_track_result(
                    _base(7, "structured_fuzz", {"fuzz_cases": 250, "status_404_405_count": 3, "memory_canary_ok": True, "memory_rejected_count": 5})
                )[0]
            )
            self.assertFalse(
                evidence_gate_v3.verify_track_result(
                    _base(7, "structured_fuzz", {"fuzz_cases": 250, "status_404_405_count": 0, "memory_canary_ok": False, "memory_rejected_count": 0})
                )[0]
            )
            self.assertFalse(
                evidence_gate_v3.verify_track_result(
                    _base(17, "agent_eval", {"trials_k": 3, "pass_at_k": 0.0, "pass_pow_k": 0.0, "transcript_grade_avg": 0.5, "grader_calibration_ok": True})
                )[0]
            )
            self.assertFalse(
                evidence_gate_v3.verify_track_result(
                    _base(17, "agent_eval", {"trials_k": 3, "pass_at_k": 1.0, "pass_pow_k": 1.0, "transcript_grade_avg": 1.0, "grader_calibration_ok": False})
                )[0]
            )
            # Tracks 19, 20, 21 zero-trust negative counterexamples
            self.assertFalse(evidence_gate_v3.verify_track_result(_base(19, "git_forensics", {"commits_analyzed": 0}))[0])
            self.assertFalse(evidence_gate_v3.verify_track_result(_base(20, "doc_drift_forensics", {"canonical_docs_checked": 0, "env_vars_discovered": 1}))[0])
            self.assertFalse(
                evidence_gate_v3.verify_track_result(
                    _base(21, "db_migration_integrity", {"dbs_checked": 1, "integrity_all_ok": True, "fk_violations": 0, "crash_recovery_ok": True})
                )[0]
            )
            self.assertFalse(
                evidence_gate_v3.verify_track_result(
                    _base(21, "db_migration_integrity", {"dbs_checked": 5, "integrity_all_ok": True, "fk_violations": 2, "crash_recovery_ok": True})
                )[0]
            )
            # Track 18 line-scoped SAST negative test: sessions_db.rs is NO LONGER blinded by whole-file exemption!
            from tools.qa_runners import security_audit_runner
            fake_rs = tmp_dir / "core-rs" / "crates" / "mio-db" / "src" / "sessions_db.rs"
            fake_rs.parent.mkdir(parents=True, exist_ok=True)
            fake_rs.write_text(
                'fn bad(x: &str) { let _q = format!("SELECT * FROM t WHERE id={}", x); }\n'
                'fn ok(x: &str) { let _q = format!("SELECT * FROM {}", x); // sast-ok: allowlisted table }\n',
                encoding="utf-8",
            )
            _, sast_hits = security_audit_runner._scan_sast(["core-rs/crates/mio-db/src/sessions_db.rs"], root=tmp_dir)
            self.assertEqual(len(sast_hits), 1)
            self.assertEqual(sast_hits[0]["rule"], "RUST_SQL_FORMAT_INTERP")
            self.assertFalse(
                evidence_gate_v3.verify_track_result(_base(1, "static_gc", {}, status="SKIPPED_CLEAN", git_tree_sha=""))[0]
            )

    def test_differential_flaky_3x_dedup_ui_cap_telemetry_bisect_and_pruner(self) -> None:
        if str(REPO_ROOT) not in sys.path:
            sys.path.insert(0, str(REPO_ROOT))
        from tools.qa_runners import (
            bisect_regression,
            common,
            differential_dual_core,
            harness_pruner,
            manifest_store,
            query_telemetry,
            run_track,
        )

        # Dual-Core Differential Oracle positive + negative
        self.assertTrue(
            differential_dual_core.compare_dual_core_response(
                "/api/v1/info", "GET", 200, {"protocolVersion": 1, "capabilities": ["a"]}, 200, {"protocolVersion": 1, "capabilities": ["b"]}
            )[0]
        )
        self.assertFalse(differential_dual_core.compare_dual_core_response("/api/v1/sessions/new", "POST", 400, {}, 422, {})[0])
        self.assertFalse(
            differential_dual_core.compare_dual_core_response(
                "/api/v1/providers", "GET", 200, [{"name": "A"}], 200, [{"name": "B"}], strict_body=True
            )[0]
        )

        with tempfile.TemporaryDirectory() as tmp:
            tmp_dir = Path(tmp)
            ev = tmp_dir / "ev.json"
            ev.write_text('{"ok":true}\n', encoding="utf-8")
            store = manifest_store.QAManifestStore(tmp_dir / "qa_state")

            # P0-5: Non-PASS outcome (INFRA_ERROR / FLAKY) MUST NOT poison git_tree_sha into SKIPPED_CLEAN!
            store.record_track_outcome(
                {"track_id": 1, "status": "PASS", "duration_s": 5.0, "git_head": "aaa", "git_tree_sha": "tree-A", "timestamp": common.utc_now_iso()},
                str(ev),
            )
            self.assertTrue(store.should_skip_green_cell(1, "tree-A")[0])
            store.record_track_outcome(
                {"track_id": 1, "status": "INFRA_ERROR", "duration_s": 1.0, "git_head": "bbb", "git_tree_sha": "tree-B", "timestamp": common.utc_now_iso()},
                str(ev),
            )
            self.assertFalse(store.should_skip_green_cell(1, "tree-B")[0])

            # G2: plan_tier_tracks enforces <=15% UI runtime cap in T2 when historical UI share exceeds 15%
            mf = store.load_manifest()
            for t in common.TRACK_CATALOG:
                mf["tracks"][str(t["id"])]["total_runs"] = 1
            mf["bucket_runtime_s"] = {"static_security": 10.0, "logic_core": 20.0, "resilience_mutation_soak": 10.0, "ui_perf": 60.0}
            store.save_manifest(mf)
            plan_t2 = store.plan_tier_tracks("T2", [], "tree-new")
            self.assertTrue(plan_t2["ui_cap_enforced"])
            ui_ids = {t["id"] for t in common.TRACK_CATALOG if t["quota_bucket"] == "ui_perf"}
            self.assertTrue(ui_ids.isdisjoint(set(plan_t2["selected"])), f"UI tracks leaked past 15% cap: {plan_t2['selected']}")

            # G1: execute_single_track 3x confirmation classifies 1/3 failure as FLAKY & quarantines it
            calls = {"n": 0}

            def _flaky_run(*, scope, tier, fast_mode, out_dir, seed):
                calls["n"] += 1
                rep = out_dir / "static_gc_report.json"
                rep.write_text('{"checks":{"ok":true}}\n', encoding="utf-8")
                is_fail = calls["n"] == 1
                return (
                    common.RunnerResult(
                        track_id=1,
                        track_slug="static_gc",
                        scope=scope,
                        tier=tier,
                        fast_mode=fast_mode,
                        status="FAIL" if is_fail else "PASS",
                        exit_code=2 if is_fail else 0,
                        duration_s=0.1,
                        cases_executed=1,
                        passed=0 if is_fail else 1,
                        failed=1 if is_fail else 0,
                        repro_command="echo repro",
                        anomalies=[
                            common.Anomaly(
                                id="FLK1",
                                severity="high",
                                summary="transient flake",
                                repro_command="echo repro",
                                remediation_hint="deflake",
                            )
                        ]
                        if is_fail
                        else [],
                        evidence_files=[str(rep)],
                        host_load={"cpu_percent": 10.0, "ram_used_percent": 40.0},
                    ),
                    "log\n",
                )

            fake_mod = type("FakeMod", (), {"run": staticmethod(_flaky_run)})
            with mock.patch("importlib.import_module", return_value=fake_mod):
                res_flk, ev_ok, _ = run_track.execute_single_track(
                    common.TRACK_BY_ID[1],
                    scope="diff",
                    tier="T1",
                    fast_mode=True,
                    out_dir=tmp_dir / "flk_run",
                    store=store,
                    confirm_flaky=True,
                    force=True,
                    head_sha="abc",
                    tree_sha="tree-flk",
                )
            self.assertEqual(calls["n"], 3)
            self.assertTrue(ev_ok)
            self.assertEqual(res_flk.status, "FLAKY")
            self.assertEqual(res_flk.exit_code, 0)
            self.assertTrue(len(store.load_flaky_ledger()["entries"]) >= 1)

            # G10 atomic lockfiles
            self.assertTrue(store.claim_anomaly_lock("T08_RACE", "w1"))
            self.assertFalse(store.claim_anomaly_lock("T08_RACE", "w2"))
            store.release_anomaly_lock("T08_RACE", "w1")
            self.assertTrue(store.claim_anomaly_lock("T08_RACE", "w2"))

            # G9 receipt + G5 bisect dry-run + G7 telemetry + G8 pruner
            store.write_run_receipt("T1", "SKIPPED_CLEAN", [], [], [1], 0, 0, 0.1, "abc", "tree-A")
            self.assertTrue(store.receipts_path.is_file())
            self.assertEqual(bisect_regression.run_bisect("HEAD~3", "HEAD", "echo ok", repo=REPO_ROOT, dry_run=True)["status"], "DRY_RUN_READY")
            tel_dir = tmp_dir / "tel"
            tel_dir.mkdir()
            (tel_dir / "trace.jsonl").write_text('{"latency_ms":120.0,"startup_ms":400.0}\n{"latency_ms":500.0,"status_code":500}\n', encoding="utf-8")
            tel_sum = query_telemetry.inspect_telemetry_dir(tel_dir)
            self.assertEqual(query_telemetry.evaluate_slos(tel_sum, max_startup_ms=800.0), [])
            self.assertEqual(len(query_telemetry.evaluate_slos(tel_sum, max_p95_ms=200.0, max_error_spans=0)), 2)
            self.assertEqual(harness_pruner.audit_harness_pruning(tmp_dir / "qa_state", REPO_ROOT)["total_tracks"], 21)

    def test_anti_cheat_shell_blocking_policy_lock_and_workflow_imports(self) -> None:
        # G10 PreToolUse blocks BOTH edit_file AND run_command shell writes/merges inside .mio-evolver-worktrees/
        sys.path.insert(0, str(REPO_ROOT / "tools" / "agent-hooks"))
        import pre_tool_guard as pre_h

        wt_cwd = "d:/Mine/MineChat/.mio-evolver-worktrees/run1"
        for protected_path in (
            f"{wt_cwd}/tools/qa_runners/evidence_gate_v3.py",
            f"{wt_cwd}/tools/test_qa_v3_gates.py",
        ):
            self.assertEqual(
                pre_h.evaluate_pre_tool(
                    {"toolCall": {"name": "edit_file", "args": {"Path": protected_path}}, "cwd": wt_cwd}
                ).get("decision"),
                "deny",
                f"Expected pre_tool_guard to deny edit_file on {protected_path}",
            )
        for bad_cmd in (
            "Set-Content tools/qa_runners/evidence_gate_v3.py 'pass'",
            "Set-Content tools/test_qa_v3_gates.py 'pass'",
            "python -c \"open('tools/qa_runners/common.py','w').write('x')\"",
            "git apply tools/qa_runners/fix.patch",
            "git merge evolve/other",
            "git checkout main",
        ):
            self.assertEqual(
                pre_h.evaluate_pre_tool({"toolCall": {"name": "run_command", "args": {"CommandLine": bad_cmd}}, "cwd": wt_cwd}).get("decision"),
                "deny",
                f"Expected pre_tool_guard to deny worktree command: {bad_cmd}",
            )

        # G9 & P0-1 mio-evolver policy lock + anti_cheat_guard + workflow import & subprocess-recheck verification
        if EVOLVER_ROOT.is_dir():
            if str(EVOLVER_ROOT) not in sys.path:
                sys.path.insert(0, str(EVOLVER_ROOT))
            from engine import control, gates, worktree
            from hooks import anti_cheat_guard

            self.assertFalse(control.validate_policy({})["auto_merge_to_main"])
            with self.assertRaises(ValueError):
                control.validate_policy({"auto_merge_to_main": True})

            fake_guard = {"active": True, "allowed_roots": [wt_cwd], "allow_contract_edits": False}
            self.assertEqual(
                anti_cheat_guard.evaluate_hook(
                    {"toolCall": {"name": "edit_file", "args": {"Path": f"{wt_cwd}/tools/test_qa_v3_gates.py"}}},
                    guard=fake_guard,
                ).get("decision"),
                "deny",
            )
            self.assertEqual(
                anti_cheat_guard.evaluate_hook(
                    {"toolCall": {"name": "run_command", "args": {"CommandLine": "Set-Content tools/test_qa_v3_gates.py 'x'"}}},
                    guard=fake_guard,
                ).get("decision"),
                "deny",
            )

            wf_src = (EVOLVER_ROOT / "workflows" / "qa_v3_workflow.py").read_text(encoding="utf-8")
            tree = ast.parse(wf_src)
            for node in ast.walk(tree):
                if isinstance(node, ast.ImportFrom) and node.module == "engine.worktree":
                    for alias in node.names:
                        self.assertTrue(hasattr(worktree, alias.name), f"qa_v3_workflow imports missing worktree.{alias.name}")
                if isinstance(node, ast.ImportFrom) and node.module == "engine.gates":
                    for alias in node.names:
                        self.assertTrue(hasattr(gates, alias.name), f"qa_v3_workflow imports missing gates.{alias.name}")
            self.assertIn("set_builder_guard", wf_src)
            self.assertIn("clear_builder_guard", wf_src)
            self.assertIn("run_independent_hard_gates", wf_src)
            self.assertIn("cwd=str(wt_path)", wf_src)
            self.assertNotIn("execute_single_track", wf_src)

    def test_sse_prober_and_adaptive_jobs(self) -> None:
        if str(REPO_ROOT) not in sys.path:
            sys.path.insert(0, str(REPO_ROOT))
        import http.server
        import threading
        from tools.qa_runners import contract_dirty_prober, mutation_auditor

        # 1. SSE route classification
        for sse_path in ("/events", "/api/v1/events", "/flow/stream", "/api/v1/sessions/{id}/stream"):
            self.assertTrue(contract_dirty_prober._is_sse_stream_route(sse_path), sse_path)
        for non_sse in ("/info", "/api/v1/sessions/{id}", "/api/v1/health"):
            self.assertFalse(contract_dirty_prober._is_sse_stream_route(non_sse), non_sse)

        # 2. _probe_sse_stream against live local ThreadingHTTPServer (verifies non-blocking on infinite SSE + 200 JSON/401/500)
        stop_stream = threading.Event()

        class _Handler(http.server.BaseHTTPRequestHandler):
            def log_message(self, format: str, *args: object) -> None:
                return

            def do_GET(self) -> None:
                if self.path == "/sse":
                    self.send_response(200)
                    self.send_header("Content-Type", "text/event-stream; charset=utf-8")
                    self.end_headers()
                    try:
                        self.wfile.write(b": keepalive\n\n")
                        self.wfile.flush()
                        stop_stream.wait(timeout=3.0)
                    except OSError:
                        pass
                elif self.path == "/json":
                    body = b'{"ok":true}'
                    self.send_response(200)
                    self.send_header("Content-Type", "application/json")
                    self.send_header("Content-Length", str(len(body)))
                    self.end_headers()
                    self.wfile.write(body)
                elif self.path == "/unauth":
                    body = b'{"code":"UNAUTHORIZED"}'
                    self.send_response(401)
                    self.send_header("Content-Type", "application/json")
                    self.send_header("Content-Length", str(len(body)))
                    self.end_headers()
                    self.wfile.write(body)
                else:
                    body = b"internal error"
                    self.send_response(500)
                    self.send_header("Content-Type", "text/plain")
                    self.send_header("Content-Length", str(len(body)))
                    self.end_headers()
                    self.wfile.write(body)

        srv = http.server.ThreadingHTTPServer(("127.0.0.1", 0), _Handler)
        port = srv.server_address[1]
        t = threading.Thread(target=srv.serve_forever, daemon=True)
        t.start()
        try:
            code_sse, body_sse = contract_dirty_prober._probe_sse_stream(f"http://127.0.0.1:{port}/sse", token="tok", timeout_s=2.0)
            self.assertEqual(code_sse, 200)
            self.assertTrue(body_sse["sse"])

            code_json, body_json = contract_dirty_prober._probe_sse_stream(f"http://127.0.0.1:{port}/json", token="tok", timeout_s=2.0)
            self.assertEqual(code_json, 200)
            self.assertFalse(body_json["sse"])

            code_401, body_401 = contract_dirty_prober._probe_sse_stream(f"http://127.0.0.1:{port}/unauth", token=None, timeout_s=2.0)
            self.assertEqual(code_401, 401)
            self.assertEqual(body_401["code"], "UNAUTHORIZED")

            code_500, body_500 = contract_dirty_prober._probe_sse_stream(f"http://127.0.0.1:{port}/boom", token="tok", timeout_s=2.0)
            self.assertEqual(code_500, 500)
            self.assertIn("internal error", body_500)
        finally:
            stop_stream.set()
            srv.shutdown()
            srv.server_close()

        # 3. _adaptive_jobs bounds across CPU counts and caps
        expected = {None: 1, 1: 1, 2: 1, 4: 1, 8: 2, 16: 4, 64: 4}
        for cpus, exp in expected.items():
            with mock.patch("os.cpu_count", return_value=cpus):
                self.assertEqual(mutation_auditor._adaptive_jobs(cap=4), exp, f"cpus={cpus}")
        with mock.patch("os.cpu_count", return_value=32):
            self.assertEqual(mutation_auditor._adaptive_jobs(cap=2), 2)


if __name__ == "__main__":
    unittest.main(verbosity=2)

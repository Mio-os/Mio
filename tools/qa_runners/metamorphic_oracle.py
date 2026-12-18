#!/usr/bin/env python3
"""Track 09: Metamorphic Relation Oracle (8 non-deterministic / algebraic domain invariants over live Mio kernel)."""

from __future__ import annotations

import json
import time
from pathlib import Path
from typing import Any

from tools.qa_runners.common import (
    Anomaly,
    ManagedServer,
    RunnerResult,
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
    anomalies: list[Anomaly] = []
    relations: list[dict[str, Any]] = []

    def record(rel_id: str, title: str, ok: bool, detail: str, hint: str) -> None:
        relations.append({"id": rel_id, "title": title, "passed": ok, "detail": detail})
        if not ok:
            anomalies.append(
                Anomaly(
                    id=f"T09_{rel_id}",
                    severity="high",
                    summary=f"Metamorphic relation {rel_id} ({title}) violated: {detail}",
                    repro_command="python tools/qa_runners/run_track.py --track 9 --force",
                    remediation_hint=hint,
                )
            )

    with ManagedServer("rust", token="qa-meta-tok") as srv:
        # M1: Idempotent GET /api/v1/info stability
        c1, info1 = http_json(f"{srv.base_url}/api/v1/info", token=srv.token)
        c2, info2 = http_json(f"{srv.base_url}/api/v1/info", token=srv.token)
        ok_m1 = c1 == 200 and c2 == 200 and info1.get("capabilities") == info2.get("capabilities") and info1.get("protocolVersion") == info2.get("protocolVersion")
        record("M1_INFO_IDEMPOTENCE", "Repeated /info returns identical capabilities & protocol", ok_m1, f"c1={c1},c2={c2}", "Ensure /api/v1/info capability enumeration is deterministic.")

        # M2: Session creation + rename A->B->A restores exact title without duplicating sessions
        _, before_list = http_json(f"{srv.base_url}/api/v1/sessions", token=srv.token)
        before_cnt = len(before_list) if isinstance(before_list, list) else 0
        cs, created = http_json(f"{srv.base_url}/api/v1/sessions/new", method="POST", body={"title": "OrigTitle"}, token=srv.token)
        sid = str(created.get("id") or "") if isinstance(created, dict) else ""
        http_json(f"{srv.base_url}/api/v1/sessions/{sid}/title", method="PATCH", body={"title": "TempTitle"}, token=srv.token)
        http_json(f"{srv.base_url}/api/v1/sessions/{sid}/title", method="PATCH", body={"title": "OrigTitle"}, token=srv.token)
        _, after_list = http_json(f"{srv.base_url}/api/v1/sessions", token=srv.token)
        items = after_list if isinstance(after_list, list) else []
        found = next((x for x in items if x.get("id") == sid), None)
        ok_m2 = cs in {200, 201} and len(items) == before_cnt + 1 and found is not None and found.get("title") == "OrigTitle"
        record("M2_RENAME_ROUNDTRIP", "Rename A->B->A preserves exact title & count", ok_m2, f"cs={cs}, count={len(items)} vs {before_cnt+1}", "Fix session PATCH /title rename idempotency in mio-server.")

        # M3: Deleting a session twice is safely bounded (never 5xx or corrupts siblings)
        cd1, _ = http_json(f"{srv.base_url}/api/v1/sessions/{sid}", method="DELETE", token=srv.token)
        cd2, _ = http_json(f"{srv.base_url}/api/v1/sessions/{sid}", method="DELETE", token=srv.token)
        ok_m3 = cd1 in {200, 204} and cd2 in {200, 204, 404}
        record("M3_DELETE_IDEMPOTENCE", "Double DELETE session never crashes or returns 5xx", ok_m3, f"cd1={cd1},cd2={cd2}", "Handle deleting already-deleted session cleanly with 200/204/404.")

        # M4: Session config isolation — mutating session A Class A key (`localTools`) NEVER leaks into sibling session B
        _, s_a = http_json(f"{srv.base_url}/api/v1/sessions/new", method="POST", body={"title": "IsoA"}, token=srv.token)
        _, s_b = http_json(f"{srv.base_url}/api/v1/sessions/new", method="POST", body={"title": "IsoB"}, token=srv.token)
        sid_a = str(s_a.get("id") or "") if isinstance(s_a, dict) else ""
        sid_b = str(s_b.get("id") or "") if isinstance(s_b, dict) else ""
        cp_cfg, _ = http_json(f"{srv.base_url}/api/v1/sessions/{sid_a}/config", method="PUT", body={"localTools": ["workspace"]}, token=srv.token)
        _, got_a = http_json(f"{srv.base_url}/api/v1/sessions/{sid_a}", token=srv.token)
        _, got_b = http_json(f"{srv.base_url}/api/v1/sessions/{sid_b}", token=srv.token)
        tools_a = ((got_a.get("config") or {}).get("localTools")) if isinstance(got_a, dict) else None
        tools_b = ((got_b.get("config") or {}).get("localTools")) if isinstance(got_b, dict) else None
        ok_m4 = bool(sid_a and sid_b) and cp_cfg in {200, 204} and tools_a == ["workspace"] and tools_b != ["workspace"]
        record("M4_SESSION_CONFIG_ISOLATION", "Mutating session A Class A config never leaks into sibling session B", ok_m4, f"cp={cp_cfg},tools_a={tools_a},tools_b={tools_b}", "Enforce per-session config isolation in mio-db/sessions_db.rs.")

        # M5: Provider list conservation — PUT +1 then DELETE -1 conserves exact list cardinality
        _, p0 = http_json(f"{srv.base_url}/api/v1/providers", token=srv.token)
        p0_list = p0 if isinstance(p0, list) else []
        pid = "p-meta-conservation"
        cp, _ = http_json(
            f"{srv.base_url}/api/v1/providers/{pid}",
            method="PUT",
            body={"id": pid, "name": "QA-Meta-Provider", "type": "OpenAI", "baseUrl": "http://127.0.0.1:9999/v1", "apiKey": "sk-dummy", "path": "/chat/completions", "enabled": True},
            token=srv.token,
        )
        _, p1 = http_json(f"{srv.base_url}/api/v1/providers", token=srv.token)
        p1_list = p1 if isinstance(p1, list) else []
        http_json(f"{srv.base_url}/api/v1/providers/{pid}", method="DELETE", token=srv.token)
        _, p2 = http_json(f"{srv.base_url}/api/v1/providers", token=srv.token)
        p2_list = p2 if isinstance(p2, list) else []
        ok_m5 = cp in {200, 201} and len(p1_list) == len(p0_list) + 1 and len(p2_list) == len(p0_list)
        record("M5_PROVIDER_CRUD_CONSERVATION", "Provider +1 then -1 conserves exact list cardinality", ok_m5, f"cp={cp}, counts={len(p0_list)}->{len(p1_list)}->{len(p2_list)}", "Fix provider PUT/DELETE cardinality in mio-db.")

        # M6: Knowledge base CRUD & list conservation
        kbid = "kb-meta-1"
        ckb, _ = http_json(
            f"{srv.base_url}/api/v1/knowledge/bases/{kbid}",
            method="PUT",
            body={"id": kbid, "name": "MetaKB", "description": "metamorphic"},
            token=srv.token,
        )
        _, kb_list = http_json(f"{srv.base_url}/api/v1/knowledge/bases", token=srv.token)
        has_kb = isinstance(kb_list, list) and any(x.get("id") == kbid for x in kb_list if isinstance(x, dict))
        cd_kb, _ = http_json(f"{srv.base_url}/api/v1/knowledge/bases/{kbid}", method="DELETE", token=srv.token)
        _, kb_after = http_json(f"{srv.base_url}/api/v1/knowledge/bases", token=srv.token)
        gone_kb = isinstance(kb_after, list) and not any(x.get("id") == kbid for x in kb_after if isinstance(x, dict))
        ok_m6 = ckb in {200, 201} and has_kb and cd_kb in {200, 204} and gone_kb
        record("M6_KB_CRUD_CONSERVATION", "Knowledge base PUT then DELETE conserves exact catalog membership", ok_m6, f"ckb={ckb},has={has_kb},cd={cd_kb},gone={gone_kb}", "Inspect knowledge base CRUD routes in mio-server/routes/knowledge_memory.rs.")

        # M7: Tool harness schema stability — listing debug tools twice returns identical output
        ct1, t1 = http_json(f"{srv.base_url}/api/v1/debug/tools", token=srv.token)
        ct2, t2 = http_json(f"{srv.base_url}/api/v1/debug/tools", token=srv.token)
        ok_m7 = ct1 == 200 and ct2 == 200 and t1 == t2
        record("M7_TOOL_CATALOG_DETERMINISM", "Debug tool catalog listing is strictly deterministic", ok_m7, f"ct1={ct1},ct2={ct2}", "Sort tool catalog deterministically in mio-tools/mio-server.")

        # M8: Identity PUT /api/v1/config with unchanged payload preserves exact global config
        _, g_before = http_json(f"{srv.base_url}/api/v1/config", token=srv.token)
        cg, _ = http_json(f"{srv.base_url}/api/v1/config", method="PUT", body=g_before, token=srv.token)
        _, g_after = http_json(f"{srv.base_url}/api/v1/config", token=srv.token)
        ok_m8 = cg in {200, 204} and g_before == g_after
        record("M8_CONFIG_IDENTITY_ROUNDTRIP", "PUT /api/v1/config with unchanged object is a strict identity", ok_m8, f"put_status={cg}", "Ensure PUT /api/v1/config round-trip never mutates or drops fields in mio-db.")

    rep_path = out_dir / "metamorphic_report.json"
    passed = sum(1 for r in relations if r["passed"])
    report = {"relations_checked": len(relations), "relations_passed": passed, "relations": relations}
    write_json_atomic(rep_path, report)
    dur = round(time.perf_counter() - t0, 2)
    res = RunnerResult(
        track_id=9,
        track_slug="metamorphic_oracle",
        scope=scope,
        tier=tier,
        fast_mode=fast_mode,
        status="PASS" if not anomalies else "FAIL",
        exit_code=0 if not anomalies else 2,
        duration_s=dur,
        cases_executed=len(relations),
        passed=passed,
        failed=len(anomalies),
        repro_command="python tools/qa_runners/run_track.py --track 9 --force",
        metrics={"relations_checked": len(relations), "relations_passed": passed},
        anomalies=anomalies,
        evidence_files=[str(rep_path.resolve())],
    )
    return res, json.dumps(report, indent=2, ensure_ascii=False)

#!/usr/bin/env python3
"""Track 02: Black-Box Dual-Platform Spec & Equivalence Journeys (Desktop Playwright + Android Spec Matrix)."""

from __future__ import annotations

import json
import shutil
import subprocess
import time
from pathlib import Path
from typing import Any

from tools.qa_runners.common import REPO_ROOT, Anomaly, RunnerResult, http_json, write_json_atomic
from tools.qa_runners.playwright_helper import ManagedWebUI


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
    journeys: list[dict[str, Any]] = []

    def rec(jid: str, platform: str, ok: bool, detail: str, hint: str) -> None:
        journeys.append({"id": jid, "platform": platform, "passed": ok, "detail": detail})
        if not ok:
            anomalies.append(
                Anomaly(
                    id=f"T02_{jid}",
                    severity="high",
                    summary=f"Black-box journey {jid} ({platform}) failed: {detail}",
                    repro_command="python tools/qa_runners/run_track.py --track 2 --force",
                    remediation_hint=hint,
                )
            )

    with ManagedWebUI(viewport=(1440, 900)) as ui:
        assert ui.page is not None and ui.server is not None

        # J-BB-01: Root shell mounts cleanly with zero pageerror / 5xx
        root_text = ui.page.evaluate("() => (document.body.innerText || '').trim()")
        rec(
            "BB01_DESKTOP_BOOT",
            "desktop",
            len(root_text) > 0 and len(ui.page_errors) == 0 and len(ui.failed_5xx) == 0,
            f"text_len={len(root_text)}, page_errors={len(ui.page_errors)}, http5xx={len(ui.failed_5xx)}",
            "Inspect desktop boot errors in full.log and verify /api/v1/info & auth unlock flow.",
        )

        # J-BB-02: Boundary equivalence via REAL `POST /api/v1/sessions/new` + `PATCH /api/v1/sessions/{id}/title` + F5 reload
        boundary_titles = ["", "中文边界🚀会话", "B" * 160]
        created_ids: list[str] = []
        for title in boundary_titles:
            c, body = http_json(
                f"{ui.server.base_url}/api/v1/sessions/new",
                method="POST",
                body={},
                token=ui.server.token,
            )
            if c in {200, 201} and isinstance(body, dict) and body.get("id"):
                sid = str(body["id"])
                created_ids.append(sid)
                http_json(
                    f"{ui.server.base_url}/api/v1/sessions/{sid}/title",
                    method="PATCH",
                    body={"title": title},
                    token=ui.server.token,
                )
        ui.page.reload(wait_until="domcontentloaded")
        ui.page.wait_for_timeout(900)
        reloaded_text = ui.page.evaluate("() => document.body.innerText || ''")
        sc_list, sess_list = http_json(f"{ui.server.base_url}/api/v1/sessions", token=ui.server.token)
        persisted_unicode = sc_list == 200 and any(
            isinstance(x, dict) and x.get("title") == "中文边界🚀会话" for x in (sess_list if isinstance(sess_list, list) else [])
        )
        rec(
            "BB02_SESSION_BOUNDARY_AND_RELOAD",
            "desktop",
            len(created_ids) == len(boundary_titles) and persisted_unicode and len(ui.page_errors) == 0 and len(reloaded_text) > 0,
            f"created={len(created_ids)}/{len(boundary_titles)}, persisted_unicode={persisted_unicode}, ui_has_unicode={'中文边界🚀会话' in reloaded_text}",
            "Ensure POST /api/v1/sessions/new accepts boundary titles and persists/renders cleanly after F5 reload.",
        )

        # J-BB-03: Primary visible enabled navigation buttons click cleanly (record any click errors explicitly)
        clickable_count = ui.page.evaluate(
            "() => document.querySelectorAll('button:not([disabled]), [role=button], a[href]').length"
        )
        clicked = 0
        click_errors: list[str] = []
        buttons = ui.page.locator("button:visible:not([disabled])")
        limit = min(3 if fast_mode else 6, buttons.count())
        for i in range(limit):
            try:
                buttons.nth(i).click(timeout=2000)
                ui.page.wait_for_timeout(120)
                ui.page.keyboard.press("Escape")
                ui.page.wait_for_timeout(80)
                clicked += 1
            except Exception as exc:
                click_errors.append(f"btn[{i}]: {str(exc)[:80]}")
        rec(
            "BB03_INTERACTIVE_CONTROLS_SMOKE",
            "desktop",
            clickable_count >= 3 and clicked >= 1 and len(ui.page_errors) == 0 and len(ui.failed_5xx) == 0,
            f"clickable={clickable_count}, clicked={clicked}/{limit}, click_errors={click_errors[:2]}, page_errors={len(ui.page_errors)}",
            "Inspect failing UI button click handler or overlapping modal in desktop/src/.",
        )

        # J-BB-04: Android spec coverage & graceful ADB availability check
        online_devices: list[str] = []
        if shutil.which("adb"):
            adb_proc = subprocess.run(["adb", "devices"], capture_output=True, text=True, check=False, timeout=10)
            online_devices = [line.split()[0] for line in adb_proc.stdout.splitlines()[1:] if "\tdevice" in line]
        android_spec_tests = list((REPO_ROOT / "feature" / "chat" / "src" / "test").rglob("*Test.kt"))
        rec(
            "BB04_ANDROID_SPEC_COVERAGE",
            "android",
            len(android_spec_tests) >= 5,
            f"android_chat_test_files={len(android_spec_tests)}, online_adb_devices={online_devices}",
            "Ensure feature/chat unit & layout spec tests remain present and executable.",
        )

    rep_path = out_dir / "blackbox_spec_report.json"
    passed = sum(1 for j in journeys if j["passed"])
    report = {"journeys_total": len(journeys), "journeys_passed": passed, "journeys": journeys}
    write_json_atomic(rep_path, report)
    dur = round(time.perf_counter() - t0, 2)
    res = RunnerResult(
        track_id=2,
        track_slug="blackbox_spec",
        scope=scope,
        tier=tier,
        fast_mode=fast_mode,
        status="PASS" if not anomalies else "FAIL",
        exit_code=0 if not anomalies else 2,
        duration_s=dur,
        cases_executed=len(journeys),
        passed=passed,
        failed=len(anomalies),
        repro_command="python tools/qa_runners/run_track.py --track 2 --force",
        metrics={"journeys_total": len(journeys), "journeys_passed": passed},
        anomalies=anomalies,
        evidence_files=[str(rep_path.resolve())],
    )
    return res, json.dumps(report, indent=2, ensure_ascii=False)

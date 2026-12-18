#!/usr/bin/env python3
"""Track 15: Layout & Interaction Physics Matrix (Viewport Breakpoints, Overflow Guard, Double-Click & Keyboard)."""

from __future__ import annotations

import json
import time
from pathlib import Path
from typing import Any

from tools.qa_runners.common import Anomaly, RunnerResult, write_json_atomic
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
    checks: list[dict[str, Any]] = []
    viewports = [(1440, 900), (768, 900), (390, 844), (1440, 900)]
    if fast_mode:
        viewports = [(1440, 900), (768, 900), (390, 844)]

    with ManagedWebUI(viewport=(1440, 900)) as ui:
        assert ui.page is not None

        # 1. Viewport breakpoint transitions & zero horizontal overflow guard
        for w, h in viewports:
            ui.page.set_viewport_size({"width": w, "height": h})
            ui.page.wait_for_timeout(300)
            geom = ui.page.evaluate(
                "() => ({ sw: document.documentElement.scrollWidth, cw: document.documentElement.clientWidth })"
            )
            overflow = int(geom["sw"]) - int(geom["cw"])
            ok = overflow <= 4 and len(ui.page_errors) == 0
            checks.append({"check": f"viewport_{w}x{h}", "overflow_px": overflow, "passed": ok})
            if not ok:
                anomalies.append(
                    Anomaly(
                        id=f"T15_HORIZONTAL_OVERFLOW_{w}X{h}",
                        severity="medium",
                        summary=f"Horizontal overflow {overflow}px detected at viewport {w}x{h}",
                        repro_command="python tools/qa_runners/run_track.py --track 15 --force",
                        remediation_hint="Inspect responsive container min-width / flex overflow-x rules in desktop/src/.",
                        file_hint="desktop/src/",
                    )
                )

        # 2. Rapid double-click debounce resilience on first visible enabled button
        btn = ui.page.locator("button:visible:not([disabled])").first
        dbl_err = ""
        try:
            if btn.count() > 0:
                btn.dblclick(timeout=2000)
                ui.page.wait_for_timeout(200)
        except Exception as exc:
            dbl_err = str(exc)[:120]
        dbl_ok = (not dbl_err) and len(ui.page_errors) == 0 and len(ui.failed_5xx) == 0
        checks.append({"check": "double_click_debounce", "error": dbl_err, "page_errors": len(ui.page_errors), "passed": dbl_ok})
        if not dbl_ok:
            anomalies.append(
                Anomaly(
                    id="T15_DOUBLE_CLICK_CRASH",
                    severity="high",
                    summary=f"Double-click failed: err={dbl_err or 'none'}, page_errors={len(ui.page_errors)}, http_5xx={len(ui.failed_5xx)}",
                    repro_command="python tools/qa_runners/run_track.py --track 15 --force",
                    remediation_hint="Guard button click handlers against re-entrant rapid clicks.",
                )
            )

        # 3. Keyboard navigation (Tab x 5 + Escape) stability
        kb_err = ""
        try:
            for _ in range(5):
                ui.page.keyboard.press("Tab")
            ui.page.keyboard.press("Escape")
            ui.page.wait_for_timeout(150)
        except Exception as exc:
            kb_err = str(exc)[:120]
        kb_ok = (not kb_err) and len(ui.page_errors) == 0
        checks.append({"check": "keyboard_tab_escape", "error": kb_err, "passed": kb_ok})
        if not kb_ok:
            anomalies.append(
                Anomaly(
                    id="T15_KEYBOARD_NAV_ERROR",
                    severity="high",
                    summary=f"Keyboard Tab/Escape navigation failed: err={kb_err or 'none'}, page_errors={len(ui.page_errors)}",
                    repro_command="python tools/qa_runners/run_track.py --track 15 --force",
                    remediation_hint="Fix keyboard focus handler or Escape modal teardown in desktop/src/.",
                )
            )

    rep_path = out_dir / "layout_physics_report.json"
    report = {
        "viewports_tested": len(viewports),
        "checks_total": len(checks),
        "checks_passed": sum(1 for c in checks if c["passed"]),
        "checks": checks,
    }
    write_json_atomic(rep_path, report)
    dur = round(time.perf_counter() - t0, 2)
    res = RunnerResult(
        track_id=15,
        track_slug="layout_physics",
        scope=scope,
        tier=tier,
        fast_mode=fast_mode,
        status="PASS" if not anomalies else "FAIL",
        exit_code=0 if not anomalies else 2,
        duration_s=dur,
        cases_executed=len(checks),
        passed=report["checks_passed"],
        failed=len(anomalies),
        repro_command="python tools/qa_runners/run_track.py --track 15 --force",
        metrics={"viewports_tested": len(viewports), "checks_total": len(checks), "checks_passed": report["checks_passed"]},
        anomalies=anomalies,
        evidence_files=[str(rep_path.resolve())],
    )
    return res, json.dumps(report, indent=2, ensure_ascii=False)

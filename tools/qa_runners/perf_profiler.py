#!/usr/bin/env python3
"""Track 16: Rendering & Hardware Perf Profiler (Rust startup/RSS + Desktop CDP metrics + Android gfxinfo/Robolectric fallback)."""

from __future__ import annotations

import json
import os
import subprocess
import time
from pathlib import Path
from typing import Any

import psutil

from tools.qa_runners.android_gfx_bench import discover_adb_device, run_live_smoke_gfx
from tools.qa_runners.common import REPO_ROOT, Anomaly, RunnerResult, wait_for_quiet_host, write_json_atomic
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
    _, infra_noise_tainted = wait_for_quiet_host(max_wait_s=12.0)
    anomalies: list[Anomaly] = []
    rust_startup_ms = 0.0
    rust_rss_mb = 0.0
    cdp_metrics: dict[str, float] = {}

    # 1. Rust cold-start latency + idle RSS + Desktop CDP Performance.getMetrics (enable BEFORE reload + layout burst!)
    with ManagedWebUI(viewport=(1440, 900)) as ui:
        assert ui.server is not None and ui.server.proc is not None and ui.page is not None and ui.context is not None
        rust_startup_ms = ui.server.startup_ms
        rust_rss_mb = round(psutil.Process(ui.server.proc.pid).memory_info().rss / (1024 * 1024), 2)
        cdp = ui.context.new_cdp_session(ui.page)
        cdp.send("Performance.enable")
        ui.page.reload(wait_until="domcontentloaded")
        ui.page.wait_for_timeout(600)
        ui.page.set_viewport_size({"width": 960, "height": 800})
        ui.page.wait_for_timeout(200)
        ui.page.set_viewport_size({"width": 1440, "height": 900})
        ui.page.wait_for_timeout(200)
        raw_m = cdp.send("Performance.getMetrics")
        for item in raw_m.get("metrics", []):
            name = item.get("name")
            if name in {"LayoutCount", "RecalcStyleCount", "ScriptDuration", "TaskDuration", "JSHeapUsedSize", "Nodes"}:
                cdp_metrics[name] = round(float(item.get("value", 0.0)), 4)

    if rust_startup_ms > 5000.0:
        anomalies.append(
            Anomaly(
                id="T16_RUST_STARTUP_SLOW",
                severity="medium",
                summary=f"mio-server-rs startup took {rust_startup_ms}ms (budget <= 5000ms)",
                repro_command="python tools/qa_runners/run_track.py --track 16 --force",
                remediation_hint="Profile mio-server boot & SQLite migration init latency.",
            )
        )

    # 2. Android hardware gfxinfo if device online; smooth Robolectric budget fallback if offline
    serial = discover_adb_device()
    android_report: dict[str, Any] = {}
    if serial:
        android_mode = "device_gfxinfo"
        android_report = run_live_smoke_gfx(serial)
        if android_report.get("p95_ms", 0.0) > 65.0 and android_report.get("frames", 0) >= 10:
            anomalies.append(
                Anomaly(
                    id="T16_ANDROID_GFX_P95_REGRESSION",
                    severity="medium",
                    summary=f"Android device {serial} gfxinfo P95={android_report['p95_ms']}ms > 65ms budget",
                    repro_command="python tools/qa_runners/android_gfx_bench.py",
                    remediation_hint="Inspect Compose recomposition & LazyColumn item layout cost on real device.",
                )
            )
    else:
        android_mode = "robolectric_fallback"
        gradlew = REPO_ROOT / ("gradlew.bat" if os.name == "nt" else "gradlew")
        proc = subprocess.run(
            [str(gradlew), ":feature:chat:testDebugUnitTest", "--tests", "*Markdown*", "--console=plain"],
            cwd=str(REPO_ROOT),
            capture_output=True,
            text=True,
            encoding="utf-8",
            errors="replace",
            timeout=180,
            check=False,
        )
        android_report = {"robolectric_rc": proc.returncode, "fallback_reason": "No ADB device connected"}
        if proc.returncode != 0:
            anomalies.append(
                Anomaly(
                    id="T16_ANDROID_ROBOLECTRIC_FALLBACK_FAIL",
                    severity="high",
                    summary=f"Android offline Robolectric perf/markdown fallback exited {proc.returncode}",
                    repro_command="./gradlew :feature:chat:testDebugUnitTest --tests *Markdown*",
                    remediation_hint="Fix failing Markdown/Compose virtualization test in feature:chat.",
                )
            )

    if rust_startup_ms > 3000.0 and not infra_noise_tainted:
        anomalies.append(
            Anomaly(
                id="T16_RUST_STARTUP_SLO_BREACH",
                severity="medium",
                summary=f"Rust mio-server-rs cold start {rust_startup_ms}ms > 3000ms budget",
                repro_command="python tools/qa_runners/run_track.py --track 16 --force",
                remediation_hint="Profile startup bootstrap and SQLite init in core-rs/crates/mio-kernel/src/lib.rs.",
            )
        )
    if float(cdp_metrics.get("JSHeapUsedSize") or 0.0) > 256 * 1024 * 1024:
        anomalies.append(
            Anomaly(
                id="T16_DESKTOP_JS_HEAP_BLOATED",
                severity="medium",
                summary=f"Desktop initial JSHeapUsedSize {cdp_metrics.get('JSHeapUsedSize')} > 256MB budget",
                repro_command="python tools/qa_runners/run_track.py --track 16 --force",
                remediation_hint="Check desktop/src store hydration and initial bundle allocations.",
            )
        )

    rep_path = out_dir / "perf_metrics.json"
    report = {
        "rust_startup_ms": rust_startup_ms,
        "rust_rss_mb": rust_rss_mb,
        "infra_noise_tainted": infra_noise_tainted,
        "desktop_cdp": cdp_metrics,
        "android_mode": android_mode,
        "android": android_report,
    }
    write_json_atomic(rep_path, report)
    dur = round(time.perf_counter() - t0, 2)
    res = RunnerResult(
        track_id=16,
        track_slug="perf_profiler",
        scope=scope,
        tier=tier,
        fast_mode=fast_mode,
        status="PASS" if not anomalies else "FAIL",
        exit_code=0 if not anomalies else 2,
        duration_s=dur,
        cases_executed=3,
        passed=3 - len(anomalies),
        failed=len(anomalies),
        repro_command="python tools/qa_runners/run_track.py --track 16 --force",
        metrics=report,
        anomalies=anomalies,
        evidence_files=[str(rep_path.resolve())],
    )
    return res, json.dumps(report, indent=2, ensure_ascii=False)
